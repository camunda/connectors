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
import io.camunda.connector.agenticai.a2a.client.common.model.auth.NoAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.OAuthAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.OAuthAuthentication.ClientAuthenticationMethod;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import io.camunda.connector.http.client.authentication.OAuthConstants;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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

  @ParameterizedTest
  @ValueSource(strings = {"a2A-vErSiOn", "CONTENT-TYPE", "authorization"})
  void rejectsReservedApiKeyHeaderNamesWithoutDisclosingTheKey(String headerName) {
    assertThatThrownBy(() -> resolver.resolveHeaders(new ApiKeyAuthentication(headerName, "key-1")))
        .isInstanceOf(ConnectorException.class)
        .hasFieldOrPropertyWithValue("errorCode", "A2A_CLIENT_AUTHENTICATION_FAILED")
        .hasMessage(
            "The API key header name is reserved. Use a name other than A2A-Version, Content-Type,"
                + " or Authorization.");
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
