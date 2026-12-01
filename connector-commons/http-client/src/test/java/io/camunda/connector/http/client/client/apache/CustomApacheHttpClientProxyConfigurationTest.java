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
package io.camunda.connector.http.client.client.apache;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.http.client.model.HttpClientRequest;
import io.camunda.connector.http.client.model.HttpMethod;
import io.camunda.connector.http.client.proxy.EnvironmentProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import uk.org.webcompere.systemstubs.environment.EnvironmentVariables;
import uk.org.webcompere.systemstubs.jupiter.SystemStub;
import uk.org.webcompere.systemstubs.jupiter.SystemStubsExtension;

@ExtendWith(SystemStubsExtension.class)
class CustomApacheHttpClientProxyConfigurationTest {

  private static final String TARGET = "http://192.0.2.1:1/token";

  @SystemStub private EnvironmentVariables environmentVariables;

  private ServerSocket proxySocket;
  private final BlockingQueue<String> requestLines = new LinkedBlockingQueue<>();

  @BeforeEach
  void startFakeProxy() throws IOException {
    proxySocket = new ServerSocket(0);
    final var thread =
        new Thread(
            () -> {
              try (var socket = proxySocket.accept();
                  var reader =
                      new BufferedReader(
                          new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
                requestLines.add(reader.readLine());
                socket
                    .getOutputStream()
                    .write(
                        "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}"
                            .getBytes(StandardCharsets.UTF_8));
              } catch (IOException ignored) {
                // closed by the test
              }
            },
            "fake-proxy");
    thread.setDaemon(true);
    thread.start();
  }

  @AfterEach
  void stopFakeProxy() throws IOException {
    proxySocket.close();
  }

  @Test
  void routesThroughTheGivenProxyConfiguration() throws Exception {
    final ProxyConfiguration configuration =
        protocol ->
            Optional.of(
                new ProxyDetails("http", "127.0.0.1", proxySocket.getLocalPort(), null, null));

    send(new CustomApacheHttpClient(configuration));

    assertThat(requestLines.poll(3, TimeUnit.SECONDS)).startsWith("GET " + TARGET);
  }

  @Test
  void honorsPlainProxyVariables_whenGivenConfigurationSupportsThem() throws Exception {
    environmentVariables
        .set("CONNECTOR_HTTP_PLAIN_PROXY_HOST", "127.0.0.1")
        .set("CONNECTOR_HTTP_PLAIN_PROXY_PORT", String.valueOf(proxySocket.getLocalPort()));

    send(new CustomApacheHttpClient(EnvironmentProxyConfiguration.withPlainProxySupport()));

    assertThat(requestLines.poll(3, TimeUnit.SECONDS)).startsWith("GET " + TARGET);
  }

  @Test
  void ignoresStandardProxyVariables_whenGivenConfigurationIsNone() throws Exception {
    environmentVariables
        .set("CONNECTOR_HTTP_PROXY_HOST", "127.0.0.1")
        .set("CONNECTOR_HTTP_PROXY_PORT", String.valueOf(proxySocket.getLocalPort()));

    send(new CustomApacheHttpClient(ProxyConfiguration.NONE));

    assertThat(requestLines.poll(1, TimeUnit.SECONDS)).isNull();
  }

  @Test
  void defaultConstructorHonorsStandardProxyVariables() throws Exception {
    environmentVariables
        .set("CONNECTOR_HTTP_PROXY_HOST", "127.0.0.1")
        .set("CONNECTOR_HTTP_PROXY_PORT", String.valueOf(proxySocket.getLocalPort()));

    send(new CustomApacheHttpClient());

    assertThat(requestLines.poll(3, TimeUnit.SECONDS)).startsWith("GET " + TARGET);
  }

  @Test
  void defaultConstructorIgnoresPlainProxyVariables() throws Exception {
    environmentVariables
        .set("CONNECTOR_HTTP_PLAIN_PROXY_HOST", "127.0.0.1")
        .set("CONNECTOR_HTTP_PLAIN_PROXY_PORT", String.valueOf(proxySocket.getLocalPort()));

    send(new CustomApacheHttpClient());

    assertThat(requestLines.poll(1, TimeUnit.SECONDS)).isNull();
  }

  private void send(CustomApacheHttpClient client) {
    final var request = new HttpClientRequest();
    request.setMethod(HttpMethod.GET);
    request.setUrl(TARGET);
    request.setConnectionTimeoutInSeconds(1);
    request.setReadTimeoutInSeconds(1);
    try {
      client.execute(request, response -> response);
    } catch (RuntimeException expected) {
      // only the request line recorded by the fake proxy matters
    }
  }
}
