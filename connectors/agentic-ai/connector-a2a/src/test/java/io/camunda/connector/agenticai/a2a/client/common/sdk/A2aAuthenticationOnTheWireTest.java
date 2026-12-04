/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk;

import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sun.net.httpserver.HttpServer;
import io.camunda.connector.agenticai.a2a.client.common.configuration.A2aClientCommonConfigurationProperties.TransportConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.configuration.A2aClientCommonConfigurationProperties.TransportConfiguration.GrpcConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.A2aAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.ApiKeyAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.BearerAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.NoAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.OAuthAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.sdk.auth.A2aAuthenticationHeadersResolver;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aDocumentToPartConverter;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aSdkObjectConverter;
import io.camunda.connector.agenticai.a2a.client.common.sdk.http.A2aHttpClientFactory;
import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import io.camunda.connector.http.client.authentication.OAuthService;
import io.camunda.connector.http.client.authentication.cacheimpl.CaffeineOAuthTokenCache;
import io.camunda.connector.http.client.client.apache.CustomApacheHttpClient;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.test.utils.annotation.SlowTest;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.a2aproject.sdk.client.http.JdkA2AHttpClient;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.HTTPAuthSecurityScheme;
import org.a2aproject.sdk.spec.SecurityScheme;
import org.a2aproject.sdk.spec.TransportProtocol;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Checks the credentials and the rejection handling of the HTTP transports on the wire. */
@SlowTest
class A2aAuthenticationOnTheWireTest {

  private static final Map<String, SecurityScheme> SECURITY_SCHEMES =
      Map.of("bearerAuth", HTTPAuthSecurityScheme.builder().scheme("bearer").build());

