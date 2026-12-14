/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. Camunda licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.camunda.connector.http.client.client.jdk.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.sun.net.httpserver.HttpServer;
import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import uk.org.webcompere.systemstubs.jupiter.SystemStub;
import uk.org.webcompere.systemstubs.jupiter.SystemStubsExtension;
import uk.org.webcompere.systemstubs.properties.SystemProperties;

@ExtendWith(SystemStubsExtension.class)
class HttpUrlConnectionProxySupportTest {

  // never resolvable: a request can only have been answered by a proxy
  private static final String TARGET = "http://target.invalid/path";

  @SystemStub private SystemProperties systemProperties;

  private final List<String> proxyAuthHeaders = new CopyOnWriteArrayList<>();
  private HttpServer proxy;

  @BeforeEach
  void startProxy() throws IOException {
    systemProperties.remove("http.nonProxyHosts");
    proxy = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    proxy.createContext(
        "/",
        exchange -> {
          String auth = exchange.getRequestHeaders().getFirst("Proxy-Authorization");
          proxyAuthHeaders.add(String.valueOf(auth));
          if (auth == null) {
            exchange.getResponseHeaders().add("Proxy-Authenticate", "Basic realm=\"test\"");
            exchange.sendResponseHeaders(407, -1);
          } else {
            exchange.sendResponseHeaders(200, -1);
          }
          exchange.close();
        });
    proxy.start();
  }

  @AfterEach
  void stopProxy() {
    proxy.stop(0);
  }

  private ProxyDetails proxyWith(String user, String password) {
    return new ProxyDetails("http", "localhost", proxy.getAddress().getPort(), user, password);
  }

  private static void call(HttpUrlConnectionProxySupport support) {
    catchThrowable(() -> support.open(URI.create(TARGET).toURL()).getResponseCode());
  }

  @Test
  void authenticatesWithTheCredentialsOfTheTargetSchemesProxy() {
    ProxyConfiguration configuration =
        protocol ->
            Optional.of(
                "http".equals(protocol)
                    ? proxyWith("http-user", "http-secret")
                    : proxyWith("https-user", "https-secret"));

    call(new HttpUrlConnectionProxySupport(configuration));

    // base64 of http-user:http-secret
    assertThat(proxyAuthHeaders).containsExactly("null", "Basic aHR0cC11c2VyOmh0dHAtc2VjcmV0");
  }

  @Test
  void invalidHttpEntryFailsOnlyHttpRequests() throws IOException {
    ProxyConfiguration invalidHttp =
        protocol -> {
          if ("http".equals(protocol)) {
            throw new ConnectorInputException("invalid http proxy port");
          }
          return Optional.of(proxyWith(null, null));
        };
    var support = new HttpUrlConnectionProxySupport(invalidHttp);

    var connection = support.open(URI.create("https://target.invalid/path").toURL());

    assertThat(connection).isNotNull();
    assertThatThrownBy(() -> support.open(URI.create(TARGET).toURL()))
        .isInstanceOf(ConnectorInputException.class);
  }

  @Test
  void excludedHostGoesDirectEvenWhenTheJvmHasAProxy() {
    systemProperties.set("http.nonProxyHosts", "*.invalid");
    ProxyConfiguration configuration = protocol -> Optional.of(proxyWith(null, null));

    var previous = ProxySelector.getDefault();
    ProxySelector.setDefault(ProxySelector.of(proxy.getAddress()));
    try {
      call(new HttpUrlConnectionProxySupport(configuration));
    } finally {
      ProxySelector.setDefault(previous);
    }

    assertThat(proxyAuthHeaders).isEmpty();
  }

  @Test
  void withoutConnectorProxyTheJvmProxySettingsApply() {
    var previous = ProxySelector.getDefault();
    ProxySelector.setDefault(ProxySelector.of(proxy.getAddress()));
    try {
      call(new HttpUrlConnectionProxySupport(ProxyConfiguration.NONE));
    } finally {
      ProxySelector.setDefault(previous);
    }

    assertThat(proxyAuthHeaders).isNotEmpty();
  }

  @Test
  void schemeWithoutConnectorProxyUsesTheJvmProxyWithoutConnectorCredentials() {
    // connector proxy for https only, elsewhere: the http target falls back to the JVM proxy
    ProxyConfiguration httpsOnly =
        protocol ->
            "https".equals(protocol)
                ? Optional.of(new ProxyDetails("http", "connector.invalid", 3128, "user", "secret"))
                : Optional.empty();

    var previous = ProxySelector.getDefault();
    ProxySelector.setDefault(ProxySelector.of(proxy.getAddress()));
    try {
      call(new HttpUrlConnectionProxySupport(httpsOnly));
    } finally {
      ProxySelector.setDefault(previous);
    }

    // the JVM proxy got the request, and its 407 was not answered with the connector credentials
    assertThat(proxyAuthHeaders).containsExactly("null");
  }
}
