/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.bundle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aTextPart;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aMessage;
import io.camunda.connector.agenticai.a2a.integration.A2aGatewayToolHandler;
import io.camunda.connector.agenticai.aiagent.agent.AgentErrorCodes;
import io.camunda.connector.agenticai.aiagent.agent.AgentInitializationResult.DeferConversation;
import io.camunda.connector.agenticai.aiagent.agent.AgentInitializationResult.ReadyToConverse;
import io.camunda.connector.agenticai.aiagent.agent.AgentInitializerImpl;
import io.camunda.connector.agenticai.aiagent.agent.AgentToolsResolverImpl;
import io.camunda.connector.agenticai.aiagent.agent.ToolCallResultCompletedAtResolver;
import io.camunda.connector.agenticai.aiagent.agentinstance.AgentInstanceClient;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.model.AgentMetadata;
import io.camunda.connector.agenticai.aiagent.model.AgentState;
import io.camunda.connector.agenticai.aiagent.model.tool.AdHocToolElement;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolMetadata;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistryImpl;
import io.camunda.connector.agenticai.mcp.client.model.McpToolDefinitionBuilder;
import io.camunda.connector.agenticai.mcp.client.model.content.McpTextContent;
import io.camunda.connector.agenticai.mcp.client.model.result.McpClientCallToolResult;
import io.camunda.connector.agenticai.mcp.client.model.result.McpClientListToolsResult;
import io.camunda.connector.agenticai.mcp.integration.McpClientGatewayToolHandler;
import io.camunda.connector.agenticai.tools.schema.AdHocToolsSchemaResolver;
import io.camunda.connector.agenticai.tools.schema.model.AdHocToolsSchemaResponse;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.outbound.JobContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * An agent that started before the tool definitions carried gateway metadata and before the gateway
 * handlers kept their state under their type keeps working with the MCP and A2A gateways: the AI
 * Agent finds the owner of the stored tools and the state of the handlers, and the process instance
 * migration still works. The test wires the real initializer, tool resolver, registry and handlers.
 */
class StoredGatewayToolsUpgradeTest {

  private static final long STORED_PROCESS_DEFINITION_KEY = 111L;
  private static final long MIGRATED_PROCESS_DEFINITION_KEY = 222L;
  private static final long PROCESS_INSTANCE_KEY = 333L;

  private static final ToolDefinition PROCESS_TOOL =
      new ToolDefinition("lookupCustomer", "A tool of the process", Map.of("type", "object"));
  private static final ToolDefinition STORED_MCP_TOOL =
      new ToolDefinition("MCP_files___readFile", "Reads a file", Map.of("type", "object"));
  private static final ToolDefinition STORED_A2A_TOOL =
      new ToolDefinition("A2A_weather", "Asks the weather agent", Map.of("type", "object"));

  private static final List<GatewayToolDefinition> GATEWAY_ELEMENTS =
      List.of(
          GatewayToolDefinition.builder()
              .type("mcpClient")
              .name("files")
              .description("Files")
              .properties(Map.of())
              .build(),
          GatewayToolDefinition.builder()
              .type("a2aClient")
              .name("weather")
              .description("Weather")
              .properties(Map.of())
              .build());

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final McpClientGatewayToolHandler mcpHandler =
      new McpClientGatewayToolHandler(objectMapper);
  private final A2aGatewayToolHandler a2aHandler = new A2aGatewayToolHandler(objectMapper);
  private final AdHocToolsSchemaResolver toolsSchemaResolver = mock(AdHocToolsSchemaResolver.class);
  private final AgentExecutionContext executionContext = mock(AgentExecutionContext.class);
  private final JobContext jobContext = mock(JobContext.class);

  private GatewayToolHandlerRegistryImpl registry;
  private AgentInitializerImpl initializer;

