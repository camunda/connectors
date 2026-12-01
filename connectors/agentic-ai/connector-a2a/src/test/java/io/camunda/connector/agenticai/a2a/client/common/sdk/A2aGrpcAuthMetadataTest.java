/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.a2a.client.common.configuration.A2aClientCommonConfigurationProperties.TransportConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.configuration.A2aClientCommonConfigurationProperties.TransportConfiguration.GrpcConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.ApiKeyAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.ApiKeyAuthentication.ApiKeyLocation;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.Authentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.BasicAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.BearerAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.sdk.auth.A2aAuthHeadersSupplierFactory;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aDocumentToPartConverter;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aSdkObjectConverter;
import io.camunda.connector.agenticai.a2a.client.common.sdk.http.A2aHttpClientFactory;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.a2aproject.sdk.client.http.JdkA2AHttpClient;
import org.a2aproject.sdk.grpc.A2AServiceGrpc;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Verifies that the interceptor of the client delivers the credentials as gRPC metadata. The ITK
 * agent of a2a-python does not check credentials on gRPC, so a local server captures the metadata.
 */
class A2aGrpcAuthMetadataTest {

  private final Map<String, String> captured = new ConcurrentHashMap<>();
  private Server server;

  @BeforeEach
  void startServer() throws Exception {
    final ServerInterceptor capture =
        new ServerInterceptor() {
          @Override
          public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
              ServerCall<ReqT, RespT> call, Metadata headers, ServerCallHandler<ReqT, RespT> next) {
            for (String key : headers.keys()) {
              if (!key.endsWith("-bin")) {
                captured.put(
                    key, headers.get(Metadata.Key.of(key, Metadata.ASCII_STRING_MARSHALLER)));
              }
            }
            return next.startCall(call, headers);
          }
        };
    // the default service answers every call with UNIMPLEMENTED, which is enough to see the
    // metadata
    server =
        ServerBuilder.forPort(0)
            .addService(
                ServerInterceptors.intercept(new A2AServiceGrpc.A2AServiceImplBase() {}, capture))
            .build()
            .start();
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
  void sendsAnApiKeyHeaderAsMetadata() {
    callWith(new ApiKeyAuthentication(ApiKeyLocation.HEADER, "x-api-key", "key-1"));

    assertThat(captured).containsEntry("x-api-key", "key-1");
  }

  @Test
  void sendsNoCredentialsWithoutAuthentication() {
    callWith(null);

    assertThat(captured).doesNotContainKey("authorization");
  }

  private void callWith(Authentication authentication) {
    final var httpClientFactory = mock(A2aHttpClientFactory.class);
    when(httpClientFactory.createHttpClient()).thenReturn(new JdkA2AHttpClient());
    final var factory =
        new A2aSdkClientFactoryImpl(
            new TransportConfiguration(new GrpcConfiguration(false)),
            httpClientFactory,
            mock(A2aSendMessageResponseHandler.class),
            mock(A2aDocumentToPartConverter.class),
            mock(A2aSdkObjectConverter.class),
            new A2aAuthHeadersSupplierFactory(mock(OAuthClientCredentialsTokenResolver.class)));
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
                .supportedInterfaces(
                    List.of(new AgentInterface("GRPC", "localhost:" + server.getPort())))
                .build(),
            authentication);

    try (var client =
        factory.buildClient(
            card, A2aSdkClientListener.NOOP, new A2aSdkClientConfig(0, true, null))) {
      try {
        client.sendMessage(new A2aOutgoingMessage("hello", null, null, null, null));
      } catch (RuntimeException expected) {
        // UNIMPLEMENTED: only the metadata of the call matters
      }
    }
  }
}
