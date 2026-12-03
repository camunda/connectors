/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.a2a.client.common.model.auth.ApiKeyAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.BasicAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.BearerAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.NoAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.OAuthAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.OAuthAuthentication.ClientAuthenticationMethod;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import io.camunda.connector.http.client.authentication.OAuthConstants;
import java.util.Map;
import org.junit.jupiter.api.Test;

class A2aAuthenticationHeadersResolverTest {

  private static final OAuthAuthentication OAUTH =
      new OAuthAuthentication(
          "https://idp.example.com/token",
          "client-id",
          "client-secret",
          "audience",
          ClientAuthenticationMethod.CREDENTIALS_BODY,
          "read write");

  private final OAuthClientCredentialsTokenResolver tokenResolver =
      mock(OAuthClientCredentialsTokenResolver.class);
  private final A2aAuthenticationHeadersResolver resolver =
      new A2aAuthenticationHeadersResolver(tokenResolver);

  @Test
  void addsNoHeadersWithoutAuthentication() {
    assertThat(resolver.resolveHeaders(new NoAuthentication())).isEmpty();
  }

  @Test
  void encodesBasicCredentials() {
    assertThat(resolver.resolveHeaders(new BasicAuthentication("user", "secret")))
        .isEqualTo(Map.of("Authorization", "Basic dXNlcjpzZWNyZXQ="));
  }

  @Test
  void sendsTheBearerToken() {
    assertThat(resolver.resolveHeaders(new BearerAuthentication("token")))
        .isEqualTo(Map.of("Authorization", "Bearer token"));
  }

  @Test
  void sendsTheApiKeyInTheConfiguredHeader() {
    assertThat(resolver.resolveHeaders(new ApiKeyAuthentication("X-Custom-Key", "key")))
        .isEqualTo(Map.of("X-Custom-Key", "key"));
  }

  @Test
  void resolvesTheOAuthTokenOnEachCall() {
    when(tokenResolver.resolveAccessToken(
            "https://idp.example.com/token",
            "client-id",
            "client-secret",
            "audience",
            OAuthConstants.CREDENTIALS_BODY,
            "read write"))
        .thenReturn("token-1", "token-2");

    assertThat(resolver.resolveHeaders(OAUTH)).isEqualTo(Map.of("Authorization", "Bearer token-1"));
    assertThat(resolver.resolveHeaders(OAUTH)).isEqualTo(Map.of("Authorization", "Bearer token-2"));
  }

  @Test
  void failsWithAnAuthenticationErrorWithoutSecretsWhenTheTokenRequestFails() {
    final var cause =
        new ConnectorException(
            "OAUTH_TOKEN_ERROR", "token endpoint answered: client-secret is invalid");
    when(tokenResolver.resolveAccessToken(
            "https://idp.example.com/token",
            "client-id",
            "client-secret",
            "audience",
            OAuthConstants.CREDENTIALS_BODY,
            "read write"))
        .thenThrow(cause);

    assertThatThrownBy(() -> resolver.resolveHeaders(OAUTH))
        .isInstanceOf(ConnectorException.class)
        .hasFieldOrPropertyWithValue("errorCode", "A2A_CLIENT_AUTHENTICATION_FAILED")
        .hasMessage(
            "Failed to get an OAuth 2.0 access token from the token endpoint"
                + " (OAUTH_TOKEN_ERROR). Check the field 'Authentication'.")
        .hasCause(cause);
  }
}