  @BeforeEach
  void setUp() {
    registry = new GatewayToolHandlerRegistryImpl(List.of(mcpHandler, a2aHandler));
    initializer =
        new AgentInitializerImpl(
            new AgentToolsResolverImpl(toolsSchemaResolver, registry),
            registry,
            mock(AgentInstanceClient.class),
            new ToolCallResultCompletedAtResolver());

    when(executionContext.jobContext()).thenReturn(jobContext);
    when(jobContext.getProcessDefinitionKey()).thenReturn(STORED_PROCESS_DEFINITION_KEY);
    when(jobContext.getProcessInstanceKey()).thenReturn(PROCESS_INSTANCE_KEY);
    when(executionContext.initialAgentContext()).thenReturn(storedContext());
    when(executionContext.toolElements()).thenReturn(List.of(processToolElement()));
    when(toolsSchemaResolver.resolveAdHocToolsSchema(any()))
        .thenReturn(new AdHocToolsSchemaResponse(List.of(PROCESS_TOOL), GATEWAY_ELEMENTS));
  }

  @Test
  void theStoredGatewayToolsOfBothGatewaysGetTheirOwnerAndTheirCallsAreRouted() {
    final var upgraded = initialize();

    assertThat(upgraded.toolDefinitions())
        .containsExactly(
            PROCESS_TOOL,
            STORED_MCP_TOOL.withMetadata(
                new GatewayToolMetadata("mcpClient", "files").toToolMetadata()),
            STORED_A2A_TOOL.withMetadata(
                new GatewayToolMetadata("a2aClient", "weather").toToolMetadata()));
    assertThat(upgraded.toolDefinitions().getFirst().gateway()).isEmpty();

    final var mcpCall =
        new ToolCall("call-1", "MCP_files___readFile", Map.of("path", "/notes.txt"));
    final var a2aCall = new ToolCall("call-2", "A2A_weather", Map.of("text", "Rain tomorrow?"));
    final var processCall = new ToolCall("call-3", "lookupCustomer", Map.of("id", "42"));
    final var calls = List.of(mcpCall, a2aCall, processCall);

    final var routedByBoth = registry.transformToolCalls(upgraded, calls);

    assertThat(routedByBoth)
        .extracting(ToolCall::id, ToolCall::name)
        .containsExactly(
            tuple("call-1", "files"),
            tuple("call-2", "weather"),
            tuple("call-3", "lookupCustomer"));
    assertThat(routedByBoth.get(0).arguments())
        .containsEntry("method", "tools/call")
        .extractingByKey("params")
        .isEqualTo(Map.of("name", "readFile", "arguments", Map.of("path", "/notes.txt")));
    assertThat(routedByBoth.get(1).arguments())
        .containsEntry("operation", "sendMessage")
        .containsEntry("params", Map.of("text", "Rain tomorrow?"));
    assertThat(routedByBoth.get(2)).isEqualTo(processCall);
  }

  @Test
  void theStateOfBothHandlersMovesToTheEntryOfTheirTypeAndTheFormerKeysAreRemoved() {
    final var upgraded = initialize();

    assertThat(upgraded.properties())
        .containsOnly(
            Map.entry("mcpClient", Map.of("elementIds", List.of("files"))),
            Map.entry("a2aClient", Map.of("elementIds", List.of("weather"))));
  }

  @Test
  void theResultsOfTheStoredGatewayToolsAreMappedBackToTheirToolNames() {
    final var upgraded = initialize();
    final var mcpResult =
        ToolCallResult.builder()
            .id("call-1")
            .name("files")
            .content(
                new McpClientCallToolResult(
                    "readFile", List.of(McpTextContent.textContent("Some notes")), false))
            .build();
    final var a2aMessage =
        A2aMessage.builder()
            .role(A2aMessage.Role.AGENT)
            .messageId("message-1")
            .contextId("context-1")
            .contents(List.of(A2aTextPart.textPart("Rain tomorrow")))
            .build();
    final var a2aResult =
        ToolCallResult.builder().id("call-2").name("weather").content(a2aMessage).build();

    final var results = registry.transformToolCallResults(upgraded, List.of(mcpResult, a2aResult));

    assertThat(results)
        .extracting(ToolCallResult::id, ToolCallResult::name, ToolCallResult::content)
        .containsExactly(
            tuple("call-1", "MCP_files___readFile", "Some notes"),
            tuple("call-2", "A2A_weather", a2aMessage));
  }

