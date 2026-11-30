/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connectors.soap.client;

import io.camunda.connector.http.client.client.jdk.proxy.JdkProxyAuthenticator;
import io.camunda.connector.http.client.client.jdk.proxy.JdkProxySelector;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URISyntaxException;
import java.net.URL;
import org.springframework.http.client.SimpleClientHttpRequestFactory;

/**
 * {@link SimpleClientHttpRequestFactory} that picks the connector HTTP proxy per target URL,
 * honoring the non-proxy hosts, and authenticates against it. {@link HttpURLConnection} does not
 * read the {@code CONNECTOR_HTTP(S)_PROXY_*} variables itself.
 */
class ProxiedClientHttpRequestFactory extends SimpleClientHttpRequestFactory {

  private final JdkProxySelector proxySelector;
  private final JdkProxyAuthenticator proxyAuthenticator;

  ProxiedClientHttpRequestFactory(ProxyConfiguration proxyConfiguration) {
    this.proxySelector = new JdkProxySelector(proxyConfiguration);
    this.proxyAuthenticator = new JdkProxyAuthenticator(proxyConfiguration);
  }

  @Override
  protected HttpURLConnection openConnection(URL url, Proxy ignored) throws IOException {
    Proxy proxy;
    try {
      proxy = proxySelector.select(url.toURI()).getFirst();
    } catch (URISyntaxException e) {
      throw new IOException("Invalid service URL: " + url, e);
    }
    if (proxy.type() == Proxy.Type.DIRECT) {
      // no connector proxy for this URL: keep honoring the JVM proxy settings
      return super.openConnection(url, null);
    }
    HttpURLConnection connection = super.openConnection(url, proxy);
    connection.setAuthenticator(proxyAuthenticator);
    return connection;
  }
}