  private final List<Map<String, String>> requests = new CopyOnWriteArrayList<>();
  private final OAuthClientCredentialsTokenResolver tokenResolver =
      mock(OAuthClientCredentialsTokenResolver.class);
  private HttpServer server;
  private int status = 500;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/",
        exchange -> {
          requests.add(
              Map.of(
                  "authorization",
                  String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")),
                  "x-api-key",
                  String.valueOf(exchange.getRequestHeaders().getFirst("X-API-Key"))));
          exchange.sendResponseHeaders(status, -1);
          exchange.close();
        });
    server.start();
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  @ParameterizedTest
  @EnumSource(
      value = TransportProtocol.class,
      names = {"JSONRPC", "HTTP_JSON"})
  void sendsTheBearerTokenWithEveryCall(TransportProtocol transport) {
    callTwice(transport, new BearerAuthentication("wire-token"));

    assertThat(requests)
        .hasSize(2)
        .allSatisfy(
            headers -> assertThat(headers).containsEntry("authorization", "Bearer wire-token"));
  }

  @ParameterizedTest
  @EnumSource(
      value = TransportProtocol.class,
      names = {"JSONRPC", "HTTP_JSON"})
  void sendsTheApiKeyInTheConfiguredHeader(TransportProtocol transport) {
    callTwice(transport, new ApiKeyAuthentication("X-API-Key", "key-1"));

    assertThat(requests)
        .hasSize(2)
        .allSatisfy(headers -> assertThat(headers).containsEntry("x-api-key", "key-1"));
  }

  @ParameterizedTest
  @EnumSource(
      value = TransportProtocol.class,
      names = {"JSONRPC", "HTTP_JSON"})
  void sendsTheApiKeyInTheAuthorizationHeader(TransportProtocol transport) {
    callTwice(transport, new ApiKeyAuthentication("Authorization", "ApiKey key-1"));

    assertThat(requests)
        .hasSize(2)
        .allSatisfy(headers -> assertThat(headers).containsEntry("authorization", "ApiKey key-1"));
  }

  @ParameterizedTest
  @EnumSource(
      value = TransportProtocol.class,
      names = {"JSONRPC", "HTTP_JSON"})
  void resolvesTheOAuthTokenForEachCall(TransportProtocol transport) {
    when(tokenResolver.resolveAccessToken(
            anyString(), anyString(), anyString(), any(), anyString(), any()))
        .thenReturn("token-1", "token-2");

    callTwice(
        transport,
        new OAuthAuthentication(
            "https://idp.example.com/token", "client", "secret", null, castToNonNull(null), null));

    verify(tokenResolver, times(2))
        .resolveAccessToken(
            eq("https://idp.example.com/token"),
            eq("client"),
            eq("secret"),
            any(),
            anyString(),
            any());
    assertThat(requests)
        .extracting(headers -> headers.get("authorization"))
        .containsExactly("Bearer token-1", "Bearer token-2");
  }

  @ParameterizedTest
  @EnumSource(
      value = TransportProtocol.class,
      names = {"JSONRPC", "HTTP_JSON"})
  void namesTheSecuritySchemesWhenTheAgentRejectsTheCall(TransportProtocol transport) {
    status = 401;

    try (var client = newClient(transport, new BearerAuthentication("wrong-token"))) {
      assertThatThrownBy(
              () -> client.sendMessage(new A2aOutgoingMessage("Hello", null, null, null, null)))
          .isInstanceOf(ConnectorException.class)
          .hasFieldOrPropertyWithValue("errorCode", "A2A_CLIENT_AUTHENTICATION_FAILED")
          .hasMessage(
              "The remote agent rejected the request (HTTP 401). The Agent Card declares these"
                  + " security schemes: bearerAuth. Check the field 'Authentication'.")
          .message()
          .doesNotContain("wrong-token");
    }
  }

  @ParameterizedTest
  @EnumSource(
      value = TransportProtocol.class,
      names = {"JSONRPC", "HTTP_JSON"})
  void reportsUnauthenticatedPollingAsATaskRetrievalFailure(TransportProtocol transport) {
    status = 401;

    try (var client = newClient(transport, new NoAuthentication())) {
      assertThatThrownBy(() -> client.getTask("task-1", 1))
          .isInstanceOf(ConnectorException.class)
          .hasFieldOrPropertyWithValue("errorCode", "A2A_CLIENT_TASK_RETRIEVAL_FAILED");
    }
  }

  @ParameterizedTest
  @EnumSource(
      value = TransportProtocol.class,
      names = {"JSONRPC", "HTTP_JSON"})
  void rejectsAnOAuthRedirectWithoutSendingAnAgentRequest(TransportProtocol transport) {
    server.createContext(
        "/oauth/token",
        exchange -> {
          exchange.getResponseHeaders().add("Location", "/");
          exchange.sendResponseHeaders(302, -1);
          exchange.close();
        });
    final var realTokenResolver =
        new OAuthClientCredentialsTokenResolver(
            new OAuthService(), new CaffeineOAuthTokenCache(), new CustomApacheHttpClient());

    try (var client =
        newClient(
            transport,
            new OAuthAuthentication(
                "http://localhost:" + server.getAddress().getPort() + "/oauth/token",
                "client",
                "secret",
                null,
                castToNonNull(null),
                null),
            realTokenResolver)) {
      assertThatThrownBy(
              () -> client.sendMessage(new A2aOutgoingMessage("Hello", null, null, null, null)))
          .isInstanceOf(ConnectorException.class)
          .hasFieldOrPropertyWithValue("errorCode", "A2A_CLIENT_AUTHENTICATION_FAILED")
          .hasMessageContaining("(302)")
          .hasNoCause();
    }
    assertThat(requests).isEmpty();
  }

  private void callTwice(TransportProtocol transport, A2aAuthentication authentication) {
    try (var client = newClient(transport, authentication)) {
      try {
        client.getTask("task-1", 1);
      } catch (RuntimeException expected) {
        // the stub server answers 500, the headers are what counts
      }
      try {
        client.sendMessage(new A2aOutgoingMessage("Hello", null, null, castToNonNull(null), null));
      } catch (RuntimeException expected) {
        // the stub server answers 500, the headers are what counts
      }
    }
  }

  private A2aSdkClient newClient(TransportProtocol transport, A2aAuthentication authentication) {
    return newClient(transport, authentication, tokenResolver);
  }

  private A2aSdkClient newClient(
      TransportProtocol transport,
      A2aAuthentication authentication,
      OAuthClientCredentialsTokenResolver resolver) {
    final var httpClientFactory = mock(A2aHttpClientFactory.class);
    when(httpClientFactory.createHttpClient()).thenReturn(new JdkA2AHttpClient());
    final var factory =
        new A2aSdkClientFactoryImpl(
            new TransportConfiguration(new GrpcConfiguration(false)),
            httpClientFactory,
            new AgenticAiHttpProxySupport(ProxyConfiguration.NONE),
            mock(A2aSendMessageResponseHandler.class),
            mock(A2aDocumentToPartConverter.class),
            mock(A2aSdkObjectConverter.class),
            new A2aAuthenticationHeadersResolver(resolver));
    final var card =
        new A2aSdkAgentCard(
            AgentCard.builder()
                .name("Test agent")
                .description("Test agent description")
                .version("1.0.0")
                .capabilities(AgentCapabilities.builder().build())
                .defaultInputModes(List.of("text"))
                .defaultOutputModes(List.of("text"))
                .skills(List.of())
                .securitySchemes(SECURITY_SCHEMES)
                .supportedInterfaces(
                    List.of(
                        new AgentInterface(
                            transport.asString(),
                            "http://localhost:" + server.getAddress().getPort())))
                .build());
    return factory.buildClient(
        card,
        A2aSdkClientListener.NOOP,
        new A2aSdkClientConfigBuilder()
            .historyLength(1)
            .blocking(true)
            .authentication(authentication)
            .build());
  }
}
