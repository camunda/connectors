/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk;

import io.a2a.spec.AgentCapabilities;
import io.a2a.spec.AgentCard;
import io.a2a.spec.AgentSkill;
import io.a2a.spec.Message;
import io.a2a.spec.TextPart;
import io.a2a.spec.TransportProtocol;
import io.camunda.connector.agenticai.a2a.client.common.configuration.A2aClientCommonConfigurationProperties.TransportConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.configuration.A2aClientCommonConfigurationProperties.TransportConfiguration.GrpcConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.sdk.http.A2aHttpClientFactory;
import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import java.util.List;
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
      fakeProxy.assertRoutes("POST http://192.0.2.1:1/v1/message:send", () -> sendMessage(client));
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
      FakeProxyServer fakeProxy, AgentCard agentCard, boolean useTls) {
    final var proxySupport = new AgenticAiHttpProxySupport(fakeProxy.toProxyConfiguration());
    final var factory =
        new A2aSdkClientFactoryImpl(
            new TransportConfiguration(new GrpcConfiguration(useTls)),
            new A2aHttpClientFactory(proxySupport),
            proxySupport);
    return factory.buildClient(
        agentCard,
        (event, card) -> {},
        new A2aSdkClientConfigBuilder().historyLength(3).blocking(true).build());
  }

  private static void sendMessage(A2aSdkClient client) {
    client.sendMessage(
        new Message.Builder().role(Message.Role.USER).parts(List.of(new TextPart("hi"))).build());
  }

  private static AgentCard agentCard(TransportProtocol transport, String url) {
    return new AgentCard.Builder()
        .name("Travel agent")
        .description("Helps with travel bookings")
        .url(url)
        .preferredTransport(transport.asString())
        .version("1.0.0")
        .capabilities(new AgentCapabilities.Builder().build())
        .defaultInputModes(List.of("text"))
        .defaultOutputModes(List.of("text"))
        .skills(
            List.of(
                new AgentSkill.Builder()
                    .id("hotel-booking")
                    .name("Hotel Booking")
                    .description("Book a hotel room")
                    .tags(List.of("booking"))
                    .build()))
        .protocolVersion("0.3.0")
        .build();
  }
}