  @Test
  void anAgentStoredWhileTheToolDiscoveryWasRunningCompletesItWithAllResults() {
    when(executionContext.initialAgentContext()).thenReturn(storedDuringToolDiscovery());
    when(executionContext.initialToolCallResults())
        .thenReturn(List.of(mcpDiscoveryResult(), a2aDiscoveryResult()));

    final var ready = initialize();

    assertThat(ready.state()).isEqualTo(AgentState.READY);
    assertThat(ready.toolDefinitions())
        .extracting(ToolDefinition::name)
        .containsExactlyInAnyOrder("lookupCustomer", "MCP_files___readFile", "A2A_weather");
    assertThat(ready.properties())
        .containsOnly(
            Map.entry("mcpClient", Map.of("elementIds", List.of("files"))),
            Map.entry("a2aClient", Map.of("elementIds", List.of("weather"))));
  }

  @Test
  void anAgentStoredWhileTheToolDiscoveryWasRunningKeepsWaitingForTheMissingResult() {
    when(executionContext.initialAgentContext()).thenReturn(storedDuringToolDiscovery());
    when(executionContext.initialToolCallResults()).thenReturn(List.of(mcpDiscoveryResult()));

    assertThat(initializer.initializeAgent(executionContext)).isInstanceOf(DeferConversation.class);
  }

  @Test
  void aProcessInstanceMigrationThatKeepsTheToolsKeepsTheStoredGatewayTools() {
    when(jobContext.getProcessDefinitionKey()).thenReturn(MIGRATED_PROCESS_DEFINITION_KEY);

    final var migrated = initialize();

    assertThat(migrated.toolDefinitions())
        .containsExactly(
            PROCESS_TOOL,
            STORED_MCP_TOOL.withMetadata(
                new GatewayToolMetadata("mcpClient", "files").toToolMetadata()),
            STORED_A2A_TOOL.withMetadata(
                new GatewayToolMetadata("a2aClient", "weather").toToolMetadata()));
    assertThat(migrated.metadata())
        .extracting(AgentMetadata::processDefinitionKey)
        .isEqualTo(MIGRATED_PROCESS_DEFINITION_KEY);
  }

  @Test
  void aProcessInstanceMigrationThatRemovedTheProcessToolReportsOnlyThatTool() {
    when(jobContext.getProcessDefinitionKey()).thenReturn(MIGRATED_PROCESS_DEFINITION_KEY);
    when(executionContext.toolElements()).thenReturn(List.of());
    when(toolsSchemaResolver.resolveAdHocToolsSchema(any()))
        .thenReturn(new AdHocToolsSchemaResponse(List.of(), GATEWAY_ELEMENTS));

    assertThatThrownBy(() -> initializer.initializeAgent(executionContext))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e -> {
              assertThat(e.getErrorCode())
                  .isEqualTo(AgentErrorCodes.ERROR_CODE_MIGRATION_MISSING_TOOLS);
              assertThat(e.getMessage())
                  .contains("lookupCustomer")
                  .doesNotContain("MCP_files___readFile")
                  .doesNotContain("A2A_weather");
            });
  }

  private AgentContext storedContext() {
    return storedDuringToolDiscovery()
        .withState(AgentState.READY)
        .withToolDefinitions(List.of(PROCESS_TOOL, STORED_MCP_TOOL, STORED_A2A_TOOL));
  }

  private AgentContext storedDuringToolDiscovery() {
    return AgentContext.empty()
        .withState(AgentState.TOOL_DISCOVERY)
        .withMetadata(
            new AgentMetadata(STORED_PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY, null, null))
        .withProperty("mcpClients", List.of("files"))
        .withProperty("a2aClients", List.of("weather"))
        .withToolDefinitions(List.of(PROCESS_TOOL));
  }

  private static ToolCallResult mcpDiscoveryResult() {
    return ToolCallResult.builder()
        .id("MCP_toolsList_files")
        .name("files")
        .content(
            new McpClientListToolsResult(
                List.of(
                    McpToolDefinitionBuilder.builder()
                        .name("readFile")
                        .description("Reads a file")
                        .inputSchema(Map.of("type", "object"))
                        .build())))
        .build();
  }

  private static ToolCallResult a2aDiscoveryResult() {
    return ToolCallResult.builder()
        .id("A2A_fetchAgentCard_weather")
        .name("weather")
        .content(Map.of("name", "Weather agent"))
        .build();
  }

  private static AdHocToolElement processToolElement() {
    return new AdHocToolElement("lookupCustomer", null, null, Map.of(), List.of());
  }

  private AgentContext initialize() {
    return ((ReadyToConverse) initializer.initializeAgent(executionContext)).agentContext();
  }
}
