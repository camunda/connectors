/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.auth;

import static io.camunda.connector.agenticai.a2a.client.common.A2aErrorCodes.ERROR_CODE_A2A_CLIENT_AUTHENTICATION_UNSUPPORTED;

import io.camunda.connector.agenticai.a2a.client.common.model.auth.ApiKeyAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.ApiKeyAuthentication.ApiKeyLocation;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.Authentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.BasicAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.BearerAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.NoAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.OAuthAuthentication;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * Turns an {@link Authentication} into a supplier of HTTP headers. The supplier runs for each
 * request, so a long-running client never sends an expired OAuth token.
 */
public class A2aAuthHeadersSupplierFactory {

  private static final String AUTHORIZATION = "Authorization";

  private final OAuthClientCredentialsTokenResolver tokenResolver;

  public A2aAuthHeadersSupplierFactory(OAuthClientCredentialsTokenResolver tokenResolver) {
    this.tokenResolver = tokenResolver;
  }

  public Supplier<Map<String, String>> create(@Nullable Authentication authentication) {
    if (authentication == null) {
      return Map::of;
    }

    return switch (authentication) {
      case NoAuthentication ignored -> Map::of;
      case BasicAuthentication basic ->
          () -> Map.of(AUTHORIZATION, "Basic " + basicCredentials(basic));
      case BearerAuthentication bearer -> () -> Map.of(AUTHORIZATION, "Bearer " + bearer.token());
      case ApiKeyAuthentication apiKey -> {
        // The SDK interceptors change headers and the payload, not the request URL. An API key in
        // the query would need a wrapper around the HTTP client, and gRPC has no query.
        if (apiKey.apiKeyLocation() != ApiKeyLocation.HEADER) {
          throw new ConnectorException(
              ERROR_CODE_A2A_CLIENT_AUTHENTICATION_UNSUPPORTED,
              "The A2A client cannot send an API key in the query yet. Set the API key location to 'Header'.");
        }
        yield () -> Map.of(apiKey.name(), apiKey.value());
      }
      case OAuthAuthentication oauth -> () -> oauthHeaders(oauth);
    };
  }

  /** Whether the authentication sends credentials at all. */
  public static boolean sendsCredentials(@Nullable Authentication authentication) {
    return authentication != null && !(authentication instanceof NoAuthentication);
  }

  private static String basicCredentials(BasicAuthentication basic) {
    return Base64.getEncoder()
        .encodeToString(
            (basic.username() + ":" + basic.password()).getBytes(StandardCharsets.UTF_8));
  }

  private Map<String, String> oauthHeaders(OAuthAuthentication oauth) {
    try {
      final var accessToken =
          tokenResolver.resolveAccessToken(
              oauth.oauthTokenEndpoint(),
              oauth.clientId(),
              oauth.clientSecret(),
              oauth.audience(),
              oauth.clientAuthentication().oauthConstant(),
              oauth.scopes());
      return Map.of(AUTHORIZATION, "Bearer " + accessToken);
    } catch (ConnectorException e) {
      final var responseBody = extractResponseBody(e.getErrorVariables());
      throw new ConnectorException(
          e.getErrorCode(),
          "A2A client authentication failed: %s%s"
              .formatted(e.getMessage(), responseBody != null ? " - " + responseBody : ""),
          e,
          e.getErrorVariables());
    }
  }

  private static @Nullable Object extractResponseBody(
      @Nullable Map<String, Object> errorVariables) {
    if (errorVariables == null) {
      return null;
    }
    final var response = errorVariables.get("response");
    return response instanceof Map<?, ?> responseMap ? responseMap.get("body") : null;
  }
}
