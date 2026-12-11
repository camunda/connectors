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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.a2a.client.common.configuration.A2aClientCommonConfigurationProperties.TransportConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.configuration.A2aClientCommonConfigurationProperties.TransportConfiguration.GrpcConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.A2aAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.ApiKeyAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.BasicAuthentication;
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
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.grpc.HandlerRegistry;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.ServerCall;
import io.grpc.ServerMethodDefinition;
import io.grpc.Status;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.a2aproject.sdk.client.http.JdkA2AHttpClient;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.HTTPAuthSecurityScheme;
import org.a2aproject.sdk.spec.TransportProtocol;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Checks that the gRPC transport sends the credentials as call metadata. */
@SlowTest
class A2aGrpcAuthMetadataTest {

  private final Map<String, String> captured = new ConcurrentHashMap<>();
  private final List<String> authorizations = new CopyOnWriteArrayList<>();
  private final OAuthClientCredentialsTokenResolver tokenResolver =
      mock(OAuthClientCredentialsTokenResolver.class);
  private Status status = Status.UNIMPLEMENTED;
  private Server server;

  @BeforeEach
  void startServer() throws IOException {
    server =
        ServerBuilder.forPort(0).fallbackHandlerRegistry(new CapturingRegistry()).build().start();
  }

  @AfterEach
  void stopServer() {
    server.shutdownNow();
  }

  @Test
  void sendsABearerTokenAsMetadata() {
    callWith(new BearerAuthentication("grpc-token"));

    assertThat(captured).containsEntry("authorization", "Bearer grpc-token");
  }

  @Test
  void sendsBasicCredentialsAsMetadata() {
    callWith(new BasicAuthentication("user", "secret"));

    assertThat(captured).containsEntry("authorization", "Basic dXNlcjpzZWNyZXQ=");
  }

  @Test
  void sendsAnApiKeyAsMetadata() {
    callWith(new ApiKeyAuthentication("X-API-Key", "key-1"));

    assertThat(captured).containsEntry("x-api-key", "key-1");
  }

  @Test
  void sendsNoCredentialsWithoutAuthentication() {
    callWith(new NoAuthentication());

    assertThat(captured).isNotEmpty().doesNotContainKey("authorization");
  }

  @Test
  void resolvesTheOAuthTokenForEachCall() {
    when(tokenResolver.resolveAccessToken(
            anyString(), anyString(), anyString(), any(), anyString(), any()))
        .thenReturn("token-1", "token-2");

    try (var client =
        newClient(
            new OAuthAuthentication(
                "https://idp.example.com/token",
                "client",
                "secret",
                null,
                castToNonNull(null),
                null))) {
      getTaskIgnoringTheResponse(client);
      getTaskIgnoringTheResponse(client);
    }

    assertThat(authorizations).containsExactly("Bearer token-1", "Bearer token-2");
    verify(tokenResolver, times(2))
        .resolveAccessToken(anyString(), anyString(), anyString(), any(), anyString(), any());
  }

  @Test
  void namesTheSecuritySchemesWhenTheAgentRejectsTheCall() {
    status = Status.UNAUTHENTICATED.withDescription("invalid token");

    try (var client = newClient(new BearerAuthentication("wrong-token"))) {
      assertThatThrownBy(
              () -> client.sendMessage(new A2aOutgoingMessage("Hello", null, null, null, null)))
          .isInstanceOf(ConnectorException.class)
          .hasFieldOrPropertyWithValue("errorCode", "A2A_CLIENT_AUTHENTICATION_FAILED")
          .hasMessage(
              "The remote agent rejected the request (gRPC UNAUTHENTICATED). The Agent Card"
                  + " declares these security schemes: bearerAuth. Check the field 'Authentication'.");
    }
  }

  @Test
  void reportsAPermissionDeniedRejection() {
    status = Status.PERMISSION_DENIED;

    try (var client = newClient(new BearerAuthentication("token"))) {
      assertThatThrownBy(
              () -> client.sendMessage(new A2aOutgoingMessage("Hello", null, null, null, null)))
          .isInstanceOf(ConnectorException.class)
          .hasFieldOrPropertyWithValue("errorCode", "A2A_CLIENT_AUTHENTICATION_FAILED")
          .hasMessageStartingWith(
              "The remote agent rejected the request (gRPC PERMISSION_DENIED).");
    }
  }

