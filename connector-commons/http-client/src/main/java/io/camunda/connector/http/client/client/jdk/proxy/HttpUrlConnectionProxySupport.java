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

import static io.camunda.connector.http.client.proxy.ProxyConfiguration.SCHEME_HTTP;
import static io.camunda.connector.http.client.proxy.ProxyConfiguration.SCHEME_HTTPS;

import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import java.io.IOException;
import java.net.Authenticator;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.Proxy;
import java.net.URISyntaxException;
import java.net.URL;

/**
 * Opens {@link HttpURLConnection}s through the connector HTTP proxy, for SDKs that let the caller
 * open their connections. {@link HttpURLConnection} does not read the {@code
 * CONNECTOR_HTTP(S)_PROXY_*} variables itself.
 *
 * <ul>
 *   <li>No connector proxy configured: the connection is opened as before, so the JVM proxy
 *       settings keep applying.
 *   <li>Otherwise the proxy is chosen by {@link JvmFallbackProxySelector}, and only the connector
 *       proxy receives the connector proxy credentials.
 * </ul>
 */
public class HttpUrlConnectionProxySupport {

  private final ProxyConfiguration proxyConfiguration;
  private final JvmFallbackProxySelector proxySelector;
  private final boolean configured;

  public HttpUrlConnectionProxySupport(ProxyConfiguration proxyConfiguration) {
    this.proxyConfiguration = proxyConfiguration;
    this.proxySelector = new JvmFallbackProxySelector(proxyConfiguration);
    this.configured =
        proxyConfiguration.getProxyDetails(SCHEME_HTTP).isPresent()
            || proxyConfiguration.getProxyDetails(SCHEME_HTTPS).isPresent();
  }

  public HttpURLConnection open(URL url) throws IOException {
    if (!configured) {
      return (HttpURLConnection) url.openConnection();
    }
    Proxy proxy;
    try {
      proxy = proxySelector.select(url.toURI()).getFirst();
    } catch (URISyntaxException e) {
      throw new IOException("Invalid URL: " + url, e);
    }
    var connection = (HttpURLConnection) url.openConnection(proxy);
    proxyConfiguration
        .getProxyDetails(url.getProtocol())
        .filter(ProxyDetails::hasCredentials)
        .filter(details -> isConnectorProxy(proxy, details))
        .ifPresent(details -> connection.setAuthenticator(new ProxyCredentials(details)));
    return connection;
  }

  /** The credentials go to the connector proxy only, never to a JVM fallback proxy. */
  public static boolean isConnectorProxy(Proxy proxy, ProxyDetails details) {
    return proxy.type() == Proxy.Type.HTTP
        && proxy.address() instanceof InetSocketAddress address
        && address.getHostString().equalsIgnoreCase(details.host())
        && address.getPort() == details.port();
  }

  /**
   * Bound to the target URL's proxy: for an HTTPS tunnel the JDK reports the requesting protocol as
   * {@code http}, so the credentials cannot be looked up from it.
   */
  private static final class ProxyCredentials extends Authenticator {
    private final ProxyDetails details;

    private ProxyCredentials(ProxyDetails details) {
      this.details = details;
    }

    @Override
    protected PasswordAuthentication getPasswordAuthentication() {
      if (getRequestorType() != RequestorType.PROXY) {
        return null;
      }
      return new PasswordAuthentication(details.user(), details.password().toCharArray());
    }
  }
}
