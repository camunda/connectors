/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TOOL_CALL_RESULTS;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TOOL_DEFINITIONS;
import static io.camunda.connector.agenticai.aiagent.agent.AgentErrorCodes.ERROR_CODE_AGENT_INSTANCE_CREATION_FAILED;
import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.aiagent.agent.AgentInitializationResult.DeferConversation;
import io.camunda.connector.agenticai.aiagent.agent.AgentInitializationResult.DiscoverTools;
import io.camunda.connector.agenticai.aiagent.agent.AgentInitializationResult.ReadyToConverse;
import io.camunda.connector.agenticai.aiagent.agentinstance.AgentInstanceClient;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolDiscoveryResult;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.model.AgentFeatures;
import io.camunda.connector.agenticai.aiagent.model.AgentInstanceKey;
import io.camunda.connector.agenticai.aiagent.model.AgentMetadata;
import io.camunda.connector.agenticai.aiagent.model.AgentState;
import io.camunda.connector.agenticai.aiagent.model.tool.AdHocToolElement;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolMetadata;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolDiscovery;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistry;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolOwnerNotFoundException;
import io.camunda.connector.agenticai.testutil.TestAgentFeatures;
import io.camunda.connector.agenticai.tools.schema.model.AdHocToolsSchemaResponse;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.outbound.JobContext;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AgentInitializerTest {

  private static final List<GatewayToolDefinition> GATEWAY_TOOL_DEFINITIONS =
      List.of(
          GatewayToolDefinition.builder()
              .type("mcpClient")
              .name("AnMcpClient")
              .description("An MCP client for this cool service.")
              .properties(Map.of("dummy", 42))
              .build(),
          GatewayToolDefinition.builder()
              .type("dummyType")
              .name("SomeOtherGateway")
              .description("Some other gateway type.")
              .build());

  @Mock private AgentToolsResolver toolsResolver;
  @Mock private GatewayToolHandlerRegistry gatewayToolHandlers;
  @Mock private AgentInstanceClient agentInstanceClient;
  @Mock private JobContext jobContext;
  @Mock private ToolCallResultCompletedAtResolver completedAtResolver;
  @InjectMocks private AgentInitializerImpl agentInitializer;

  @Mock private AgentExecutionContext executionContext;

  /**
   * Ingestion-normalization ({@code completedAt} resolution) is covered in its own dedicated unit
   * test ({@link ToolCallResultCompletedAtResolverTest}); here the resolver is stubbed as an
   * identity pass-through so existing assertions on the raw fixtures keep working, except in {@link
   * WithCompletedAtResolution}, which verifies the wiring itself.
   */
  @BeforeEach
  void stubCompletedAtResolverAsIdentity() {
    lenient()
        .when(completedAtResolver.resolve(any()))
        .thenAnswer(invocation -> invocation.getArgument(0));
  }

  /**
   * The tests of the upgrades themselves are in {@link StoredToolDefinitionsUpgrade} and {@link
   * StoredHandlerStatesUpgrade}.
   */
  @BeforeEach
  void stubTheUpgradesOfTheStoredStateAsIdentity() {
    lenient()
        .when(gatewayToolHandlers.withUpgradedHandlerStates(any()))
        .thenAnswer(invocation -> invocation.getArgument(0));
    lenient()
        .when(gatewayToolHandlers.withMissingGatewayMetadata(any(), any(), anyBoolean()))
        .thenAnswer(invocation -> invocation.getArgument(0));
    lenient().when(executionContext.jobContext()).thenReturn(jobContext);
    lenient().when(jobContext.getProcessDefinitionKey()).thenReturn(1L);
    lenient().when(jobContext.getProcessInstanceKey()).thenReturn(2L);
  }

  @Nested
  class WithAlreadyInitializedState {

    private static final Long PROCESS_DEFINITION_KEY = 123456789L;
    private static final Long PROCESS_INSTANCE_KEY = 987654321L;
    private static final AgentMetadata EXECUTION_METADATA =
        new AgentMetadata(PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY, null, null);

    @BeforeEach
    void setUp() {
      mockJobContextMetadata(PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY);
    }

    @ParameterizedTest
    @EnumSource(
        value = AgentState.class,
        names = {"INITIALIZING", "TOOL_DISCOVERY"},
        mode = EnumSource.Mode.EXCLUDE)
    void shouldReturnAgentContextAndToolCallResultsFromRequest(AgentState agentState) {
      final var agentContext =
          AgentContext.empty()
              .withState(agentState)
              .withProperty("hello", "world")
              .withMetadata(EXECUTION_METADATA);
      when(executionContext.initialAgentContext()).thenReturn(agentContext);
      when(executionContext.initialToolCallResults()).thenReturn(TOOL_CALL_RESULTS);

      final var result = agentInitializer.initializeAgent(executionContext);

      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class,
              res -> {
                assertThat(res.agentContext()).usingRecursiveComparison().isEqualTo(agentContext);
                assertThat(res.toolCallResults()).isEqualTo(TOOL_CALL_RESULTS);
              });

      verifyNoInteractions(toolsResolver);
      verifyOnlyTheUpgradesOfTheStoredStateReachedTheRegistry();
    }

    @Test
    void shouldHandleNullInitialAgentContext() {
      // When initialAgentContext is null, creates new context with INITIALIZING state
      // which triggers agent instance creation then initiateToolDiscovery flow
      when(jobContext.getCustomHeaders())
          .thenReturn(Map.of("io.camunda.zeebe:agentDefinitionKey", "6755399441055744"));
      when(agentInstanceClient.create(any())).thenReturn(AgentInstanceKey.of(12345L));
      when(executionContext.newInstanceFeatures())
          .thenReturn(TestAgentFeatures.DOCUMENT_REFERENCES_ON);

      when(toolsResolver.loadAdHocToolsSchema(any(AgentExecutionContext.class)))
          .thenReturn(new AdHocToolsSchemaResponse(List.of(), castToNonNull(null)));

      final var result = agentInitializer.initializeAgent(executionContext);

      final var expectedMetadata =
          new AgentMetadata(
              PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY, AgentInstanceKey.of(12345L), null);
      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class,
              res -> {
                assertThat(res.agentContext())
                    .usingRecursiveComparison()
                    .isEqualTo(
                        AgentContext.empty()
                            .withState(AgentState.READY)
                            .withMetadata(expectedMetadata)
                            .withFeatures(TestAgentFeatures.DOCUMENT_REFERENCES_ON));
                assertThat(res.toolCallResults()).isEmpty();
              });

      verifyNoInteractions(gatewayToolHandlers);
    }

    @Test
    void shouldCreateNewAgentInstanceWithTheNewInstanceFeaturesOfTheExecution() {
      when(executionContext.newInstanceFeatures())
          .thenReturn(TestAgentFeatures.DOCUMENT_REFERENCES_ON);
      when(toolsResolver.loadAdHocToolsSchema(any(AgentExecutionContext.class)))
          .thenReturn(new AdHocToolsSchemaResponse(List.of(), castToNonNull(null)));

      final var result = agentInitializer.initializeAgent(executionContext);

      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class,
              res -> {
                assertThat(res.agentContext().features())
                    .containsExactly(AgentFeatures.RUNTIME_TOOLS, AgentFeatures.DOCUMENTS);
                assertThat(res.agentContext().supports(AgentFeatures.RUNTIME_TOOLS)).isTrue();
                assertThat(res.agentContext().supports(AgentFeatures.DOCUMENTS)).isTrue();
              });
    }

    @Test
    void shouldCreateNewAgentInstanceWithoutFeaturesWhenTheExecutionGivesNone() {
      when(executionContext.newInstanceFeatures()).thenReturn(List.of());
      when(toolsResolver.loadAdHocToolsSchema(any(AgentExecutionContext.class)))
          .thenReturn(new AdHocToolsSchemaResponse(List.of(), castToNonNull(null)));

      final var result = agentInitializer.initializeAgent(executionContext);

      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class,
              res -> {
                assertThat(res.agentContext().features()).isEmpty();
                assertThat(res.agentContext().supports(AgentFeatures.RUNTIME_TOOLS)).isFalse();
                assertThat(res.agentContext().supports(AgentFeatures.DOCUMENTS)).isFalse();
              });
    }

    @Test
    void shouldNeverAddFeaturesToExistingAgentContext() {
      final var legacyContext =
          AgentContext.empty().withState(AgentState.READY).withMetadata(EXECUTION_METADATA);
      when(executionContext.initialAgentContext()).thenReturn(legacyContext);

      final var result = agentInitializer.initializeAgent(executionContext);

      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class,
              res -> {
                assertThat(res.agentContext().features()).isEmpty();
                assertThat(res.agentContext().supports(AgentFeatures.RUNTIME_TOOLS)).isFalse();
              });
    }

    @Test
    void shouldHandleNullInitialToolCallResults() {
      final var agentContext =
          AgentContext.empty().withState(AgentState.READY).withMetadata(EXECUTION_METADATA);
      when(executionContext.initialAgentContext()).thenReturn(agentContext);

      final var result = agentInitializer.initializeAgent(executionContext);

      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class,
              res -> {
                assertThat(res.agentContext()).isEqualTo(agentContext);
                assertThat(res.toolCallResults()).isEmpty();
              });

      verifyNoInteractions(toolsResolver);
      verifyOnlyTheUpgradesOfTheStoredStateReachedTheRegistry();
    }
  }

  @Nested
  class ToolDiscoveryInitiation {

    private static final AgentContext AGENT_CONTEXT =
        AgentContext.empty()
            .withProperty("hello", "world")
            .withMetadata(
                new AgentMetadata(123456789L, 987654321L, AgentInstanceKey.of(99999L), null));

    @BeforeEach
    void setUp() {
      when(executionContext.initialAgentContext()).thenReturn(AGENT_CONTEXT);
    }

    @Test
    void shouldNotInitiateToolDiscoveryWhenNoToolElementsExist() {
      when(toolsResolver.loadAdHocToolsSchema(any(AgentExecutionContext.class)))
          .thenReturn(new AdHocToolsSchemaResponse(List.of(), castToNonNull(null)));

      final var result = agentInitializer.initializeAgent(executionContext);

      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class,
              res -> {
                assertThat(res.agentContext())
                    .usingRecursiveComparison()
                    .isEqualTo(AGENT_CONTEXT.withState(AgentState.READY));
                assertThat(res.toolCallResults()).isEmpty();
              });

      verifyOnlyTheUpgradesOfTheStoredStateReachedTheRegistry();
    }

    @ParameterizedTest
    @NullAndEmptySource
    void shouldReturnUpdatedAgentContextWithToolDefinitionsWhenNoGatewayToolsResolved(
        List<GatewayToolDefinition> gatewayToolDefinitions) {
      when(toolsResolver.loadAdHocToolsSchema(any(AgentExecutionContext.class)))
          .thenReturn(new AdHocToolsSchemaResponse(TOOL_DEFINITIONS, gatewayToolDefinitions));

      final var result = agentInitializer.initializeAgent(executionContext);

      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class,
              res -> {
                assertThat(res.agentContext())
                    .usingRecursiveComparison()
                    .isEqualTo(
                        AGENT_CONTEXT
                            .withState(AgentState.READY)
                            .withToolDefinitions(TOOL_DEFINITIONS));
                assertThat(res.toolCallResults()).isEmpty();
              });

      verifyOnlyTheUpgradesOfTheStoredStateReachedTheRegistry();
    }

    @ParameterizedTest
    @NullAndEmptySource
    void shouldReturnUpdatedAgentContextWithToolDefinitionsWhenNoToolDiscoveryCallsReturned(
        List<ToolCall> toolDiscoveryToolCalls) {
      when(toolsResolver.loadAdHocToolsSchema(any(AgentExecutionContext.class)))
          .thenReturn(new AdHocToolsSchemaResponse(TOOL_DEFINITIONS, GATEWAY_TOOL_DEFINITIONS));

      when(gatewayToolHandlers.initiateToolDiscovery(
              any(AgentContext.class), eq(GATEWAY_TOOL_DEFINITIONS)))
          .thenAnswer(args ->
              new GatewayToolDiscovery(
                  args.getArgument(0, AgentContext.class)
                      .withProperty("mcpClient", Map.of("elementIds", List.of("AnMcpClient"))),
                  toolDiscoveryToolCalls));

      final var result = agentInitializer.initializeAgent(executionContext);

      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class,
              res -> {
                assertThat(res.agentContext())
                    .usingRecursiveComparison()
                    .isEqualTo(
                        AGENT_CONTEXT
                            .withState(AgentState.READY)
                            .withToolDefinitions(TOOL_DEFINITIONS)
                            .withProperty(
                                "mcpClient", Map.of("elementIds", List.of("AnMcpClient"))));
                assertThat(res.toolCallResults()).isEmpty();
              });
    }

    @Test
    void shouldReturnDiscoverToolsWithDiscoveryToolCallsWhenToolDiscoveryCallsAreReturned() {
      final var toolDiscoveryToolCalls =
          List.of(
              ToolCall.builder()
                  .id("MCP_toolsList__AnMcpClient")
                  .name("AnMcpClient")
                  .arguments(Map.of("method", "tools/list"))
                  .build());

      when(toolsResolver.loadAdHocToolsSchema(any(AgentExecutionContext.class)))
          .thenReturn(new AdHocToolsSchemaResponse(TOOL_DEFINITIONS, GATEWAY_TOOL_DEFINITIONS));

      when(gatewayToolHandlers.initiateToolDiscovery(
              any(AgentContext.class), eq(GATEWAY_TOOL_DEFINITIONS)))
          .thenAnswer(args ->
              new GatewayToolDiscovery(
                  args.getArgument(0, AgentContext.class)
                      .withProperty("mcpClient", Map.of("elementIds", List.of("AnMcpClient"))),
                  toolDiscoveryToolCalls));

      final var result = agentInitializer.initializeAgent(executionContext);

      assertThat(result)
          .isInstanceOfSatisfying(
              DiscoverTools.class,
              res -> {
                assertThat(res.agentContext())
                    .usingRecursiveComparison()
                    .isEqualTo(
                        AGENT_CONTEXT
                            .withState(AgentState.TOOL_DISCOVERY)
                            .withToolDefinitions(TOOL_DEFINITIONS)
                            .withProperty(
                                "mcpClient", Map.of("elementIds", List.of("AnMcpClient"))));
                assertThat(res.toolDiscoveryToolCalls())
                    .containsExactlyElementsOf(toolDiscoveryToolCalls);
              });
    }
  }

  @Nested
  class ToolDiscoveryResults {

    private static final AgentContext AGENT_CONTEXT =
        AgentContext.empty()
            .withState(AgentState.TOOL_DISCOVERY)
            .withToolDefinitions(TOOL_DEFINITIONS)
            .withProperty("mcpClient", Map.of("elementIds", List.of("AnMcpClient")));

    private static final List<ToolDefinition> RESOLVED_GATEWAY_TOOL_DEFINITIONS =
        List.of(
            ToolDefinition.builder().name("FirstTool").description("First tool").build(),
            ToolDefinition.builder()
                .name("SecondTool")
                .description("Second tool")
                .inputSchema(Map.of("type", "object"))
                .build());

    private static final List<ToolCallResult> GATEWAY_TOOL_DISCOVERY_TOOL_CALL_RESULTS =
        List.of(
            ToolCallResult.builder()
                .id("MCP_toolsList__AnMcpClient")
                .name("AnMcpClient")
                .content(Map.of("toolDefinitions", RESOLVED_GATEWAY_TOOL_DEFINITIONS))
                .build());

    @BeforeEach
    void setUp() {
      when(executionContext.initialAgentContext()).thenReturn(AGENT_CONTEXT);
    }

    @Test
    void shouldHandleToolDiscoveryResults() {
      when(executionContext.initialToolCallResults())
          .thenReturn(GATEWAY_TOOL_DISCOVERY_TOOL_CALL_RESULTS);

      final var expectedToolDefinitions = new ArrayList<>(TOOL_DEFINITIONS);
      expectedToolDefinitions.addAll(RESOLVED_GATEWAY_TOOL_DEFINITIONS);

      when(gatewayToolHandlers.allToolDiscoveryResultsPresent(
              any(AgentContext.class), eq(GATEWAY_TOOL_DISCOVERY_TOOL_CALL_RESULTS)))
          .thenReturn(true);

      when(gatewayToolHandlers.handleToolDiscoveryResults(
              any(AgentContext.class), eq(GATEWAY_TOOL_DISCOVERY_TOOL_CALL_RESULTS)))
          .thenAnswer(args ->
              new GatewayToolDiscoveryResult(
                  args.getArgument(0, AgentContext.class)
                      .withToolDefinitions(expectedToolDefinitions)
                      .withProperty("discovered", true),
                  List.of()));

      final var result = agentInitializer.initializeAgent(executionContext);

      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class,
              res -> {
                assertThat(res.agentContext())
                    .usingRecursiveComparison()
                    .isEqualTo(
                        AGENT_CONTEXT
                            .withState(AgentState.READY)
                            .withToolDefinitions(expectedToolDefinitions)
                            .withProperty("mcpClient", Map.of("elementIds", List.of("AnMcpClient")))
                            .withProperty("discovered", true));

                // filtered out by the gateway tool handler
                assertThat(res.toolCallResults()).isEmpty();
              });
    }

    @Test
    void shouldReturnPotentialRemainingNonDiscoveryToolCallResults() {
      final var expectedToolDefinitions = new ArrayList<>(TOOL_DEFINITIONS);
      expectedToolDefinitions.addAll(RESOLVED_GATEWAY_TOOL_DEFINITIONS);

      final var mergedToolCallResults = new ArrayList<>(TOOL_CALL_RESULTS);
      mergedToolCallResults.addAll(GATEWAY_TOOL_DISCOVERY_TOOL_CALL_RESULTS);

      when(executionContext.initialToolCallResults()).thenReturn(mergedToolCallResults);

      when(gatewayToolHandlers.allToolDiscoveryResultsPresent(
              any(AgentContext.class), eq(mergedToolCallResults)))
          .thenReturn(true);

      when(gatewayToolHandlers.handleToolDiscoveryResults(
              any(AgentContext.class), eq(mergedToolCallResults)))
          .thenAnswer(args ->
              new GatewayToolDiscoveryResult(
                  args.getArgument(0, AgentContext.class)
                      .withToolDefinitions(expectedToolDefinitions)
                      .withProperty("discovered", true),
                  TOOL_CALL_RESULTS));

      final var result = agentInitializer.initializeAgent(executionContext);

      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class,
              res -> {
                assertThat(res.agentContext())
                    .usingRecursiveComparison()
                    .isEqualTo(
                        AGENT_CONTEXT
                            .withState(AgentState.READY)
                            .withToolDefinitions(expectedToolDefinitions)
                            .withProperty("mcpClient", Map.of("elementIds", List.of("AnMcpClient")))
                            .withProperty("discovered", true));

                assertThat(res.toolCallResults()).containsExactlyElementsOf(TOOL_CALL_RESULTS);
              });
    }

    @Test
    void shouldReturnDiscoveryInProgressWhenNotAllToolDiscoveryResultsPresent() {
      when(executionContext.initialToolCallResults())
          .thenReturn(GATEWAY_TOOL_DISCOVERY_TOOL_CALL_RESULTS);

      when(gatewayToolHandlers.allToolDiscoveryResultsPresent(
              any(AgentContext.class), eq(GATEWAY_TOOL_DISCOVERY_TOOL_CALL_RESULTS)))
          .thenReturn(false);

      final var result = agentInitializer.initializeAgent(executionContext);

      assertThat(result).isInstanceOf(DeferConversation.class);
    }

    @Test
    void shouldReturnDiscoveryInProgressWithPartialResults() {
      final var partialToolCallResults =
          List.of(
              ToolCallResult.builder()
                  .id("MCP_toolsList__AnMcpClient")
                  .name("AnMcpClient")
                  .content(Map.of("toolDefinitions", RESOLVED_GATEWAY_TOOL_DEFINITIONS))
                  .build());

      when(executionContext.initialToolCallResults()).thenReturn(partialToolCallResults);

      when(gatewayToolHandlers.allToolDiscoveryResultsPresent(
              any(AgentContext.class), eq(partialToolCallResults)))
          .thenReturn(false);

      final var result = agentInitializer.initializeAgent(executionContext);

      assertThat(result).isInstanceOf(DeferConversation.class);
    }
  }

  @Nested
  class ProcessMigration {

    private static final long ORIGINAL_PROCESS_DEFINITION_KEY = 111111111L;
    private static final long MIGRATED_PROCESS_DEFINITION_KEY = 222222222L;
    private static final long PROCESS_INSTANCE_KEY = 987654321L;
    private static final AgentInstanceKey AGENT_INSTANCE_KEY = AgentInstanceKey.of(99999L);
    private static final int LAST_ITERATION_KEY = 7;

    @Test
    void shouldTriggerToolUpdateWhenMetadataIsNull() {
      final var agentContext =
          AgentContext.empty().withState(AgentState.READY).withToolDefinitions(TOOL_DEFINITIONS);
      when(executionContext.initialAgentContext()).thenReturn(agentContext);

      mockJobContextMetadata(MIGRATED_PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY);

      final var updatedAgentContext =
          agentContext.withToolDefinitions(TOOL_DEFINITIONS).withProperty("updated", true);
      when(toolsResolver.updateToolDefinitions(executionContext, agentContext))
          .thenReturn(updatedAgentContext);

      final var result = agentInitializer.initializeAgent(executionContext);

      final var expectedMetadata =
          new AgentMetadata(MIGRATED_PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY, null, null);
      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class,
              res -> {
                assertThat(res.agentContext().metadata()).isEqualTo(expectedMetadata);
                assertThat(res.agentContext().properties()).containsEntry("updated", true);
              });
    }

    @Test
    void shouldTriggerToolUpdateWhenProcessDefinitionKeyChanged() {
      final var originalMetadata =
          new AgentMetadata(ORIGINAL_PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY, null, null);
      final var agentContext =
          AgentContext.empty()
              .withState(AgentState.READY)
              .withMetadata(originalMetadata)
              .withToolDefinitions(TOOL_DEFINITIONS);
      when(executionContext.initialAgentContext()).thenReturn(agentContext);

      mockJobContextMetadata(MIGRATED_PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY);

      final var updatedAgentContext =
          agentContext.withToolDefinitions(TOOL_DEFINITIONS).withProperty("migrated", true);
      when(toolsResolver.updateToolDefinitions(executionContext, agentContext))
          .thenReturn(updatedAgentContext);

      final var result = agentInitializer.initializeAgent(executionContext);

      final var expectedMetadata =
          new AgentMetadata(MIGRATED_PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY, null, null);
      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class,
              res -> {
                assertThat(res.agentContext().metadata()).isEqualTo(expectedMetadata);
                assertThat(res.agentContext().properties()).containsEntry("migrated", true);
              });
    }

    @Test
    void shouldPreserveAgentInstanceKeyAndFingerprintHistoryWhenProcessDefinitionKeyChanged() {
      final var originalMetadata =
          new AgentMetadata(
              ORIGINAL_PROCESS_DEFINITION_KEY,
              PROCESS_INSTANCE_KEY,
              AGENT_INSTANCE_KEY,
              LAST_ITERATION_KEY,
              Map.of(1, "fingerprint-a", 5, "fingerprint-b"));
      final var agentContext =
          AgentContext.empty()
              .withState(AgentState.READY)
              .withMetadata(originalMetadata)
              .withToolDefinitions(TOOL_DEFINITIONS);
      when(executionContext.initialAgentContext()).thenReturn(agentContext);
      when(executionContext.initialToolCallResults()).thenReturn(TOOL_CALL_RESULTS);

      mockJobContextMetadata(MIGRATED_PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY);

      final var updatedAgentContext =
          agentContext.withToolDefinitions(TOOL_DEFINITIONS).withProperty("migrated", true);
      when(toolsResolver.updateToolDefinitions(executionContext, agentContext))
          .thenReturn(updatedAgentContext);

      final var result = agentInitializer.initializeAgent(executionContext);

      // agentInstanceKey, lastIterationKey and configurationFingerprintHistory survive the
      // migration; only processDefinitionKey is updated (processInstanceKey is invariant across a
      // migration of the same running instance)
      final var expectedMetadata =
          new AgentMetadata(
              MIGRATED_PROCESS_DEFINITION_KEY,
              PROCESS_INSTANCE_KEY,
              AGENT_INSTANCE_KEY,
              LAST_ITERATION_KEY,
              Map.of(1, "fingerprint-a", 5, "fingerprint-b"));
      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class,
              res -> {
                assertThat(res.agentContext().metadata()).isEqualTo(expectedMetadata);
                assertThat(res.agentContext().properties()).containsEntry("migrated", true);
                assertThat(res.toolCallResults()).isEqualTo(TOOL_CALL_RESULTS);
              });
      verify(toolsResolver).updateToolDefinitions(executionContext, agentContext);
    }

    @Test
    void shouldSkipToolUpdateWhenProcessDefinitionKeyMatches() {
      final var metadata =
          new AgentMetadata(ORIGINAL_PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY, null, null);
      final var agentContext =
          AgentContext.empty()
              .withState(AgentState.READY)
              .withMetadata(metadata)
              .withToolDefinitions(TOOL_DEFINITIONS);
      when(executionContext.initialAgentContext()).thenReturn(agentContext);
      when(executionContext.initialToolCallResults()).thenReturn(TOOL_CALL_RESULTS);

      mockJobContextMetadata(ORIGINAL_PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY);

      final var result = agentInitializer.initializeAgent(executionContext);

      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class,
              res -> {
                assertThat(res.agentContext()).isEqualTo(agentContext);
                assertThat(res.toolCallResults()).isEqualTo(TOOL_CALL_RESULTS);
              });

      verifyNoInteractions(toolsResolver);
      verifyOnlyTheUpgradesOfTheStoredStateReachedTheRegistry();
    }
  }

  @Nested
  class StoredToolDefinitionsUpgrade {

    private static final long ORIGINAL_PROCESS_DEFINITION_KEY = 111111111L;
    private static final long MIGRATED_PROCESS_DEFINITION_KEY = 222222222L;
    private static final long PROCESS_INSTANCE_KEY = 987654321L;

    private final ToolDefinition storedTool =
        new ToolDefinition("MCP_files___read", "Reads a file", Map.of("type", "object"));
    private final ToolDefinition upgradedTool =
        storedTool.withMetadata(new GatewayToolMetadata("mcpClient", "files").toToolMetadata());

    @Test
    void usesTheUpgradedAgentContextForTheToolUpdateOfAMigration() {
      final var storedContext =
          AgentContext.empty()
              .withState(AgentState.READY)
              .withMetadata(
                  new AgentMetadata(
                      ORIGINAL_PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY, null, null))
              .withToolDefinitions(List.of(storedTool));
      final var upgradedContext = storedContext.withToolDefinitions(List.of(upgradedTool));
      final var migratedContext = upgradedContext.withProperty("migrated", true);
      when(executionContext.initialAgentContext()).thenReturn(storedContext);
      when(executionContext.toolElements())
          .thenReturn(
              List.of(new AdHocToolElement("processTool", null, null, Map.of(), List.of())));
      mockJobContextMetadata(MIGRATED_PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY);
      when(gatewayToolHandlers.withMissingGatewayMetadata(
              storedContext.toolDefinitions(), Set.of("processTool"), true))
          .thenReturn(upgradedContext.toolDefinitions());
      when(toolsResolver.updateToolDefinitions(executionContext, upgradedContext))
          .thenReturn(migratedContext);

      final var result = agentInitializer.initializeAgent(executionContext);

      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class,
              res -> {
                assertThat(res.agentContext().toolDefinitions()).containsExactly(upgradedTool);
                assertThat(res.agentContext().properties()).containsEntry("migrated", true);
              });
      final var inOrder = inOrder(gatewayToolHandlers, toolsResolver);
      inOrder.verify(gatewayToolHandlers).withMissingGatewayMetadata(any(), any(), anyBoolean());
      inOrder.verify(toolsResolver).updateToolDefinitions(executionContext, upgradedContext);
    }

    @Test
    void tellsTheUpgradeWhetherTheProcessDefinitionOfTheJobIsTheStoredOne() {
      final var storedContext =
          AgentContext.empty()
              .withState(AgentState.READY)
              .withMetadata(
                  new AgentMetadata(
                      ORIGINAL_PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY, null, null));
      when(executionContext.initialAgentContext()).thenReturn(storedContext);
      mockJobContextMetadata(ORIGINAL_PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY);

      agentInitializer.initializeAgent(executionContext);

      verify(gatewayToolHandlers)
          .withMissingGatewayMetadata(storedContext.toolDefinitions(), Set.of(), false);
    }

    @Test
    void tellsTheUpgradeThatTheProcessDefinitionChangedWhenTheStoredContextHasNoMetadata() {
      final var storedContext = AgentContext.empty().withState(AgentState.READY);
      when(executionContext.initialAgentContext()).thenReturn(storedContext);
      when(toolsResolver.updateToolDefinitions(executionContext, storedContext))
          .thenReturn(storedContext);
      mockJobContextMetadata(ORIGINAL_PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY);

      agentInitializer.initializeAgent(executionContext);

      verify(gatewayToolHandlers)
          .withMissingGatewayMetadata(storedContext.toolDefinitions(), Set.of(), true);
    }

    @Test
    void keepsTheStoredAgentContextWhenTheUpgradeChangesNothing() {
      final var storedContext =
          AgentContext.empty()
              .withState(AgentState.READY)
              .withMetadata(
                  new AgentMetadata(
                      ORIGINAL_PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY, null, null))
              .withToolDefinitions(List.of(upgradedTool));
      when(executionContext.initialAgentContext()).thenReturn(storedContext);
      mockJobContextMetadata(ORIGINAL_PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY);

      final var result = agentInitializer.initializeAgent(executionContext);

      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class, res -> assertThat(res.agentContext()).isSameAs(storedContext));
    }

    @Test
    void usesTheUpgradedAgentContextWhenTheToolDiscoveryCompletes() {
      final var storedContext =
          AgentContext.empty()
              .withState(AgentState.TOOL_DISCOVERY)
              .withToolDefinitions(List.of(storedTool));
      final var upgradedContext = storedContext.withToolDefinitions(List.of(upgradedTool));
      when(executionContext.initialAgentContext()).thenReturn(storedContext);
      when(gatewayToolHandlers.withMissingGatewayMetadata(any(), any(), anyBoolean()))
          .thenReturn(upgradedContext.toolDefinitions());
      when(gatewayToolHandlers.allToolDiscoveryResultsPresent(eq(upgradedContext), any()))
          .thenReturn(true);
      when(gatewayToolHandlers.handleToolDiscoveryResults(eq(upgradedContext), any()))
          .thenAnswer(args ->
              new GatewayToolDiscoveryResult(args.getArgument(0, AgentContext.class), List.of()));

      final var result = agentInitializer.initializeAgent(executionContext);

      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class,
              res ->
                  assertThat(res.agentContext().toolDefinitions()).containsExactly(upgradedTool));
    }

    @Test
    void failsTheJobAndReadsNoToolDefinitionsWhenNoHandlerClaimsAStoredTool() {
      final var storedContext =
          AgentContext.empty().withState(AgentState.READY).withToolDefinitions(List.of(storedTool));
      when(executionContext.initialAgentContext()).thenReturn(storedContext);
      when(gatewayToolHandlers.withMissingGatewayMetadata(any(), any(), anyBoolean()))
          .thenThrow(new GatewayToolOwnerNotFoundException("MCP_files___read"));

      assertThatThrownBy(() -> agentInitializer.initializeAgent(executionContext))
          .isInstanceOf(GatewayToolOwnerNotFoundException.class);

      verifyNoInteractions(toolsResolver);
    }

    @Test
    void doesNotUpgradeTheContextOfANewAgent() {
      when(executionContext.jobContext()).thenReturn(jobContext);
      when(jobContext.getProcessDefinitionKey()).thenReturn(MIGRATED_PROCESS_DEFINITION_KEY);
      when(jobContext.getProcessInstanceKey()).thenReturn(PROCESS_INSTANCE_KEY);
      when(toolsResolver.loadAdHocToolsSchema(any(AgentExecutionContext.class)))
          .thenReturn(new AdHocToolsSchemaResponse(List.of(), castToNonNull(null)));

      agentInitializer.initializeAgent(executionContext);

      verify(gatewayToolHandlers, never()).withMissingGatewayMetadata(any(), any(), anyBoolean());
    }
  }

  @Nested
  class StoredHandlerStatesUpgrade {

    private final AgentMetadata metadata = new AgentMetadata(1L, 2L, null, null);
    private final AgentContext storedContext =
        AgentContext.empty()
            .withState(AgentState.READY)
            .withMetadata(metadata)
            .withProperty("mcpClients", List.of("files"));
    private final AgentContext upgradedContext =
        AgentContext.empty()
            .withState(AgentState.READY)
            .withMetadata(metadata)
            .withProperty("mcpClient", Map.of("elementIds", List.of("files")));

    @Test
    void upgradesTheStoredHandlerStatesBeforeTheStoredToolDefinitions() {
      when(executionContext.initialAgentContext()).thenReturn(storedContext);
      when(gatewayToolHandlers.withUpgradedHandlerStates(storedContext))
          .thenReturn(upgradedContext);

      final var result = agentInitializer.initializeAgent(executionContext);

      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class,
              res -> assertThat(res.agentContext()).isEqualTo(upgradedContext));
      final var inOrder = inOrder(gatewayToolHandlers);
      inOrder.verify(gatewayToolHandlers).withUpgradedHandlerStates(storedContext);
      inOrder
          .verify(gatewayToolHandlers)
          .withMissingGatewayMetadata(eq(upgradedContext.toolDefinitions()), any(), anyBoolean());
    }

    @Test
    void completesTheToolDiscoveryOfAContextStoredWithTheFormerKeys() {
      final var discoveringStoredContext = storedContext.withState(AgentState.TOOL_DISCOVERY);
      final var discoveringUpgradedContext = upgradedContext.withState(AgentState.TOOL_DISCOVERY);
      when(executionContext.initialAgentContext()).thenReturn(discoveringStoredContext);
      when(gatewayToolHandlers.withUpgradedHandlerStates(discoveringStoredContext))
          .thenReturn(discoveringUpgradedContext);
      when(gatewayToolHandlers.allToolDiscoveryResultsPresent(
              eq(discoveringUpgradedContext), any()))
          .thenReturn(true);
      when(gatewayToolHandlers.handleToolDiscoveryResults(eq(discoveringUpgradedContext), any()))
          .thenReturn(new GatewayToolDiscoveryResult(discoveringUpgradedContext, List.of()));

      final var result = agentInitializer.initializeAgent(executionContext);

      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class,
              res ->
                  assertThat(res.agentContext())
                      .isEqualTo(discoveringUpgradedContext.withState(AgentState.READY)));
    }

    @Test
    void doesNotUpgradeTheContextOfANewAgent() {
      when(toolsResolver.loadAdHocToolsSchema(any(AgentExecutionContext.class)))
          .thenReturn(new AdHocToolsSchemaResponse(List.of(), castToNonNull(null)));

      agentInitializer.initializeAgent(executionContext);

      verify(gatewayToolHandlers, never()).withUpgradedHandlerStates(any());
    }
  }

  @Nested
  class AgentInstanceCreation {

    private static final long PROCESS_DEFINITION_KEY = 100L;
    private static final long PROCESS_INSTANCE_KEY = 200L;
    private static final String AGENT_DEFINITION_KEY_HEADER = "io.camunda.zeebe:agentDefinitionKey";

    @BeforeEach
    void setUp() {
      lenient().when(executionContext.jobContext()).thenReturn(jobContext);
      lenient().when(jobContext.getProcessDefinitionKey()).thenReturn(PROCESS_DEFINITION_KEY);
      lenient().when(jobContext.getProcessInstanceKey()).thenReturn(PROCESS_INSTANCE_KEY);
      lenient()
          .when(jobContext.getCustomHeaders())
          .thenReturn(Map.of(AGENT_DEFINITION_KEY_HEADER, "6755399441055744"));
    }

    @Test
    void shouldCreateAgentInstanceOnFirstInitialization() {
      // null initialAgentContext → creates INITIALIZING context without agentInstanceKey
      when(agentInstanceClient.create(any(AgentExecutionContext.class)))
          .thenReturn(AgentInstanceKey.of(12345L));
      when(toolsResolver.loadAdHocToolsSchema(any(AgentExecutionContext.class)))
          .thenReturn(new AdHocToolsSchemaResponse(List.of(), castToNonNull(null)));

      final var result = (ReadyToConverse) agentInitializer.initializeAgent(executionContext);

      verify(agentInstanceClient, times(1)).create(any(AgentExecutionContext.class));
      assertThat(result.agentContext().metadata()).isNotNull();
      assertThat(result.agentContext().metadata().agentInstanceKey())
          .isEqualTo(AgentInstanceKey.of(12345L));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void shouldSkipAgentInstanceCreationWhenAgentDefinitionKeyHeaderIsBlank(String headerValue) {
      final var headers = new HashMap<String, String>();
      headers.put(AGENT_DEFINITION_KEY_HEADER, headerValue);
      when(jobContext.getCustomHeaders()).thenReturn(headers);
      when(toolsResolver.loadAdHocToolsSchema(any(AgentExecutionContext.class)))
          .thenReturn(new AdHocToolsSchemaResponse(List.of(), castToNonNull(null)));

      final var result = (ReadyToConverse) agentInitializer.initializeAgent(executionContext);

      verify(agentInstanceClient, never()).create(any());
      assertThat(result.agentContext().metadata()).isNotNull();
      assertThat(result.agentContext().metadata().agentInstanceKey()).isNull();
    }

    @Test
    void shouldSkipAgentInstanceCreationWhenAgentDefinitionKeyHeaderMissing() {
      when(jobContext.getCustomHeaders()).thenReturn(Map.of("some-other-header", "value"));
      when(toolsResolver.loadAdHocToolsSchema(any(AgentExecutionContext.class)))
          .thenReturn(new AdHocToolsSchemaResponse(List.of(), castToNonNull(null)));

      final var result = (ReadyToConverse) agentInitializer.initializeAgent(executionContext);

      verify(agentInstanceClient, never()).create(any());
      assertThat(result.agentContext().metadata()).isNotNull();
      assertThat(result.agentContext().metadata().agentInstanceKey()).isNull();
    }

    @Test
    void shouldSkipAgentInstanceCreationWhenCustomHeadersIsNull() {
      when(jobContext.getCustomHeaders()).thenReturn(null);
      when(toolsResolver.loadAdHocToolsSchema(any(AgentExecutionContext.class)))
          .thenReturn(new AdHocToolsSchemaResponse(List.of(), castToNonNull(null)));

      final var result = (ReadyToConverse) agentInitializer.initializeAgent(executionContext);

      verify(agentInstanceClient, never()).create(any());
      assertThat(result.agentContext().metadata()).isNotNull();
      assertThat(result.agentContext().metadata().agentInstanceKey()).isNull();
    }

    @Test
    void shouldSkipAgentInstanceCreationWhenKeyAlreadyPresent() {
      final var existingMetadata =
          new AgentMetadata(
              PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY, AgentInstanceKey.of(99L), null);
      final var agentContext =
          AgentContext.empty().withState(AgentState.INITIALIZING).withMetadata(existingMetadata);
      when(executionContext.initialAgentContext()).thenReturn(agentContext);
      when(toolsResolver.loadAdHocToolsSchema(any(AgentExecutionContext.class)))
          .thenReturn(new AdHocToolsSchemaResponse(List.of(), castToNonNull(null)));

      agentInitializer.initializeAgent(executionContext);

      verify(agentInstanceClient, never()).create(any());
    }

    @Test
    void shouldSkipAgentInstanceCreationOnMissingAgentInstanceKeyInExistingAgentContext() {
      final var existingMetadata =
          new AgentMetadata(PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY, null, null);
      // one step ahead of the initialization state
      final var agentContext =
          AgentContext.empty().withState(AgentState.TOOL_DISCOVERY).withMetadata(existingMetadata);
      when(executionContext.initialAgentContext()).thenReturn(agentContext);

      agentInitializer.initializeAgent(executionContext);

      verify(agentInstanceClient, never()).create(any());
    }

    @Test
    void shouldPropagateConnectorExceptionWhenAgentInstanceCreationFails() {
      final var failure =
          new ConnectorException(
              ERROR_CODE_AGENT_INSTANCE_CREATION_FAILED, "Failed to create agent instance");
      when(agentInstanceClient.create(any(AgentExecutionContext.class))).thenThrow(failure);

      assertThatThrownBy(() -> agentInitializer.initializeAgent(executionContext))
          .isInstanceOf(ConnectorException.class)
          .satisfies(e ->
              assertThat(((ConnectorException) e).getErrorCode())
                  .isEqualTo(ERROR_CODE_AGENT_INSTANCE_CREATION_FAILED));
    }
  }

  @Nested
  class WithCompletedAtResolution {

    private static final long PROCESS_DEFINITION_KEY = 300L;
    private static final long PROCESS_INSTANCE_KEY = 400L;

    @Test
    void shouldResolveCompletedAtBeforeDispatchingAndUseTheResolvedResults() {
      final var metadata =
          new AgentMetadata(PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY, null, null);
      final var agentContext =
          AgentContext.empty()
              .withState(AgentState.READY)
              .withMetadata(metadata)
              .withToolDefinitions(TOOL_DEFINITIONS);
      when(executionContext.initialAgentContext()).thenReturn(agentContext);
      when(executionContext.initialToolCallResults()).thenReturn(TOOL_CALL_RESULTS);
      mockJobContextMetadata(PROCESS_DEFINITION_KEY, PROCESS_INSTANCE_KEY);

      final var resolvedToolCallResults =
          List.of(
              TOOL_CALL_RESULTS.get(0).withCompletedAt(OffsetDateTime.now(ZoneId.systemDefault())));
      when(completedAtResolver.resolve(TOOL_CALL_RESULTS)).thenReturn(resolvedToolCallResults);

      final var result = agentInitializer.initializeAgent(executionContext);

      assertThat(result)
          .isInstanceOfSatisfying(
              ReadyToConverse.class,
              res -> {
                assertThat(res.agentContext()).usingRecursiveComparison().isEqualTo(agentContext);
                assertThat(res.toolCallResults()).isEqualTo(resolvedToolCallResults);
              });
      verify(completedAtResolver).resolve(TOOL_CALL_RESULTS);
    }
  }

  private void verifyOnlyTheUpgradesOfTheStoredStateReachedTheRegistry() {
    verify(gatewayToolHandlers).withUpgradedHandlerStates(any());
    verify(gatewayToolHandlers).withMissingGatewayMetadata(any(), any(), anyBoolean());
    verifyNoMoreInteractions(gatewayToolHandlers);
  }

  private void mockJobContextMetadata(long processDefinitionKey, long processInstanceKey) {
    when(executionContext.jobContext()).thenReturn(jobContext);
    when(jobContext.getProcessDefinitionKey()).thenReturn(processDefinitionKey);
    when(jobContext.getProcessInstanceKey()).thenReturn(processInstanceKey);
  }
}
