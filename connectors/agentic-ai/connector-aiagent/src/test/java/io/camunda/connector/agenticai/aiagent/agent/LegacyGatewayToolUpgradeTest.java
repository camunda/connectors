/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.aiagent.agent.AgentInitializationResult.ReadyToConverse;
import io.camunda.connector.agenticai.aiagent.agentinstance.AgentInstanceClient;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolDefinitionUpdates;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolHandler;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.model.AgentMetadata;
import io.camunda.connector.agenticai.aiagent.model.AgentState;
import io.camunda.connector.agenticai.aiagent.model.tool.AdHocToolElement;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolMetadata;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistryImpl;
import io.camunda.connector.agenticai.tools.schema.AdHocToolsSchemaResolver;
import io.camunda.connector.agenticai.tools.schema.model.AdHocToolsSchemaResponse;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.outbound.JobContext;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * An agent that started before the tool definitions carried gateway metadata keeps working: the
 * initializer gives its stored gateway definitions the metadata, with the real registry and the
 * real tool update of a process instance migration.
 */
class LegacyGatewayToolUpgradeTest {

  private static final long ORIGINAL_PROCESS_DEFINITION_KEY = 111L;
  private static final long MIGRATED_PROCESS_DEFINITION_KEY = 222L;
  private static final long PROCESS_INSTANCE_KEY = 333L;

  private static final ToolDefinition PROCESS_TOOL =
      new ToolDefinition("processTool", "A process tool", Map.of("type", "object"));
  private static final ToolDefinition LEGACY_GATEWAY_TOOL =
      new ToolDefinition("GW_gateway1___read", "Reads", Map.of("type", "object"));

  private final GatewayToolHandler handler = mock(GatewayToolHandler.class);
  private final AdHocToolsSchemaResolver toolsSchemaResolver = mock(AdHocToolsSchemaResolver.class);
  private final ToolCallResultCompletedAtResolver completedAtResolver =
      mock(ToolCallResultCompletedAtResolver.class);
  private final AgentExecutionContext executionContext = mock(AgentExecutionContext.class);
  private final JobContext jobContext = mock(JobContext.class);

  private GatewayToolHandlerRegistryImpl registry;
  private AgentInitializerImpl initializer;

  @BeforeEach
  void setUp() {
    when(handler.type()).thenReturn("gateway");
    // the handler named its tools GW_<element id>___<tool name> before 8.11
    lenient()
        .when(handler.elementIdOfLegacyToolName(any()))
        .thenAnswer(i -> {
          final var name = i.getArgument(0, String.class);
          return name.startsWith("GW_")
              ? Optional.of(name.substring("GW_".length(), name.indexOf("___")))
              : Optional.empty();
        });
    lenient()
        .when(handler.resolveUpdatedGatewayToolDefinitions(any(), any()))
        .thenReturn(GatewayToolDefinitionUpdates.empty());
    lenient().when(completedAtResolver.resolve(any())).thenAnswer(i -> i.getArgument(0));
    when(executionContext.jobContext()).thenReturn(jobContext);
    when(jobContext.getProcessDefinitionKey()).thenReturn(ORIGINAL_PROCESS_DEFINITION_KEY);
    when(jobContext.getProcessInstanceKey()).thenReturn(PROCESS_INSTANCE_KEY);
    lenient()
        .when(executionContext.toolElements())
        .thenReturn(List.of(new AdHocToolElement("processTool", null, null, Map.of(), List.of())));

    registry = new GatewayToolHandlerRegistryImpl(List.of(handler));
    initializer =
        new AgentInitializerImpl(
            new AgentToolsResolverImpl(toolsSchemaResolver, registry),
            registry,
            mock(AgentInstanceClient.class),
            completedAtResolver);
  }

  private AgentContext storedContext(ToolDefinition... toolDefinitions) {
    return AgentContext.empty()
        .withState(AgentState.READY)
        .withMetadata(
            new AgentMetadata(ORIGINAL_PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY, null, null))
        .withToolDefinitions(List.of(toolDefinitions));
  }

