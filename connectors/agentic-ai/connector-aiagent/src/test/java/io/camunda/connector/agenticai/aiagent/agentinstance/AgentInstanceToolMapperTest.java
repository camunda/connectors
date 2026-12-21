/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agentinstance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolHandler;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistry;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistryImpl;
import io.camunda.connector.agenticai.aiagent.tool.runtime.builtin.ReturnDocumentTool;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AgentInstanceToolMapperTest {

  private static final ToolDefinition RUNTIME_TOOL =
      ToolDefinition.runtime("acme_lookup", "Looks up a customer", Map.of("type", "object"));

  private final AgentInstanceToolMapper mapper =
      new AgentInstanceToolMapper(new GatewayToolHandlerRegistryImpl(List.of()));

  @Test
  void adHocToolFallsBackToItsNameAsElementId() {
    final var tool =
        ToolDefinition.builder()
            .name("getWeather")
            .description("Get the weather forecast")
            .inputSchema(Map.of("type", "object"))
            .build();
    final var mapped = mapper.mapTools(List.of(tool));

    assertThat(mapped)
        .singleElement()
        .satisfies(agentTool -> {
          assertThat(agentTool.getName()).isEqualTo("getWeather");
          assertThat(agentTool.getDescription()).isEqualTo("Get the weather forecast");
          assertThat(agentTool.getElementId()).isEqualTo("getWeather");
        });
  }

  @Test
  void runtimeToolHasNoElementIdAndIsNotLookedUpInTheGatewayRegistry() {
    final var gatewayToolHandlers = mock(GatewayToolHandlerRegistry.class);

    final var mapped =
        new AgentInstanceToolMapper(gatewayToolHandlers).mapTools(List.of(RUNTIME_TOOL));

    assertThat(mapped)
        .singleElement()
        .satisfies(agentTool -> {
          assertThat(agentTool.getName()).isEqualTo("acme_lookup");
          assertThat(agentTool.getDescription()).isEqualTo("Looks up a customer");
          assertThat(agentTool.getElementId()).isNull();
        });
    verifyNoInteractions(gatewayToolHandlers);
  }

  @Test
  void theBuiltInReturnDocumentToolHasNoElementId() {
    final var mapped = mapper.mapTools(List.of(new ReturnDocumentTool().definition()));

    assertThat(mapped)
        .singleElement()
        .satisfies(agentTool -> {
          assertThat(agentTool.getName()).isEqualTo("c8__return_document");
          assertThat(agentTool.getElementId()).isNull();
        });
  }

  @Test
  void gatewayToolStoredWithoutMetadataResolvesElementIdFromTheHandlerOfItsName() {
    final var handler = mock(GatewayToolHandler.class);
    when(handler.type()).thenReturn("fakeGateway");
    when(handler.isGatewayManaged("MCP_McpTest___greet")).thenReturn(true);
    when(handler.resolveElementId("MCP_McpTest___greet")).thenReturn("McpTest");
    final var mapper =
        new AgentInstanceToolMapper(new GatewayToolHandlerRegistryImpl(List.of(handler)));
    final var tool =
        ToolDefinition.builder()
            .name("MCP_McpTest___greet")
            .description("Greet someone")
            .inputSchema(Map.of("type", "object"))
            .build();
    final var mapped = mapper.mapTools(List.of(tool));

    assertThat(mapped)
        .singleElement()
        .satisfies(agentTool -> {
          assertThat(agentTool.getName()).isEqualTo("MCP_McpTest___greet");
          assertThat(agentTool.getDescription()).isEqualTo("Greet someone");
          assertThat(agentTool.getElementId()).isEqualTo("McpTest");
        });
  }

  @Test
  void gatewayToolOfAnyNameResolvesItsElementIdFromItsMetadata() {
    final var handler = mock(GatewayToolHandler.class);
    when(handler.type()).thenReturn("fakeGateway");
    final var metadataMapper =
        new AgentInstanceToolMapper(new GatewayToolHandlerRegistryImpl(List.of(handler)));
    final var tool =
        new ToolDefinition("sandbox_exec", "Runs code", Map.of("type", "object"))
            .withGateway("fakeGateway", "sandboxElement");

    final var mapped = metadataMapper.mapTools(List.of(tool));

    assertThat(mapped)
        .singleElement()
        .satisfies(agentTool -> assertThat(agentTool.getElementId()).isEqualTo("sandboxElement"));
  }
}
