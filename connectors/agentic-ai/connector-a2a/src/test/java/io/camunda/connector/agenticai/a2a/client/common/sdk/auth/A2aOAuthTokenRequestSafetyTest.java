/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.auth;

import static io.camunda.connector.agenticai.a2a.client.common.A2aErrorCodes.ERROR_CODE_A2A_CLIENT_AUTHENTICATION_FAILED;
import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.OAuthAuthentication;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import io.camunda.connector.http.client.authentication.OAuthService;
import io.camunda.connector.http.client.authentication.cacheimpl.CaffeineOAuthTokenCache;
import io.camunda.connector.http.client.client.apache.CustomApacheHttpClient;
import io.camunda.connector.test.utils.annotation.SlowTest;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The OAuth token request follows no redirects. A failed request's response does not appear in the
 * A2A error.
 */
@SlowTest
class A2aOAuthTokenRequestSafetyTest {

  private static final String BODY_MARKER = "test-token-response-body";
  private static final String HEADER_MARKER = "test-token-response-header";

  private final List<String> requestedPaths = new CopyOnWriteArrayList<>();
  private final A2aAuthenticationHeadersResolver resolver =
      new A2aAuthenticationHeadersResolver(
          new OAuthClientCredentialsTokenResolver(
              new OAuthService(), new CaffeineOAuthTokenCache(), new CustomApacheHttpClient()));

  private HttpServer server;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/redirect",
        exchange -> {
          requestedPaths.add(exchange.getRequestURI().getPath());
          exchange.getResponseHeaders().add("Location", "/token");
          exchange.sendResponseHeaders(302, -1);
          exchange.close();
        });
    server.createContext(
        "/token",
        exchange -> {
          requestedPaths.add(exchange.getRequestURI().getPath());
          var body = "{\"access_token\":\"t\",\"expires_in\":60}".getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, body.length);
          exchange.getResponseBody().write(body);
          exchange.close();
        });
    server.start();
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  @Test
  void followsNoRedirectOnTheTokenRequest() {
    assertThatThrownBy(() -> resolver.resolveHeaders(oauth("/redirect")))
        .isInstanceOf(ConnectorException.class)
        .extracting(e -> ((ConnectorException) e).getErrorCode())
        .isEqualTo(ERROR_CODE_A2A_CLIENT_AUTHENTICATION_FAILED);

    assertThat(requestedPaths).containsExactly("/redirect");
  }

  @ParameterizedTest
  @ValueSource(ints = {200, 500})
  void redactsMalformedAndRejectedTokenResponses(int status) {
    server.createContext(
        "/error",
        exchange -> {
          var body = BODY_MARKER.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("X-Diagnostic", HEADER_MARKER);
          exchange.sendResponseHeaders(status, body.length);
          exchange.getResponseBody().write(body);
          exchange.close();
        });

    assertThatThrownBy(() -> resolver.resolveHeaders(oauth("/error")))
        .isInstanceOf(ConnectorException.class)
        .hasMessageNotContainingAny(BODY_MARKER, HEADER_MARKER)
        .hasNoCause()
        .extracting(e -> ((ConnectorException) e).getErrorCode())
        .isEqualTo(ERROR_CODE_A2A_CLIENT_AUTHENTICATION_FAILED);
  }

  @Test
  void resolvesTheTokenFromAnEndpointWithoutRedirect() {
    assertThat(resolver.resolveHeaders(oauth("/token"))).containsEntry("Authorization", "Bearer t");
  }

  private OAuthAuthentication oauth(String path) {
    return new OAuthAuthentication(
        "http://127.0.0.1:" + server.getAddress().getPort() + path,
        "client-id",
        "oauth-secret",
        null,
        castToNonNull(null),
        null);
  }
}
