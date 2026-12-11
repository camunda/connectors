/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk;

import static org.mockito.Mockito.mock;

import io.camunda.connector.agenticai.a2a.client.common.configuration.A2aClientCommonConfigurationProperties.TransportConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.configuration.A2aClientCommonConfigurationProperties.TransportConfiguration.GrpcConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.NoAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.sdk.auth.A2aAuthenticationHeadersResolver;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aDocumentToPartConverter;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aSdkObjectConverter;
import io.camunda.connector.agenticai.a2a.client.common.sdk.http.A2aHttpClientFactory;
import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import java.util.List;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.AgentSkill;
import org.a2aproject.sdk.spec.TransportProtocol;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class A2aSdkClientFactoryClientTest {

  @Test
  void jsonRpcTransportRoutesThroughConfiguredProxy() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}");
        var client =
            buildClient(
                fakeProxy, agentCard(TransportProtocol.JSONRPC, "http://192.0.2.1:1/rpc"), false)) {
      fakeProxy.assertRoutes("POST http://192.0.2.1:1/rpc", () -> sendMessage(client));
    }
  }

  @Test
  void restTransportRoutesThroughConfiguredProxy() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}");
        var client =
            buildClient(
                fakeProxy, agentCard(TransportProtocol.HTTP_JSON, "http://192.0.2.1:1"), false)) {
      fakeProxy.assertRoutes("POST http://192.0.2.1:1/message:send", () -> sendMessage(client));
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void grpcTransportOpensConnectTunnelThroughConfiguredProxy(boolean useTls) throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}");
        var client =
            buildClient(fakeProxy, agentCard(TransportProtocol.GRPC, "192.0.2.1:1"), useTls)) {
      fakeProxy.assertRoutes("CONNECT 192.0.2.1:1", () -> sendMessage(client));
    }
  }

  private static A2aSdkClient buildClient(
      FakeProxyServer fakeProxy, A2aSdkAgentCard agentCard, boolean useTls) {
    final var proxySupport = new AgenticAiHttpProxySupport(fakeProxy.toProxyConfiguration());
    final var factory =
        new A2aSdkClientFactoryImpl(
            new TransportConfiguration(new GrpcConfiguration(useTls)),
            new A2aHttpClientFactory(proxySupport),
            proxySupport,
            mock(A2aSendMessageResponseHandler.class),
            mock(A2aDocumentToPartConverter.class),
            mock(A2aSdkObjectConverter.class),
            new A2aAuthenticationHeadersResolver(mock(OAuthClientCredentialsTokenResolver.class)));
    return factory.buildClient(
        agentCard,
        A2aSdkClientListener.NOOP,
        new A2aSdkClientConfigBuilder()
            .historyLength(3)
            .blocking(true)
            .authentication(new NoAuthentication())
            .build());
  }

  private static void sendMessage(A2aSdkClient client) {
    client.sendMessage(new A2aOutgoingMessage("hi", null, null, null, null));
  }

  private static A2aSdkAgentCard agentCard(TransportProtocol transport, String url) {
    return new A2aSdkAgentCard(
        AgentCard.builder()
            .name("Travel agent")
            .description("Helps with travel bookings")
            .supportedInterfaces(List.of(new AgentInterface(transport.asString(), url)))
            .version("1.0.0")
            .capabilities(AgentCapabilities.builder().build())
            .defaultInputModes(List.of("text"))
            .defaultOutputModes(List.of("text"))
            .skills(
                List.of(
                    AgentSkill.builder()
                        .id("hotel-booking")
                        .name("Hotel Booking")
                        .description("Book a hotel room")
                        .tags(List.of("booking"))
                        .build()))
            .build());
  }
}
