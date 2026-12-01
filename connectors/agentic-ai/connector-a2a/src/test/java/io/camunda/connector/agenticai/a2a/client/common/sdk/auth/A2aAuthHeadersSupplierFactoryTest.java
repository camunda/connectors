/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.a2a.client.common.model.auth.ApiKeyAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.ApiKeyAuthentication.ApiKeyLocation;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.BasicAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.BearerAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.NoAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.OAuthAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.OAuthAuthentication.ClientAuthenticationMethod;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import org.junit.jupiter.api.Test;

class A2aAuthHeadersSupplierFactoryTest {

  private final OAuthClientCredentialsTokenResolver tokenResolver =
      mock(OAuthClientCredentialsTokenResolver.class);
  private final A2aAuthHeadersSupplierFactory factory =
      new A2aAuthHeadersSupplierFactory(tokenResolver);

  @Test
  void sendsNoHeadersWithoutAuthentication() {
    assertThat(factory.create(null).get()).isEmpty();
    assertThat(factory.create(new NoAuthentication()).get()).isEmpty();
  }

  @Test
  void sendsBasicCredentials() {
    final var headers = factory.create(new BasicAuthentication("user", "secret")).get();

    // base64 of "user:secret"
    assertThat(headers).containsExactly(entry("Authorization", "Basic dXNlcjpzZWNyZXQ="));
  }

  @Test
  void sendsBearerToken() {
    final var headers = factory.create(new BearerAuthentication("my-token")).get();

    assertThat(headers).containsExactly(entry("Authorization", "Bearer my-token"));
  }

  @Test
  void sendsApiKeyInHeader() {
    final var headers =
        factory.create(new ApiKeyAuthentication(ApiKeyLocation.HEADER, "X-Api-Key", "k-1")).get();

    assertThat(headers).containsExactly(entry("X-Api-Key", "k-1"));
  }

  @Test
  void failsClearlyForAnApiKeyInTheQuery() {
    assertThatThrownBy(
            () -> factory.create(new ApiKeyAuthentication(ApiKeyLocation.QUERY, "api_key", "k-1")))
        .isInstanceOf(ConnectorException.class)
        .hasMessageContaining("API key in the query")
        .hasMessageContaining("'Header'");
  }

  @Test
  void resolvesTheOAuthTokenForEachCall() {
    when(tokenResolver.resolveAccessToken(
            eq("https://auth.example.com/token"),
            eq("client"),
            eq("secret"),
            any(),
            eq("basicAuthHeader"),
            any()))
        .thenReturn("token-1", "token-2");
    final var supplier = factory.create(oauth());

    assertThat(supplier.get()).containsExactly(entry("Authorization", "Bearer token-1"));
    assertThat(supplier.get()).containsExactly(entry("Authorization", "Bearer token-2"));
  }

  @Test
  void namesTheClientInTokenErrors() {
    when(tokenResolver.resolveAccessToken(any(), any(), any(), any(), any(), any()))
        .thenThrow(new ConnectorException("401", "Unauthorized"));

    assertThatThrownBy(() -> factory.create(oauth()).get())
        .isInstanceOf(ConnectorException.class)
        .hasMessageContaining("A2A client authentication failed");
  }

  @Test
  void reportsWhetherCredentialsAreSent() {
    assertThat(A2aAuthHeadersSupplierFactory.sendsCredentials(null)).isFalse();
    assertThat(A2aAuthHeadersSupplierFactory.sendsCredentials(new NoAuthentication())).isFalse();
    assertThat(A2aAuthHeadersSupplierFactory.sendsCredentials(new BearerAuthentication("t")))
        .isTrue();
  }

  @Test
  void neverPrintsSecrets() {
    final var printed =
        String.join(
            " ",
            new BasicAuthentication("user", "secret-password").toString(),
            new BearerAuthentication("secret-token").toString(),
            new ApiKeyAuthentication(ApiKeyLocation.HEADER, "X-Api-Key", "secret-key").toString(),
            oauth().toString());

    assertThat(printed)
        .doesNotContain("secret-password", "secret-token", "secret-key")
        .contains("REDACTED");
  }

  private static OAuthAuthentication oauth() {
    return new OAuthAuthentication(
        "https://auth.example.com/token",
        "client",
        "secret",
        null,
        ClientAuthenticationMethod.BASIC_AUTH_HEADER,
        null);
  }

  private static java.util.Map.Entry<String, String> entry(String key, String value) {
    return java.util.Map.entry(key, value);
  }
}
