/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.google.supplier.util;

import com.google.api.client.googleapis.GoogleUtils;
import com.google.api.client.http.javanet.ConnectionFactory;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.auth.http.HttpTransportFactory;
import io.camunda.connector.http.client.client.jdk.proxy.HttpUrlConnectionProxySupport;
import io.camunda.connector.http.client.proxy.EnvironmentProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.security.GeneralSecurityException;

/**
 * Google HTTP transports that go through the connector HTTP proxy. The Google clients use {@link
 * HttpURLConnection}, which does not read the {@code CONNECTOR_HTTP(S)_PROXY_*} variables.
 */
public final class GoogleHttpProxySupport {

  private GoogleHttpProxySupport() {}

  /** Proxy configuration from the environment; HttpURLConnection cannot use a TLS proxy. */
  public static ProxyConfiguration environment() {
    return EnvironmentProxyConfiguration.withPlainProxySupport();
  }

  /**
   * For the Google API clients: trusts Google's bundled certificates, as {@code
   * GoogleNetHttpTransport.newTrustedTransport()} does. Through a connector proxy it trusts the JVM
   * trust store instead, which also holds Google's public roots, so that a TLS-inspecting proxy
   * whose CA was added to the JVM trust store works.
   */
  public static NetHttpTransport apiTransport(ProxyConfiguration proxyConfiguration) {
    if (proxyConfiguration.getProxyDetails(ProxyConfiguration.SCHEME_HTTP).isPresent()
        || proxyConfiguration.getProxyDetails(ProxyConfiguration.SCHEME_HTTPS).isPresent()) {
      return jvmTrustTransport(proxyConfiguration);
    }
    try {
      return new NetHttpTransport.Builder()
          .trustCertificates(GoogleUtils.getCertificateTrustStore())
          .build();
    } catch (GeneralSecurityException | IOException e) {
      throw new IllegalStateException("An error occurred while creating the HTTP transport", e);
    }
  }

  /**
   * For token requests, credential checks and Cloud Storage: trusts the JVM trust store, as the
   * default transports of google-auth-library and google-cloud-core-http do.
   */
  public static NetHttpTransport jvmTrustTransport(ProxyConfiguration proxyConfiguration) {
    return new NetHttpTransport.Builder()
        .setConnectionFactory(connectionFactory(proxyConfiguration))
        .build();
  }

  /** For credentials, so their token requests go through the proxy as well. */
  public static HttpTransportFactory transportFactory(ProxyConfiguration proxyConfiguration) {
    return () -> jvmTrustTransport(proxyConfiguration);
  }

  static ConnectionFactory connectionFactory(ProxyConfiguration proxyConfiguration) {
    return new HttpUrlConnectionProxySupport(proxyConfiguration)::open;
  }
}