  @Test
  void failsWithAnAuthenticationErrorWhenTheOAuthTokenRequestFails() {
    when(tokenResolver.resolveAccessToken(
            anyString(), anyString(), anyString(), any(), anyString(), any()))
        .thenThrow(new ConnectorException("OAUTH_TOKEN_ERROR", "token endpoint unavailable"));

    try (var client =
        newClient(
            new OAuthAuthentication(
                "https://idp.example.com/token",
                "client",
                "secret",
                null,
                castToNonNull(null),
                null))) {
      assertThatThrownBy(
              () -> client.sendMessage(new A2aOutgoingMessage("Hello", null, null, null, null)))
          .isInstanceOf(ConnectorException.class)
          .hasFieldOrPropertyWithValue("errorCode", "A2A_CLIENT_AUTHENTICATION_FAILED");
    }
    assertThat(captured).isEmpty();
  }

  private void callWith(A2aAuthentication authentication) {
    try (var client = newClient(authentication)) {
      getTaskIgnoringTheResponse(client);
    }
  }

  private static void getTaskIgnoringTheResponse(A2aSdkClient client) {
    try {
      client.getTask("task-1", 1);
    } catch (RuntimeException expected) {
      // the stub server answers UNIMPLEMENTED, the metadata is what counts
    }
  }

  private A2aSdkClient newClient(A2aAuthentication authentication) {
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
            new A2aAuthenticationHeadersResolver(tokenResolver));
    final var card =
        new A2aSdkAgentCard(
            AgentCard.builder()
                .name("grpc agent")
                .description("grpc agent")
                .version("1.0.0")
                .capabilities(AgentCapabilities.builder().build())
                .defaultInputModes(List.of("text"))
                .defaultOutputModes(List.of("text"))
                .skills(List.of())
                .securitySchemes(
                    Map.of("bearerAuth", HTTPAuthSecurityScheme.builder().scheme("bearer").build()))
                .supportedInterfaces(
                    List.of(
                        new AgentInterface(
                            TransportProtocol.GRPC.asString(), "localhost:" + server.getPort())))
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

  /** Answers every method: captures the metadata, then closes the call with {@link #status}. */
  private final class CapturingRegistry extends HandlerRegistry {

    @Override
    public @Nullable ServerMethodDefinition<?, ?> lookupMethod(
        String methodName, @Nullable String authority) {
      final MethodDescriptor<InputStream, InputStream> method =
          MethodDescriptor.<InputStream, InputStream>newBuilder()
              .setType(MethodDescriptor.MethodType.UNKNOWN)
              .setFullMethodName(methodName)
              .setRequestMarshaller(new PassThroughMarshaller())
              .setResponseMarshaller(new PassThroughMarshaller())
              .build();
      return ServerMethodDefinition.create(
          method,
          (ServerCall<InputStream, InputStream> call, Metadata headers) -> {
            for (String key : headers.keys()) {
              if (!key.endsWith(Metadata.BINARY_HEADER_SUFFIX)) {
                final var value =
                    headers.get(Metadata.Key.of(key, Metadata.ASCII_STRING_MARSHALLER));
                if (value != null) {
                  captured.put(key, value);
                }
              }
            }
            final var authorization =
                headers.get(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER));
            if (authorization != null) {
              authorizations.add(authorization);
            }
            call.close(status, new Metadata());
            return new ServerCall.Listener<>() {};
          });
    }
  }

  private static final class PassThroughMarshaller
      implements MethodDescriptor.Marshaller<InputStream> {

    @Override
    public InputStream stream(InputStream value) {
      return value;
    }

    @Override
    public InputStream parse(InputStream stream) {
      try {
        return new ByteArrayInputStream(stream.readAllBytes());
      } catch (IOException e) {
        throw new IllegalStateException(e);
      }
    }
  }
}
