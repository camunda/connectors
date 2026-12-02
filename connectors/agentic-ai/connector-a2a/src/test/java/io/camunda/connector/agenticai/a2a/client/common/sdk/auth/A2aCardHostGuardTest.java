/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.auth;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.api.error.ConnectorException;
import java.util.List;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.junit.jupiter.api.Test;

class A2aCardHostGuardTest {

  private static AgentCard card(AgentInterface... interfaces) {
    return AgentCard.builder()
        .name("Test agent")
        .description("Test agent description")
        .version("1.0.0")
        .capabilities(AgentCapabilities.builder().build())
        .defaultInputModes(List.of("text"))
        .defaultOutputModes(List.of("text"))
        .skills(List.of())
        .supportedInterfaces(List.of(interfaces))
        .build();
  }

  @Test
  void acceptsInterfacesOnTheServerHostEvenOnAnotherPort() {
    final var card =
        card(
            new AgentInterface("JSONRPC", "https://agent.example.com/a2a"),
            new AgentInterface("GRPC", "agent.example.com:9090"));

    assertThatCode(() -> A2aCardHostGuard.verify(card, "https://agent.example.com", null))
        .doesNotThrowAnyException();
  }

  @Test
  void comparesHostsWithoutCase() {
    final var card = card(new AgentInterface("JSONRPC", "https://AGENT.example.com/a2a"));

    assertThatCode(() -> A2aCardHostGuard.verify(card, "https://agent.EXAMPLE.com", null))
        .doesNotThrowAnyException();
  }

  @Test
  void rejectsAnInterfaceOnAForeignHostAndNamesTheTrustedHostsField() {
    final var card = card(new AgentInterface("JSONRPC", "https://evil.example.net/a2a"));

    assertThatThrownBy(() -> A2aCardHostGuard.verify(card, "https://agent.example.com", null))
        .isInstanceOf(ConnectorException.class)
        .hasMessageContaining("evil.example.net")
        .hasMessageContaining("Additional trusted hosts");
  }

  @Test
  void acceptsAForeignHostFromTheTrustedList() {
    final var card = card(new AgentInterface("GRPC", "grpc.example.com:443"));

    assertThatCode(() ->
            A2aCardHostGuard.verify(card, "https://agent.example.com", List.of("GRPC.example.com")))
        .doesNotThrowAnyException();
  }

  @Test
  void checksEveryInterface() {
    final var card =
        card(
            new AgentInterface("JSONRPC", "https://agent.example.com/a2a"),
            new AgentInterface("GRPC", "elsewhere.example.org:443"));

    assertThatThrownBy(() -> A2aCardHostGuard.verify(card, "https://agent.example.com", null))
        .isInstanceOf(ConnectorException.class)
        .hasMessageContaining("elsewhere.example.org");
  }

  @Test
  void readsTheHostOfAUrlWithAQueryAndAFragment() {
    final var card =
        card(
            new AgentInterface(
                "JSONRPC", "https://agent.example.com/a2a?next=https://x.example.net#top"));

    assertThatCode(() -> A2aCardHostGuard.verify(card, "https://agent.example.com", null))
        .doesNotThrowAnyException();
  }

  @Test
  void readsTheHostOfAGrpcTargetWithoutAScheme() {
    final var card = card(new AgentInterface("GRPC", "agent.example.com:9090"));

    assertThatCode(() -> A2aCardHostGuard.verify(card, "agent.example.com:443", null))
        .doesNotThrowAnyException();
  }
}
