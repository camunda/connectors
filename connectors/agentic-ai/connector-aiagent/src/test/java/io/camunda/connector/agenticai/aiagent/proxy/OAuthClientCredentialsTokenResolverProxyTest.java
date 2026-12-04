/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.proxy;

import static io.camunda.connector.agenticai.aiagent.chatmodel.LogEventsTestSupport.logsOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.agenticai.aiagent.request.v2.OAuthClientCredentialsAuthentication.ClientAuthenticationMethod;
import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import io.camunda.connector.http.client.authentication.OAuthService;
import io.camunda.connector.http.client.authentication.cacheimpl.CaffeineOAuthTokenCache;
import io.camunda.connector.http.client.client.apache.CustomApacheHttpClient;
import io.camunda.connector.http.client.client.apache.CustomResponseHandler;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import uk.org.webcompere.systemstubs.environment.EnvironmentVariables;
import uk.org.webcompere.systemstubs.jupiter.SystemStub;
import uk.org.webcompere.systemstubs.jupiter.SystemStubsExtension;

/**
 * The OAuth client-credentials token request of the custom chat model backends and the MCP clients
 * is sent by the shared {@link OAuthClientCredentialsTokenResolver} bean, which reads the proxy
 * from the process environment on its own.
 */
@ExtendWith(SystemStubsExtension.class)
class OAuthClientCredentialsTokenResolverProxyTest {

  @SystemStub private EnvironmentVariables environment;

  private final OAuthClientCredentialsTokenResolver tokenResolver =
      new OAuthClientCredentialsTokenResolver(
          new OAuthService(), new CaffeineOAuthTokenCache(), new CustomApacheHttpClient());

  @ParameterizedTest
  @CsvSource({
    "CONNECTOR_HTTP_PROXY, http://192.0.2.1:1/oauth/token, POST http://192.0.2.1:1/oauth/token",
    "CONNECTOR_HTTPS_PROXY, https://192.0.2.1:1/oauth/token, CONNECT 192.0.2.1:1"
  })
  void tokenRequestRoutesThroughProxyConfiguredWithStandardVariables(
      String proxyVariablePrefix, String tokenEndpoint, String requestLine) throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}")) {
      environment.set(proxyVariablePrefix + "_HOST", "127.0.0.1");
      environment.set(proxyVariablePrefix + "_PORT", String.valueOf(proxyPort(fakeProxy)));

      fakeProxy.assertRoutes(
          requestLine,
          () ->
              tokenResolver.resolveAccessToken(
                  tokenEndpoint,
                  "client-id",
                  "client-secret",
                  null,
                  ClientAuthenticationMethod.BASIC_AUTH_HEADER.oauthConstant(),
                  null));
    }
  }

  @DisabledIfSystemProperty(named = "quickly", matches = ".*")
  @Test
  void malformedTokenResponseDoesNotReachTheHttpResponseLogger() throws IOException {
    try (var fakeProxy = new FakeProxyServer(null, null, "test-token-response-body")) {
      environment.set("CONNECTOR_HTTP_PROXY_HOST", "127.0.0.1");
      environment.set("CONNECTOR_HTTP_PROXY_PORT", String.valueOf(proxyPort(fakeProxy)));

      final var events =
          logsOf(
              CustomResponseHandler.class,
              () ->
                  assertThatThrownBy(() ->
                          tokenResolver.resolveAccessToken(
                              "http://192.0.2.1:1/oauth/token",
                              "client-id",
                              "client-secret",
                              null,
                              ClientAuthenticationMethod.BASIC_AUTH_HEADER.oauthConstant(),
                              null))
                      .isInstanceOf(ConnectorException.class));

      assertThat(fakeProxy.lastRequestLine()).startsWith("POST ");
      assertThat(events).isEmpty();
    }
  }

  private static int proxyPort(FakeProxyServer fakeProxy) {
    return fakeProxy.toProxyConfiguration().getProxyDetails("http").orElseThrow().port();
  }
}
