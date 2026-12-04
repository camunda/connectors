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

import com.sun.net.httpserver.HttpServer;
import io.camunda.connector.agenticai.a2a.client.common.configuration.A2aClientCommonConfigurationProperties.TransportConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.configuration.A2aClientCommonConfigurationProperties.TransportConfiguration.GrpcConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.NoAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.sdk.auth.A2aAuthenticationHeadersResolver;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aDocumentToPartConverter;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aSdkObjectConverter;
import io.camunda.connector.agenticai.a2a.client.common.sdk.http.A2aHttpClientFactory;
import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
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
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.a2aproject.sdk.client.http.JdkA2AHttpClient;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.TransportProtocol;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Checks the header on the wire, because the SDK and not this connector adds it. */
@SlowTest
class A2aVersionHeaderOnTheWireTest {

  private final List<String> versionHeaders = new CopyOnWriteArrayList<>();
  private HttpServer server;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/",
        exchange -> {
          versionHeaders.add(String.valueOf(exchange.getRequestHeaders().getFirst("A2A-Version")));
          exchange.sendResponseHeaders(500, -1);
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
  void sendsVersionHeaderOnEveryRequest(TransportProtocol transport) {
    getTaskAndSendMessage(transport, "http://localhost:" + server.getAddress().getPort());

    assertThat(versionHeaders).hasSize(2).containsOnly("1.0");
  }

  @Test
  void sendsVersionMetadataOnEveryGrpcCall() throws IOException {
    final var versionKey = Metadata.Key.of("a2a-version", Metadata.ASCII_STRING_MARSHALLER);
    final Server grpcServer =
        ServerBuilder.forPort(0)
            .fallbackHandlerRegistry(
                new HandlerRegistry() {
                  @Override
                  public ServerMethodDefinition<?, ?> lookupMethod(
                      String methodName, String authority) {
                    return ServerMethodDefinition.create(
                        MethodDescriptor.newBuilder(new RawMarshaller(), new RawMarshaller())
                            .setType(MethodDescriptor.MethodType.UNARY)
                            .setFullMethodName(methodName)
                            .build(),
                        (call, headers) -> {
                          versionHeaders.add(String.valueOf(headers.get(versionKey)));
                          call.close(Status.UNIMPLEMENTED, new Metadata());
                          return new ServerCall.Listener<>() {};
                        });
                  }
                })
            .build()
            .start();
    try {
      getTaskAndSendMessage(TransportProtocol.GRPC, "localhost:" + grpcServer.getPort());
    } finally {
      grpcServer.shutdownNow();
    }

    assertThat(versionHeaders).hasSize(2).containsOnly("1.0");
  }

  private static void getTaskAndSendMessage(TransportProtocol transport, String url) {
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
            new A2aAuthenticationHeadersResolver(mock(OAuthClientCredentialsTokenResolver.class)));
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
                .supportedInterfaces(List.of(new AgentInterface(transport.asString(), url)))
                .build());

    try (var client =
        factory.buildClient(
            card,
            A2aSdkClientListener.NOOP,
            new A2aSdkClientConfigBuilder()
                .historyLength(1)
                .blocking(true)
                .authentication(new NoAuthentication())
                .build())) {
      try {
        client.getTask("task-1", 1);
      } catch (RuntimeException expected) {
        // the stub server fails every call, the header is what counts
      }
      try {
        client.sendMessage(new A2aOutgoingMessage("Hello", null, null, null, null));
      } catch (RuntimeException expected) {
        // the stub server fails every call, the header is what counts
      }
    }
  }

  private static final class RawMarshaller implements MethodDescriptor.Marshaller<InputStream> {
    @Override
    public InputStream stream(InputStream value) {
      return value;
    }

    @Override
    public InputStream parse(InputStream stream) {
      return new ByteArrayInputStream(new byte[0]);
    }
  }
}
