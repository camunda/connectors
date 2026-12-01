/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.slack.outbound;

import com.slack.api.Slack;
import com.slack.api.SlackConfig;
import com.slack.api.util.http.SlackHttpClient;
import io.camunda.connector.http.client.client.jdk.proxy.HttpUrlConnectionProxySupport;
import io.camunda.connector.http.client.client.jdk.proxy.JvmFallbackProxySelector;
import io.camunda.connector.http.client.proxy.EnvironmentProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import okhttp3.Authenticator;
import okhttp3.Credentials;
import okhttp3.OkHttpClient;
import okhttp3.Request;

/**
 * Builds Slack clients whose OkHttp client goes through the connector HTTP proxy ({@code
 * CONNECTOR_HTTP(S)_PLAIN_PROXY_*}, falling back to {@code CONNECTOR_HTTP(S)_PROXY_*}). The Slack
 * SDK does not read these variables itself.
 */
final class SlackClients {

  private SlackClients() {}

  static Slack create(SlackConfig config) {
    // OkHttp cannot reach a proxy served over TLS, so the PLAIN variables take precedence
    return create(config, EnvironmentProxyConfiguration.withPlainProxySupport());
  }

  static Slack create(SlackConfig config, ProxyConfiguration proxyConfiguration) {
    if (!isConfigured(proxyConfiguration)) {
      // untouched: the SDK default client keeps honoring the JVM proxy settings
      return Slack.getInstance(config);
    }
    OkHttpClient httpClient =
        SlackHttpClient.buildOkHttpClient(config)
            .newBuilder()
            // the SDK sets a fixed proxy from http.proxyHost / HTTPS_PROXY / HTTP_PROXY, which
            // would
            // win over the selector; the selector still falls back to the JVM settings
            .proxy(null)
            .proxySelector(new JvmFallbackProxySelector(proxyConfiguration))
            .proxyAuthenticator(proxyAuthenticator(proxyConfiguration))
            .build();
    return Slack.getInstance(config, new SlackHttpClient(httpClient));
  }

  private static boolean isConfigured(ProxyConfiguration proxyConfiguration) {
    return proxyConfiguration.getProxyDetails(ProxyConfiguration.SCHEME_HTTP).isPresent()
        || proxyConfiguration.getProxyDetails(ProxyConfiguration.SCHEME_HTTPS).isPresent();
  }

  private static Authenticator proxyAuthenticator(ProxyConfiguration proxyConfiguration) {
    return (route, response) -> {
      Request request = response.request();
      // a second 407 means the credentials were rejected, do not loop
      if (request.header("Proxy-Authorization") != null) {
        return null;
      }
      return proxyConfiguration
          .getProxyDetails(request.url().scheme())
          .filter(ProxyDetails::hasCredentials)
          // the credentials go to the connector proxy only, never to a JVM fallback proxy
          .filter(details ->
              route != null
                  && HttpUrlConnectionProxySupport.isConnectorProxy(route.proxy(), details))
          .map(details ->
              request
                  .newBuilder()
                  .header(
                      "Proxy-Authorization", Credentials.basic(details.user(), details.password()))
                  .build())
          .orElse(null);
    };
  }
}