  @Test
  void writesTheGatewayMetadataOnceAndTheLookupsReadIt() {
    when(executionContext.initialAgentContext())
        .thenReturn(storedContext(PROCESS_TOOL, LEGACY_GATEWAY_TOOL));

    final var upgraded = initialize();

    assertThat(upgraded.toolDefinitions())
        .containsExactly(
            PROCESS_TOOL,
            LEGACY_GATEWAY_TOOL.withMetadata(
                new GatewayToolMetadata("gateway", "gateway1").toToolMetadata()));
    assertThat(registry.elementIdOfTool(upgraded.toolDefinitions(), "GW_gateway1___read"))
        .isEqualTo("gateway1");
    assertThat(registry.elementIdOfTool(upgraded.toolDefinitions(), "processTool"))
        .isEqualTo("processTool");

    // the next job of the agent gets the stored, upgraded context and asks no handler
    clearInvocations(handler);
    when(executionContext.initialAgentContext()).thenReturn(upgraded);

    assertThat(initialize()).isEqualTo(upgraded);
    verify(handler, never()).elementIdOfLegacyToolName(any());
  }

  @Test
  void aProcessInstanceMigrationOfTheUpgradedAgentKeepsItsGatewayTools() {
    when(executionContext.initialAgentContext())
        .thenReturn(storedContext(PROCESS_TOOL, LEGACY_GATEWAY_TOOL));
    when(jobContext.getProcessDefinitionKey()).thenReturn(MIGRATED_PROCESS_DEFINITION_KEY);
    when(toolsSchemaResolver.resolveAdHocToolsSchema(any()))
        .thenReturn(new AdHocToolsSchemaResponse(List.of(PROCESS_TOOL), List.of()));

    final var migrated = initialize();

    assertThat(migrated.toolDefinitions())
        .containsExactly(
            PROCESS_TOOL,
            LEGACY_GATEWAY_TOOL.withMetadata(
                new GatewayToolMetadata("gateway", "gateway1").toToolMetadata()));
    assertThat(migrated.metadata())
        .extracting(AgentMetadata::processDefinitionKey)
        .isEqualTo(MIGRATED_PROCESS_DEFINITION_KEY);
  }

  @Test
  void aProcessInstanceMigrationThatRemovedAProcessToolReportsTheMissingTool() {
    when(executionContext.initialAgentContext())
        .thenReturn(
            storedContext(
                PROCESS_TOOL,
                new ToolDefinition("removedTool", null, Map.of()),
                LEGACY_GATEWAY_TOOL));
    when(jobContext.getProcessDefinitionKey()).thenReturn(MIGRATED_PROCESS_DEFINITION_KEY);
    when(toolsSchemaResolver.resolveAdHocToolsSchema(any()))
        .thenReturn(new AdHocToolsSchemaResponse(List.of(PROCESS_TOOL), List.of()));

    assertThatThrownBy(() -> initializer.initializeAgent(executionContext))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e -> {
              assertThat(e.getErrorCode())
                  .isEqualTo(AgentErrorCodes.ERROR_CODE_MIGRATION_MISSING_TOOLS);
              assertThat(e.getMessage()).contains("removedTool").doesNotContain("GW_gateway1");
            });
  }

  @Test
  void aStoredToolThatNoHandlerClaimsRaisesAnIncidentThatNamesIt() {
    when(executionContext.initialAgentContext())
        .thenReturn(storedContext(PROCESS_TOOL, new ToolDefinition("lostTool", null, Map.of())));

    assertThatThrownBy(() -> initializer.initializeAgent(executionContext))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e -> {
              assertThat(e.getErrorCode())
                  .isEqualTo(AgentErrorCodes.ERROR_CODE_GATEWAY_TOOL_OWNER_NOT_FOUND);
              assertThat(e.getMessage()).contains("'lostTool'");
            });
  }

  private AgentContext initialize() {
    return ((ReadyToConverse) initializer.initializeAgent(executionContext)).agentContext();
  }
}
