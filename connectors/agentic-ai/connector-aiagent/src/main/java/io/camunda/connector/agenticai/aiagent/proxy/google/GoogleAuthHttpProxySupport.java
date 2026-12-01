/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.proxy.google;

import com.google.api.client.http.HttpTransport;
import com.google.api.client.http.apache.ApacheHttpTransport;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.auth.http.HttpTransportFactory;
import io.camunda.connector.http.client.client.jdk.proxy.JdkProxySelector;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import java.util.stream.Stream;
import org.apache.http.auth.AuthScope;
import org.apache.http.auth.UsernamePasswordCredentials;
import org.apache.http.impl.client.DefaultHttpClient;

/** Provides HTTP proxy support for the token requests of google-auth-library credentials. */
public class GoogleAuthHttpProxySupport {

  private final ProxyConfiguration proxyConfiguration;

  public GoogleAuthHttpProxySupport(ProxyConfiguration proxyConfiguration) {
    this.proxyConfiguration = proxyConfiguration;
  }

  /**
   * Returns the factory for the transport of credentials that fetch or refresh their access tokens.
   * Requests go through the configured proxy for their scheme, with the proxy credentials, unless
   * the target host is a non-proxy host. When no proxy is configured, the transport is the library
   * default.
   */
  public HttpTransportFactory httpTransportFactory() {
    return this::createTransport;
  }

  private HttpTransport createTransport() {
    final var proxies =
        Stream.of(ProxyConfiguration.SCHEME_HTTP, ProxyConfiguration.SCHEME_HTTPS)
            .flatMap(scheme -> proxyConfiguration.getProxyDetails(scheme).stream())
            .toList();
    if (proxies.isEmpty()) {
      return new NetHttpTransport();
    }

    final var transport =
        new ApacheHttpTransport.Builder()
            .setProxySelector(new JdkProxySelector(proxyConfiguration))
            .build();
    final var credentialsProvider =
        ((DefaultHttpClient) transport.getHttpClient()).getCredentialsProvider();
    proxies.stream()
        .filter(ProxyDetails::hasCredentials)
        .forEach(proxy ->
            credentialsProvider.setCredentials(
                new AuthScope(proxy.host(), proxy.port()),
                new UsernamePasswordCredentials(proxy.user(), proxy.password())));
    return transport;
  }
}
