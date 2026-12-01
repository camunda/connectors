/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.proxy;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.agenticai.aiagent.request.v2.OAuthClientCredentialsAuthentication.ClientAuthenticationMethod;
import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import io.camunda.connector.http.client.authentication.OAuthService;
import io.camunda.connector.http.client.authentication.cacheimpl.CaffeineOAuthTokenCache;
import io.camunda.connector.http.client.client.apache.CustomApacheHttpClient;
import io.camunda.connector.http.client.proxy.EnvironmentProxyConfiguration;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import uk.org.webcompere.systemstubs.environment.EnvironmentVariables;
import uk.org.webcompere.systemstubs.jupiter.SystemStub;
import uk.org.webcompere.systemstubs.jupiter.SystemStubsExtension;

/**
 * The OAuth client-credentials token request of the custom chat model backends and the MCP clients
 * is sent by the shared {@link OAuthClientCredentialsTokenResolver} bean of the connector runtime,
 * which reads the proxy from the process environment on its own. This test builds the resolver the
 * way the runtime does, and the runtime module tests the wiring.
 */
@ExtendWith(SystemStubsExtension.class)
class OAuthClientCredentialsTokenResolverProxyTest {

  @SystemStub private EnvironmentVariables environment;

  @Test
  void tokenRequestRoutesThroughProxyConfiguredWithStandardVariables() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}")) {
      environment.set("CONNECTOR_HTTP_PROXY_HOST", "127.0.0.1");
      environment.set("CONNECTOR_HTTP_PROXY_PORT", String.valueOf(proxyPort(fakeProxy)));

      requestTokenInBackground("http://192.0.2.1:1/oauth/token");

      assertThat(
              fakeProxy.awaitRequestLineContaining(
                  "POST http://192.0.2.1:1/oauth/token", Duration.ofSeconds(3)))
          .isTrue();
    }
  }

  @Test
  void httpsTokenRequestOpensConnectTunnelThroughProxyConfiguredWithStandardVariables()
      throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}")) {
      environment.set("CONNECTOR_HTTPS_PROXY_HOST", "127.0.0.1");
      environment.set("CONNECTOR_HTTPS_PROXY_PORT", String.valueOf(proxyPort(fakeProxy)));

      requestTokenInBackground("https://192.0.2.1:1/oauth/token");

      assertThat(fakeProxy.awaitRequestLineContaining("CONNECT 192.0.2.1:1", Duration.ofSeconds(3)))
          .isTrue();
    }
  }

  @Test
  void tokenRequestRoutesThroughProxyConfiguredWithPlainVariables() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}")) {
      environment.set("CONNECTOR_HTTP_PLAIN_PROXY_HOST", "127.0.0.1");
      environment.set("CONNECTOR_HTTP_PLAIN_PROXY_PORT", String.valueOf(proxyPort(fakeProxy)));

      requestTokenInBackground("http://192.0.2.1:1/oauth/token");

      assertThat(
              fakeProxy.awaitRequestLineContaining(
                  "POST http://192.0.2.1:1/oauth/token", Duration.ofSeconds(3)))
          .isTrue();
    }
  }

  private void requestTokenInBackground(String tokenEndpoint) {
    // the proxy configuration reads the variables once, so the resolver is built after they are set
    final var tokenResolver =
        new OAuthClientCredentialsTokenResolver(
            new OAuthService(),
            new CaffeineOAuthTokenCache(),
            new CustomApacheHttpClient(EnvironmentProxyConfiguration.withPlainProxySupport()));
    // a request that bypasses the proxy waits for a non-routable address, so it must not block
    final var thread =
        new Thread(
            () -> {
              try {
                tokenResolver.resolveAccessToken(
                    tokenEndpoint,
                    "client-id",
                    "client-secret",
                    null,
                    ClientAuthenticationMethod.BASIC_AUTH_HEADER.oauthConstant(),
                    null);
              } catch (RuntimeException expected) {
                // the fake proxy does not issue tokens, only the recorded request line matters
              }
            },
            "oauth-token-request");
    thread.setDaemon(true);
    thread.start();
  }

  private static int proxyPort(FakeProxyServer fakeProxy) {
    return fakeProxy.toProxyConfiguration().getProxyDetails("http").orElseThrow().port();
  }
}
