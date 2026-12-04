/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.auth;

import static io.camunda.connector.agenticai.a2a.client.common.A2aErrorCodes.ERROR_CODE_A2A_CLIENT_AUTHENTICATION_FAILED;

import io.camunda.connector.agenticai.a2a.client.common.model.auth.A2aAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.ApiKeyAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.BasicAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.BearerAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.NoAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.OAuthAuthentication;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.http.client.authentication.Base64Helper;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Resolves the request headers of an {@link A2aAuthentication}. Call it for each request: an OAuth
 * 2.0 access token comes from the token resolver, which caches it until it expires.
 */
public class A2aAuthenticationHeadersResolver {

  private static final String AUTHORIZATION = "Authorization";
  private static final Set<String> RESERVED_API_KEY_HEADERS =
      Set.of("a2a-version", "content-type", "authorization");

  private final OAuthClientCredentialsTokenResolver tokenResolver;

  public A2aAuthenticationHeadersResolver(OAuthClientCredentialsTokenResolver tokenResolver) {
    this.tokenResolver = tokenResolver;
  }

  /**
   * Returns the headers that authenticate a request.
   *
   * @throws ConnectorException with code {@code A2A_CLIENT_AUTHENTICATION_FAILED} when the OAuth
   *     2.0 token request fails or the API key header name is reserved
   */
  public Map<String, String> resolveHeaders(A2aAuthentication authentication) {
    return switch (authentication) {
      case NoAuthentication ignored -> Map.of();
      case BasicAuthentication basic ->
          Map.of(
              AUTHORIZATION,
              Base64Helper.buildBasicAuthenticationHeader(basic.username(), basic.password()));
      case BearerAuthentication bearer -> Map.of(AUTHORIZATION, "Bearer " + bearer.token());
      case ApiKeyAuthentication apiKey -> apiKeyHeader(apiKey);
      case OAuthAuthentication oauth -> Map.of(AUTHORIZATION, "Bearer " + accessToken(oauth));
    };
  }

  private static Map<String, String> apiKeyHeader(ApiKeyAuthentication apiKey) {
    if (RESERVED_API_KEY_HEADERS.contains(apiKey.name().toLowerCase(Locale.ROOT))) {
      throw new ConnectorException(
          ERROR_CODE_A2A_CLIENT_AUTHENTICATION_FAILED,
          "The API key header name is reserved. Use a name other than A2A-Version, Content-Type,"
              + " or Authorization.");
    }
    return Map.of(apiKey.name(), apiKey.value());
  }

  private String accessToken(OAuthAuthentication oauth) {
    try {
      return tokenResolver.resolveAccessToken(
          oauth.oauthTokenEndpoint(),
          oauth.clientId(),
          oauth.clientSecret(),
          oauth.audience(),
          oauth.clientAuthentication().oauthConstant(),
          oauth.scopes());
    } catch (ConnectorException e) {
      // The token endpoint response can echo request data, so the message carries only the code.
      throw new ConnectorException(
          ERROR_CODE_A2A_CLIENT_AUTHENTICATION_FAILED,
          "Failed to get an OAuth 2.0 access token from the token endpoint (%s). Check the field 'Authentication'."
              .formatted(e.getErrorCode()),
          e);
    }
  }
}
