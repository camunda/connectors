/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.tool;

import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TOOL_CALLS;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TOOL_CALL_RESULTS;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TOOL_DEFINITIONS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.aiagent.api.tool.DiscoveredGatewayTool;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolDefinitionUpdates;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolDiscoveryInitiationResult;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolHandler;
import io.camunda.connector.agenticai.aiagent.api.tool.StoredStateUpgrade;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolMetadata;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class GatewayToolHandlerRegistryTest {

  @Nested
  class Registration {

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = " ")
    void throwsExceptionOnCreatingRegistry_whenHandlerHasEmptyType(String type) {
      assertThatThrownBy(
              () -> new GatewayToolHandlerRegistryImpl(List.of(gatewayToolHandler(type))))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("Invalid gateway tool handler type: '%s'".formatted(type));
    }

    @Test
    void throwsExceptionOnCreatingRegistry_whenHandlerHasDefaultType() {
      assertThatThrownBy(
              () -> new GatewayToolHandlerRegistryImpl(List.of(gatewayToolHandler("_default"))))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("Invalid gateway tool handler type: '_default'");
    }

    @Test
    void throwsExceptionOnCreatingRegistry_whenHandlerHasDuplicateType() {
      assertThatThrownBy(() ->
              new GatewayToolHandlerRegistryImpl(
                  List.of(gatewayToolHandler("A"), gatewayToolHandler("A"))))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("Duplicate gateway tool handler type: 'A'");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = " ")
    void throwsExceptionOnRegisteringHandler_whenHandlerHasEmptyType(String type) {
      final var registry = new GatewayToolHandlerRegistryImpl();
      assertThatThrownBy(() -> registry.register(gatewayToolHandler(type)))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("Invalid gateway tool handler type: '%s'".formatted(type));
    }

    @Test
    void throwsExceptionOnRegisteringHandler_whenHandlerHasDefaultType() {
      final var registry = new GatewayToolHandlerRegistryImpl();
      assertThatThrownBy(() -> registry.register(gatewayToolHandler("_default")))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("Invalid gateway tool handler type: '_default'");
    }

    @Test
    void throwsExceptionOnRegisteringHandler_whenHandlerHasDuplicateType() {
      final var registry = new GatewayToolHandlerRegistryImpl();
      registry.register(gatewayToolHandler("A"));

      assertThatThrownBy(() -> registry.register(gatewayToolHandler("A")))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("Duplicate gateway tool handler type: 'A'");
    }

    private GatewayToolHandler gatewayToolHandler(String type) {
      final var handler = mock(GatewayToolHandler.class);
      when(handler.type()).thenReturn(type);
      return handler;
    }
  }

  @Nested
  class Execution {

    private static final AgentContext AGENT_CONTEXT =
        AgentContext.empty().withToolDefinitions(TOOL_DEFINITIONS).withProperty("some", "property");

    private static final List<GatewayToolDefinition> GATEWAY_TOOL_DEFINITIONS =
        List.of(
            GatewayToolDefinition.builder()
                .type("mcpClient")
                .name("GatewayA")
                .description("The gateway handled by handler A.")
                .build(),
            GatewayToolDefinition.builder()
                .type("anotherType")
                .name("GatewayB")
                .description("Some other gateway type handled by handler B.")
                .build());

    private static final List<ToolDefinition> GATEWAY_A_TOOL_DEFINITIONS =
        List.of(
            ToolDefinition.builder().name("AFirstTool").description("Gateway A first tool").build(),
            ToolDefinition.builder()
                .name("ASecondTool")
                .description("Gateway A second tool")
                .inputSchema(Map.of("type", "object"))
                .build());

    private static final List<ToolDefinition> GATEWAY_B_TOOL_DEFINITIONS =
        List.of(
            ToolDefinition.builder().name("BFirstTool").description("Gateway B first tool").build(),
            ToolDefinition.builder()
                .name("BSecondTool")
                .description("Gateway B second tool")
                .build());

    private static ToolDefinition withGateway(
        ToolDefinition definition, String type, String elementId) {
      return definition.withMetadata(new GatewayToolMetadata(type, elementId).toToolMetadata());
    }

    @Mock private GatewayToolHandler handlerA;
    @Mock private GatewayToolHandler handlerB;

    private GatewayToolHandlerRegistry registry;

    @BeforeEach
    void setUp() {
      when(handlerA.type()).thenReturn("handlerA");
      when(handlerB.type()).thenReturn("handlerB");
      registry = new GatewayToolHandlerRegistryImpl(List.of(handlerA, handlerB));
    }

    @Nested
    class InitiateToolDiscovery {

      @Test
      void returnsUnmodifiedAgentContext_whenNoHandlersAreRegistered() {
        final var emptyRegistry = new GatewayToolHandlerRegistryImpl();
        final var result =
            emptyRegistry.initiateToolDiscovery(AGENT_CONTEXT, GATEWAY_TOOL_DEFINITIONS);

        assertThat(result.agentContext()).isEqualTo(AGENT_CONTEXT);
        assertThat(result.toolDiscoveryToolCalls()).isEmpty();
      }

      @Test
      void collectsToolDiscoveryToolCallsAndWritesTheStateOfEachHandlerUnderItsType() {
        final var handlerAToolDiscoveryToolCall =
            ToolCall.builder().id("handlerA_discovery").name("GatewayA").build();
        when(handlerA.initiateToolDiscovery(any(AgentContext.class), eq(GATEWAY_TOOL_DEFINITIONS)))
            .thenReturn(
                new GatewayToolDiscoveryInitiationResult(
                    Map.of("elementIds", List.of("GatewayA")),
                    List.of(handlerAToolDiscoveryToolCall)));

        final var handlerBToolDiscoveryToolCall =
            ToolCall.builder().id("handlerB_discovery").name("GatewayB").build();
        when(handlerB.initiateToolDiscovery(any(AgentContext.class), eq(GATEWAY_TOOL_DEFINITIONS)))
            .thenReturn(
                new GatewayToolDiscoveryInitiationResult(
                    Map.of("count", 1), List.of(handlerBToolDiscoveryToolCall)));

        final var result = registry.initiateToolDiscovery(AGENT_CONTEXT, GATEWAY_TOOL_DEFINITIONS);

        assertThat(result.agentContext())
            .isEqualTo(
                AGENT_CONTEXT
                    .withProperty("handlerA", Map.of("elementIds", List.of("GatewayA")))
                    .withProperty("handlerB", Map.of("count", 1)));
        assertThat(result.toolDiscoveryToolCalls())
            .containsExactly(handlerAToolDiscoveryToolCall, handlerBToolDiscoveryToolCall);
      }

      @Test
      void replacesTheEntryOfAHandlerThatReturnsAnEmptyMap() {
        final var agentContext =
            AGENT_CONTEXT.withProperty("handlerA", Map.of("elementIds", List.of("replaced")));
        when(handlerA.initiateToolDiscovery(any(AgentContext.class), eq(GATEWAY_TOOL_DEFINITIONS)))
            .thenReturn(new GatewayToolDiscoveryInitiationResult(Map.of(), List.of()));
        when(handlerB.initiateToolDiscovery(any(AgentContext.class), eq(GATEWAY_TOOL_DEFINITIONS)))
            .thenReturn(new GatewayToolDiscoveryInitiationResult(null, List.of()));

        final var result = registry.initiateToolDiscovery(agentContext, GATEWAY_TOOL_DEFINITIONS);

        assertThat(result.agentContext())
            .isEqualTo(agentContext.withProperty("handlerA", Map.of()));
      }

      @Test
      void keepsTheEntryOfAHandlerThatReturnsNoState() {
        final var agentContext =
            AGENT_CONTEXT.withProperty("handlerA", Map.of("elementIds", List.of("kept")));
        when(handlerA.initiateToolDiscovery(any(AgentContext.class), eq(GATEWAY_TOOL_DEFINITIONS)))
            .thenReturn(new GatewayToolDiscoveryInitiationResult(null, List.of()));
        when(handlerB.initiateToolDiscovery(any(AgentContext.class), eq(GATEWAY_TOOL_DEFINITIONS)))
            .thenReturn(new GatewayToolDiscoveryInitiationResult(Map.of("count", 1), List.of()));

        final var result = registry.initiateToolDiscovery(agentContext, GATEWAY_TOOL_DEFINITIONS);

        assertThat(result.agentContext())
            .isEqualTo(agentContext.withProperty("handlerB", Map.of("count", 1)));
      }

      @Test
      void asksEachHandlerWithTheAgentContextThatHoldsTheStatesOfTheHandlersBeforeIt() {
        when(handlerA.initiateToolDiscovery(any(AgentContext.class), eq(GATEWAY_TOOL_DEFINITIONS)))
            .thenReturn(new GatewayToolDiscoveryInitiationResult(Map.of("a", 1), List.of()));
        when(handlerB.initiateToolDiscovery(any(AgentContext.class), eq(GATEWAY_TOOL_DEFINITIONS)))
            .thenReturn(new GatewayToolDiscoveryInitiationResult(null, List.of()));

        registry.initiateToolDiscovery(AGENT_CONTEXT, GATEWAY_TOOL_DEFINITIONS);

        verify(handlerB)
            .initiateToolDiscovery(
                AGENT_CONTEXT.withProperty("handlerA", Map.of("a", 1)), GATEWAY_TOOL_DEFINITIONS);
      }
    }

    @Nested
    class WithUpgradedHandlerStates {

      @Test
      void writesTheStateOfAHandlerWithoutAnEntryAndRemovesTheKeysThatItReplaces() {
        final var storedContext =
            AGENT_CONTEXT.withProperty("formerB", List.of("x")).withProperty("other", "kept");
        when(handlerB.upgradeStoredState(storedContext))
            .thenReturn(
                Optional.of(
                    new StoredStateUpgrade(Map.of("elementIds", List.of("x")), Set.of("formerB"))));

        final var result = registry.withUpgradedHandlerStates(storedContext);

        assertThat(result.properties())
            .containsOnly(
                Map.entry("some", "property"),
                Map.entry("other", "kept"),
                Map.entry("handlerB", Map.of("elementIds", List.of("x"))));
        assertThat(result.toolDefinitions()).isEqualTo(storedContext.toolDefinitions());
      }

      @Test
      void asksOnlyTheHandlersWhoseEntryIsMissing() {
        final var storedContext =
            AGENT_CONTEXT.withProperty("handlerA", Map.of("elementIds", List.of("a")));

        final var result = registry.withUpgradedHandlerStates(storedContext);

        verify(handlerA, never()).upgradeStoredState(any());
        verify(handlerB).upgradeStoredState(storedContext);
        assertThat(result).isSameAs(storedContext);
      }

      @Test
      void returnsTheGivenAgentContext_whenNoHandlerReturnsAState() {
        assertThat(registry.withUpgradedHandlerStates(AGENT_CONTEXT)).isSameAs(AGENT_CONTEXT);
      }

      @Test
      void keepsTheUpgradedStateOfAHandlerWhoseTypeIsReplacedByTheUpgradeOfAnotherHandler() {
        final var storedContext = AGENT_CONTEXT.withProperty("formerA", 1);
        when(handlerA.upgradeStoredState(storedContext))
            .thenReturn(
                Optional.of(
                    new StoredStateUpgrade(Map.of("value", 1), Set.of("formerA", "handlerB"))));
        when(handlerB.upgradeStoredState(storedContext))
            .thenReturn(Optional.of(new StoredStateUpgrade(Map.of("value", 2), Set.of())));

        final var result = registry.withUpgradedHandlerStates(storedContext);

        assertThat(result.properties())
            .containsOnly(
                Map.entry("some", "property"),
                Map.entry("handlerA", Map.of("value", 1)),
                Map.entry("handlerB", Map.of("value", 2)));
      }

      @Test
      void keepsTheUpgradedStateOfAHandlerWhoseTypeIsReplacedByTheUpgradeOfALaterHandler() {
        final var storedContext = AGENT_CONTEXT.withProperty("formerB", 2);
        when(handlerA.upgradeStoredState(storedContext))
            .thenReturn(Optional.of(new StoredStateUpgrade(Map.of("value", 1), Set.of())));
        when(handlerB.upgradeStoredState(storedContext))
            .thenReturn(
                Optional.of(
                    new StoredStateUpgrade(Map.of("value", 2), Set.of("formerB", "handlerA"))));

        final var result = registry.withUpgradedHandlerStates(storedContext);

        assertThat(result.properties())
            .containsOnly(
                Map.entry("some", "property"),
                Map.entry("handlerA", Map.of("value", 1)),
                Map.entry("handlerB", Map.of("value", 2)));
      }

      @Test
      void replacesTheKeysOfEachUpgradedHandler() {
        final var storedContext =
            AGENT_CONTEXT.withProperty("formerA", 1).withProperty("formerB", 2);
        when(handlerA.upgradeStoredState(storedContext))
            .thenReturn(Optional.of(new StoredStateUpgrade(Map.of("value", 1), Set.of("formerA"))));
        when(handlerB.upgradeStoredState(storedContext))
            .thenReturn(Optional.of(new StoredStateUpgrade(Map.of("value", 2), Set.of("formerB"))));

        final var result = registry.withUpgradedHandlerStates(storedContext);

        assertThat(result.properties())
            .containsOnly(
                Map.entry("some", "property"),
                Map.entry("handlerA", Map.of("value", 1)),
                Map.entry("handlerB", Map.of("value", 2)));
      }
    }

    @Nested
    class AllToolDiscoveryResultsPresent {

      private static final List<ToolCallResult> TOOL_CALL_RESULTS =
          List.of(
              ToolCallResult.builder().id("result1").name("tool1").content("content1").build(),
              ToolCallResult.builder().id("result2").name("tool2").content("content2").build());

      @Test
      void returnsTrue_whenAllHandlersReturnTrue() {
        when(handlerA.allToolDiscoveryResultsPresent(AGENT_CONTEXT, TOOL_CALL_RESULTS))
            .thenReturn(true);
        when(handlerB.allToolDiscoveryResultsPresent(AGENT_CONTEXT, TOOL_CALL_RESULTS))
            .thenReturn(true);

        assertThat(registry.allToolDiscoveryResultsPresent(AGENT_CONTEXT, TOOL_CALL_RESULTS))
            .isTrue();
      }

      @Test
      void returnsFalse_whenAnyHandlerReturnsFalse() {
        when(handlerA.allToolDiscoveryResultsPresent(AGENT_CONTEXT, TOOL_CALL_RESULTS))
            .thenReturn(true);
        when(handlerB.allToolDiscoveryResultsPresent(AGENT_CONTEXT, TOOL_CALL_RESULTS))
            .thenReturn(false);

        assertThat(registry.allToolDiscoveryResultsPresent(AGENT_CONTEXT, TOOL_CALL_RESULTS))
            .isFalse();
      }

      @Test
      void returnsFalse_whenFirstHandlerReturnsFalse() {
        when(handlerA.allToolDiscoveryResultsPresent(AGENT_CONTEXT, TOOL_CALL_RESULTS))
            .thenReturn(false);

        assertThat(registry.allToolDiscoveryResultsPresent(AGENT_CONTEXT, TOOL_CALL_RESULTS))
            .isFalse();
      }

      @Test
      void returnsTrue_whenNoHandlersAreRegistered() {
        final var emptyRegistry = new GatewayToolHandlerRegistryImpl();

        assertThat(emptyRegistry.allToolDiscoveryResultsPresent(AGENT_CONTEXT, TOOL_CALL_RESULTS))
            .isTrue();
      }
    }

    @Nested
    class HandleToolDiscoveryResults {

      @Test
      void delegatesToolDiscoveryResultsToHandlers_withoutRemainingToolCallResults() {
        testHandleToolDiscoveryResults(List.of());
      }

      @Test
      void delegatesToolDiscoveryResultsToHandlers_withRemainingToolCallResults() {
        testHandleToolDiscoveryResults(TOOL_CALL_RESULTS);
      }

      private void testHandleToolDiscoveryResults(
          List<ToolCallResult> nonDiscoveryToolCallResults) {
        // tool call results, mixed with 2 gateway results for handler A and one for handler B
        final var handlerAToolCallResults =
            List.of(
                ToolCallResult.builder()
                    .id("handlerA_discovery1")
                    .name("GatewayA1")
                    .content(Map.of("handlerAFormat", List.of(GATEWAY_A_TOOL_DEFINITIONS.get(0))))
                    .build(),
                ToolCallResult.builder()
                    .id("handlerA_discovery2")
                    .name("GatewayA2")
                    .content(Map.of("handlerAFormat", List.of(GATEWAY_A_TOOL_DEFINITIONS.get(1))))
                    .build());
        final var handlerBToolCallResults =
            List.of(
                ToolCallResult.builder()
                    .id("handlerB_discovery")
                    .name("GatewayB")
                    .content(Map.of("aDifferentHandlerBFormat", GATEWAY_B_TOOL_DEFINITIONS))
                    .build());

        final var toolCallResults = new ArrayList<>(nonDiscoveryToolCallResults);
        toolCallResults.addAll(handlerAToolCallResults);
        toolCallResults.addAll(handlerBToolCallResults);

        when(handlerA.handlesToolDiscoveryResult(any(ToolCallResult.class)))
            .thenAnswer(i -> {
              final var id = i.getArgument(0, ToolCallResult.class).id();
              assertThat(id).isNotNull();
              return id.startsWith("handlerA_");
            });
        when(handlerA.handleToolDiscoveryResults(AGENT_CONTEXT, handlerAToolCallResults))
            .thenReturn(
                List.of(
                    new DiscoveredGatewayTool("GatewayA1", GATEWAY_A_TOOL_DEFINITIONS.get(0)),
                    new DiscoveredGatewayTool("GatewayA2", GATEWAY_A_TOOL_DEFINITIONS.get(1))));

        when(handlerB.handlesToolDiscoveryResult(any(ToolCallResult.class)))
            .thenAnswer(i -> {
              final var id = i.getArgument(0, ToolCallResult.class).id();
              assertThat(id).isNotNull();
              return id.startsWith("handlerB_");
            });
        when(handlerB.handleToolDiscoveryResults(AGENT_CONTEXT, handlerBToolCallResults))
            .thenReturn(
                GATEWAY_B_TOOL_DEFINITIONS.stream()
                    .map(definition -> new DiscoveredGatewayTool("GatewayB", definition))
                    .toList());

        final var result = registry.handleToolDiscoveryResults(AGENT_CONTEXT, toolCallResults);

        final var expectedToolDefinitions = new ArrayList<>(TOOL_DEFINITIONS);
        expectedToolDefinitions.add(
            withGateway(GATEWAY_A_TOOL_DEFINITIONS.get(0), "handlerA", "GatewayA1"));
        expectedToolDefinitions.add(
            withGateway(GATEWAY_A_TOOL_DEFINITIONS.get(1), "handlerA", "GatewayA2"));
        GATEWAY_B_TOOL_DEFINITIONS.forEach(definition ->
            expectedToolDefinitions.add(withGateway(definition, "handlerB", "GatewayB")));

        assertThat(result.agentContext())
            .usingRecursiveComparison()
            .ignoringFields("toolDefinitions")
            .isEqualTo(AGENT_CONTEXT);
        assertThat(result.agentContext().toolDefinitions())
            .containsExactlyInAnyOrderElementsOf(expectedToolDefinitions);

        assertThat(result.remainingToolCallResults())
            .hasSize(nonDiscoveryToolCallResults.size())
            .containsExactlyElementsOf(nonDiscoveryToolCallResults);
      }

      @Test
      void writesTheGatewayOfTheHandlerOverItsOwnAndKeepsTheOtherMetadata() {
        final var toolCallResults =
            List.of(ToolCallResult.builder().id("handlerA_discovery").name("GatewayA1").build());
        final var discovered =
            ToolDefinition.builder()
                .name("AFirstTool")
                .metadata(
                    Map.of(
                        "other",
                        "value",
                        "gateway",
                        Map.of("type", "someOtherHandler", "elementId", "someOtherElement")))
                .build();
        when(handlerA.handlesToolDiscoveryResult(any(ToolCallResult.class))).thenReturn(true);
        when(handlerA.handleToolDiscoveryResults(AGENT_CONTEXT, toolCallResults))
            .thenReturn(List.of(new DiscoveredGatewayTool("GatewayA1", discovered)));

        final var result = registry.handleToolDiscoveryResults(AGENT_CONTEXT, toolCallResults);

        assertThat(result.agentContext().toolDefinitions())
            .contains(
                discovered.withMetadata(
                    Map.of(
                        "other",
                        "value",
                        "gateway",
                        Map.of("type", "handlerA", "elementId", "GatewayA1"))));
      }
    }

    @Nested
    class TransformToolCalls {

      private static final List<ToolCall> GATEWAY_TOOL_CALLS =
          List.of(
              ToolCall.builder()
                  .id("GatewayA1_AFirstTool_123456")
                  .name("GatewayA1_AFirstTool")
                  .arguments(Map.of("arg1", "value1"))
                  .build(),
              ToolCall.builder()
                  .id("GatewayA2_ASecondTool_123456")
                  .name("GatewayA2_ASecondTool")
                  .arguments(Map.of("arg2", "value2"))
                  .build(),
              ToolCall.builder()
                  .id("GatewayB_BFirstTool_123456")
                  .name("GatewayB_BFirstTool")
                  .arguments(Map.of("arg3", "value3"))
                  .build());

      private static final List<ToolCall> EXPECTED_TRANSFORMED_GATEWAY_TOOL_CALLS =
          List.of(
              ToolCall.builder()
                  .id("GatewayA1_AFirstTool_123456")
                  .name("GatewayA1")
                  .arguments(
                      Map.ofEntries(
                          Map.entry("toolName", "AFirstTool"),
                          Map.entry("arguments", Map.of("arg1", "value1"))))
                  .build(),
              ToolCall.builder()
                  .id("GatewayA2_ASecondTool_123456")
                  .name("GatewayA2")
                  .arguments(
                      Map.ofEntries(
                          Map.entry("toolName", "ASecondTool"),
                          Map.entry("arguments", Map.of("arg2", "value2"))))
                  .build(),
              ToolCall.builder()
                  .id("GatewayB_BFirstTool_123456")
                  .name("GatewayB")
                  .arguments(
                      // payload is handler specific - in this case we assume handler B maps to an
                      // operation property
                      Map.ofEntries(
                          Map.entry("operation", "BFirstTool"),
                          Map.entry("params", Map.of("arg3", "value3"))))
                  .build());

      @Test
      void transformToolCallsPassesThroughAllHandlers_withoutNonGatewayToolCalls() {
        testTransformToolCalls(List.of());
      }

      @Test
      void transformToolCallsPassesThroughAllHandlers_keepsNonGatewayToolCallsUnmodified() {
        testTransformToolCalls(TOOL_CALLS);
      }

      private void testTransformToolCalls(List<ToolCall> nonGatewayToolCalls) {
        when(handlerA.transformToolCalls(eq(AGENT_CONTEXT), anyList()))
            .thenAnswer(i -> {
              List<ToolCall> tc = i.getArgument(1);
              return tc.stream()
                  .map(toolCall -> {
                    if (toolCall.id().startsWith("GatewayA")) {
                      return ToolCall.builder()
                          .id(toolCall.id())
                          .name(toolCall.name().split("_", 2)[0]) // extract gateway name
                          .arguments(
                              Map.ofEntries(
                                  Map.entry("toolName", toolCall.name().split("_", 2)[1]),
                                  Map.entry("arguments", toolCall.arguments())))
                          .build();
                    } else {
                      return toolCall;
                    }
                  })
                  .toList();
            });

        when(handlerB.transformToolCalls(eq(AGENT_CONTEXT), anyList()))
            .thenAnswer(i -> {
              List<ToolCall> tc = i.getArgument(1);
              return tc.stream()
                  .map(toolCall -> {
                    if (toolCall.id().startsWith("GatewayB")) {
                      return ToolCall.builder()
                          .id(toolCall.id())
                          .name(toolCall.name().split("_", 2)[0]) // extract gateway name
                          .arguments(
                              Map.ofEntries(
                                  Map.entry("operation", toolCall.name().split("_", 2)[1]),
                                  Map.entry("params", toolCall.arguments())))
                          .build();
                    } else {
                      return toolCall;
                    }
                  })
                  .toList();
            });

        final var toolCalls = new ArrayList<>(GATEWAY_TOOL_CALLS);
        toolCalls.addAll(nonGatewayToolCalls);

        final var transformed = registry.transformToolCalls(AGENT_CONTEXT, toolCalls);

        final var expectedToolCalls = new ArrayList<>(EXPECTED_TRANSFORMED_GATEWAY_TOOL_CALLS);
        expectedToolCalls.addAll(nonGatewayToolCalls);

        assertThat(transformed).containsExactlyInAnyOrderElementsOf(expectedToolCalls);
      }
    }

    @Nested
    class TransformToolCallResults {

      private static final List<ToolCallResult> GATEWAY_TOOL_CALL_RESULTS =
          List.of(
              ToolCallResult.builder()
                  .id("GatewayA1_AFirstTool_123456")
                  .name("GatewayA1")
                  .content(Map.of("result1", "value1"))
                  .build(),
              ToolCallResult.builder()
                  .id("GatewayA2_ASecondTool_123456")
                  .name("GatewayA2")
                  .content(Map.of("result2", "value2"))
                  .build(),
              ToolCallResult.builder()
                  .id("GatewayB_BFirstTool_123456")
                  .name("GatewayB")
                  .content(Map.of("result3", "value3"))
                  .build());

      private static final List<ToolCallResult> EXPECTED_TRANSFORMED_GATEWAY_TOOL_CALL_RESULTS =
          List.of(
              ToolCallResult.builder()
                  .id("GatewayA1_AFirstTool_123456")
                  .name("GatewayA1_AFirstTool")
                  .elementId("GatewayA1_AFirstTool")
                  .content(Map.of("result1", "value1"))
                  .build(),
              ToolCallResult.builder()
                  .id("GatewayA2_ASecondTool_123456")
                  .name("GatewayA2_ASecondTool")
                  .elementId("GatewayA2_ASecondTool")
                  .content(Map.of("result2", "value2"))
                  .build(),
              ToolCallResult.builder()
                  .id("GatewayB_BFirstTool_123456")
                  .name("GatewayB_BFirstTool")
                  .elementId("GatewayB_BFirstTool")
                  .content(Map.of("contentB", Map.of("result3", "value3")))
                  .build());

      @Test
      void transformToolCallResultsPassesThroughAllHandlers_withoutNonGatewayToolCallResults() {
        testTransformToolCallResults(List.of());
      }

      @Test
      void
          transformToolCallResultsPassesThroughAllHandlers_keepsNonGatewayToolCallResultsUnmodified() {
        testTransformToolCallResults(TOOL_CALL_RESULTS);
      }

      @Test
      void keepsCompletedAtErrorFlagAndPropertiesOfEachInputResult_whenHandlerRebuildsTheResult() {
        final var completedAt = OffsetDateTime.parse("2026-11-24T10:15:30+01:00");
        final var eventCompletedAt = OffsetDateTime.parse("2026-11-24T10:16:00+01:00");
        final var gatewayResult =
            ToolCallResult.builder()
                .id("GatewayA_AFirstTool_123456")
                .name("GatewayA")
                .content("gateway content")
                .completedAt(completedAt)
                .error(true)
                .properties(Map.of("custom", "value"))
                .build();
        final var firstEvent =
            ToolCallResult.builder()
                .elementId("FirstEvent")
                .content("first event")
                .completedAt(eventCompletedAt)
                .build();
        final var secondEvent =
            ToolCallResult.builder()
                .elementId("SecondEvent")
                .content("second event")
                .completedAt(eventCompletedAt)
                .build();

        when(handlerA.transformToolCallResults(eq(AGENT_CONTEXT), anyList()))
            .thenAnswer(i -> {
              List<ToolCallResult> results = i.getArgument(1);
              return results.stream()
                  .map(result ->
                      result.id() == null
                          ? result
                          : ToolCallResult.builder()
                              .id(result.id())
                              .name("GatewayA_AFirstTool")
                              .content(result.content())
                              .build())
                  .toList();
            });
        when(handlerB.transformToolCallResults(eq(AGENT_CONTEXT), anyList()))
            .thenAnswer(i -> i.getArgument(1));

        final var transformed =
            registry.transformToolCallResults(
                AGENT_CONTEXT, List.of(gatewayResult, firstEvent, secondEvent));

        assertThat(transformed)
            .isEqualTo(
                List.of(
                    ToolCallResult.builder()
                        .id("GatewayA_AFirstTool_123456")
                        .name("GatewayA_AFirstTool")
                        .elementId("GatewayA_AFirstTool")
                        .content("gateway content")
                        .completedAt(completedAt)
                        .error(true)
                        .properties(Map.of("custom", "value"))
                        .build(),
                    firstEvent,
                    secondEvent));
      }

      @Test
      void keepsCompletedAtOfHandler_whenHandlerSetsCompletedAt() {
        final var inputCompletedAt = OffsetDateTime.parse("2026-11-24T10:15:30+01:00");
        final var handlerCompletedAt = OffsetDateTime.parse("2026-11-24T10:20:00+01:00");
        final var gatewayResult =
            ToolCallResult.builder()
                .id("GatewayA_AFirstTool_123456")
                .name("GatewayA")
                .content("gateway content")
                .completedAt(inputCompletedAt)
                .build();

        when(handlerA.transformToolCallResults(eq(AGENT_CONTEXT), anyList()))
            .thenAnswer(i -> {
              List<ToolCallResult> results = i.getArgument(1);
              return results.stream()
                  .map(result ->
                      ToolCallResult.builder()
                          .id(result.id())
                          .name("GatewayA_AFirstTool")
                          .content(result.content())
                          .completedAt(handlerCompletedAt)
                          .build())
                  .toList();
            });
        when(handlerB.transformToolCallResults(eq(AGENT_CONTEXT), anyList()))
            .thenAnswer(i -> i.getArgument(1));

        final var transformed =
            registry.transformToolCallResults(AGENT_CONTEXT, List.of(gatewayResult));

        assertThat(transformed)
            .isEqualTo(
                List.of(
                    ToolCallResult.builder()
                        .id("GatewayA_AFirstTool_123456")
                        .name("GatewayA_AFirstTool")
                        .elementId("GatewayA_AFirstTool")
                        .content("gateway content")
                        .completedAt(handlerCompletedAt)
                        .build()));
      }

      @Test
      void mergesPropertiesOfInputAndHandler_whenHandlerSetsProperties() {
        final var completedAt = OffsetDateTime.parse("2026-11-24T10:15:30+01:00");
        final var gatewayResult =
            ToolCallResult.builder()
                .id("GatewayA_AFirstTool_123456")
                .name("GatewayA")
                .content("gateway content")
                .completedAt(completedAt)
                .properties(Map.of("shared", "input", "inputOnly", "input"))
                .build();

        when(handlerA.transformToolCallResults(eq(AGENT_CONTEXT), anyList()))
            .thenAnswer(i -> {
              List<ToolCallResult> results = i.getArgument(1);
              return results.stream()
                  .map(result ->
                      ToolCallResult.builder()
                          .id(result.id())
                          .name("GatewayA_AFirstTool")
                          .content(result.content())
                          .properties(Map.of("shared", "handler", "handlerOnly", "handler"))
                          .build())
                  .toList();
            });
        when(handlerB.transformToolCallResults(eq(AGENT_CONTEXT), anyList()))
            .thenAnswer(i -> i.getArgument(1));

        final var transformed =
            registry.transformToolCallResults(AGENT_CONTEXT, List.of(gatewayResult));

        assertThat(transformed)
            .isEqualTo(
                List.of(
                    ToolCallResult.builder()
                        .id("GatewayA_AFirstTool_123456")
                        .name("GatewayA_AFirstTool")
                        .elementId("GatewayA_AFirstTool")
                        .content("gateway content")
                        .completedAt(completedAt)
                        .properties(
                            Map.of(
                                "shared",
                                "handler",
                                "inputOnly",
                                "input",
                                "handlerOnly",
                                "handler"))
                        .build()));
      }

      @Test
      void throwsException_whenTwoInputResultsHaveTheSameId() {
        final var firstResult =
            ToolCallResult.builder()
                .id("GatewayA_AFirstTool_123456")
                .name("GatewayA")
                .content("first content")
                .build();
        final var secondResult =
            ToolCallResult.builder()
                .id("GatewayA_AFirstTool_123456")
                .name("GatewayA")
                .content("second content")
                .build();

        assertThatThrownBy(() ->
                registry.transformToolCallResults(
                    AGENT_CONTEXT, List.of(firstResult, secondResult)))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageStartingWith("Duplicate key GatewayA_AFirstTool_123456");
      }

      private void testTransformToolCallResults(List<ToolCallResult> nonGatewayToolCallResults) {
        when(handlerA.transformToolCallResults(eq(AGENT_CONTEXT), anyList()))
            .thenAnswer(i -> {
              List<ToolCallResult> tc = i.getArgument(1);
              return tc.stream()
                  .map(toolCallResult -> {
                    assertThat(toolCallResult.id()).isNotNull();
                    if (toolCallResult.id().startsWith("GatewayA")) {
                      return ToolCallResult.builder()
                          .id(toolCallResult.id())
                          .name(toolCallResult.id().replace("_123456", ""))
                          .content(toolCallResult.content())
                          .build();
                    } else {
                      return toolCallResult;
                    }
                  })
                  .toList();
            });

        when(handlerB.transformToolCallResults(eq(AGENT_CONTEXT), anyList()))
            .thenAnswer(i -> {
              List<ToolCallResult> tc = i.getArgument(1);
              return tc.stream()
                  .map(toolCallResult -> {
                    assertThat(toolCallResult.id()).isNotNull();
                    if (toolCallResult.id().startsWith("GatewayB")) {
                      return ToolCallResult.builder()
                          .id(toolCallResult.id())
                          .name(toolCallResult.id().replace("_123456", ""))
                          .content(Map.of("contentB", toolCallResult.content()))
                          .build();
                    } else {
                      return toolCallResult;
                    }
                  })
                  .toList();
            });

        final var toolCallResults = new ArrayList<>(GATEWAY_TOOL_CALL_RESULTS);
        toolCallResults.addAll(nonGatewayToolCallResults);

        final var transformed = registry.transformToolCallResults(AGENT_CONTEXT, toolCallResults);

        final var expectedToolCallResults =
            new ArrayList<>(EXPECTED_TRANSFORMED_GATEWAY_TOOL_CALL_RESULTS);
        expectedToolCallResults.addAll(
            nonGatewayToolCallResults.stream()
                .map(r -> r.name() != null ? r.withElementId(r.name()) : r)
                .toList());

        assertThat(transformed).containsExactlyInAnyOrderElementsOf(expectedToolCallResults);
      }
    }

    @Nested
    class ResolveElementId {

      @Test
      void resolvesHandlerAndElementIdFromTheGatewayMetadata() {
        final var tool =
            new ToolDefinition("sandbox_exec", null, Map.of())
                .withMetadata(new GatewayToolMetadata("handlerB", "sandbox1").toToolMetadata());

        assertThat(registry.handlerForToolDefinition(tool)).containsSame(handlerB);
        assertThat(registry.isGatewayManaged(tool)).isTrue();
        assertThat(registry.elementIdOf(tool)).isEqualTo("sandbox1");
      }

      @Test
      void aToolWithoutGatewayMetadataIsNoGatewayToolWhateverItsNameAndNoHandlerIsAsked() {
        final var tool = new ToolDefinition("GW_myElement", null, Map.of());
        lenient()
            .when(handlerA.elementIdFromToolName("GW_myElement"))
            .thenReturn(Optional.of("myElement"));

        assertThat(registry.handlerForToolDefinition(tool)).isEmpty();
        assertThat(registry.isGatewayManaged(tool)).isFalse();
        assertThat(registry.elementIdOf(tool)).isEqualTo("GW_myElement");
        assertThat(registry.elementIdOfTool(List.of(tool), "GW_myElement"))
            .isEqualTo("GW_myElement");
        verify(handlerA, never()).elementIdFromToolName(any());
        verify(handlerB, never()).elementIdFromToolName(any());
      }

      @Test
      void aToolWhoseMetadataNamesAnUnregisteredGatewayIsNoGatewayTool() {
        final var tool =
            new ToolDefinition("sandbox_exec", null, Map.of())
                .withMetadata(new GatewayToolMetadata("unknown", "sandbox1").toToolMetadata());

        assertThat(registry.handlerForToolDefinition(tool)).isEmpty();
        assertThat(registry.isGatewayManaged(tool)).isFalse();
        assertThat(registry.elementIdOf(tool)).isEqualTo("sandbox_exec");
      }

      @Test
      void resultOfAGatewayToolGetsTheElementIdOfItsDefinitionInTheAgentContext() {
        final var context =
            AgentContext.empty()
                .withToolDefinitions(
                    List.of(
                        new ToolDefinition("sandbox_exec", null, Map.of())
                            .withMetadata(
                                new GatewayToolMetadata("handlerB", "sandbox1").toToolMetadata())));
        when(handlerA.transformToolCallResults(any(), anyList())).thenAnswer(i -> i.getArgument(1));
        when(handlerB.transformToolCallResults(any(), anyList())).thenAnswer(i -> i.getArgument(1));

        final var transformed =
            registry.transformToolCallResults(
                context,
                List.of(
                    ToolCallResult.builder().id("c1").name("sandbox_exec").content("out").build()));

        assertThat(transformed).extracting(ToolCallResult::elementId).containsExactly("sandbox1");
      }
    }

    @Nested
    class WithMissingGatewayMetadata {

      private static final ToolDefinition PROCESS_TOOL =
          new ToolDefinition("processTool", "A process tool", Map.of("type", "object"));
      private static final ToolDefinition STORED_A_TOOL =
          new ToolDefinition("GWA_elementA", "A tool of gateway A", Map.of("type", "object"));
      private static final ToolDefinition STORED_B_TOOL =
          new ToolDefinition("GWB_elementB", "A tool of gateway B", Map.of("type", "object"));

      @BeforeEach
      void claimTheNamesOfTheGateways() {
        lenient()
            .when(handlerA.elementIdFromToolName(any()))
            .thenAnswer(i ->
                i.getArgument(0, String.class).startsWith("GWA_")
                    ? Optional.of(i.getArgument(0, String.class).substring("GWA_".length()))
                    : Optional.empty());
        lenient()
            .when(handlerB.elementIdFromToolName(any()))
            .thenAnswer(i ->
                i.getArgument(0, String.class).startsWith("GWB_")
                    ? Optional.of(i.getArgument(0, String.class).substring("GWB_".length()))
                    : Optional.empty());
      }

      @Test
      void writesTheMetadataOfTheClaimingHandlerAndKeepsTheOrderAndEverythingElse() {
        final var stored = List.of(STORED_B_TOOL, PROCESS_TOOL, STORED_A_TOOL);

        final var upgraded =
            registry.withMissingGatewayMetadata(stored, Set.of("processTool"), false);

        assertThat(upgraded)
            .containsExactly(
                STORED_B_TOOL.withMetadata(
                    new GatewayToolMetadata("handlerB", "elementB").toToolMetadata()),
                PROCESS_TOOL,
                STORED_A_TOOL.withMetadata(
                    new GatewayToolMetadata("handlerA", "elementA").toToolMetadata()));
        // only the metadata changes, and the fingerprint of the configuration does not read it
        assertThat(upgraded)
            .extracting(tool -> tool.withMetadata(Map.of()))
            .containsExactlyElementsOf(stored);
      }

      @Test
      void aSecondRunChangesNothingAndAsksNoHandler() {
        final var stored = List.of(PROCESS_TOOL, STORED_A_TOOL);
        final var upgraded =
            registry.withMissingGatewayMetadata(stored, Set.of("processTool"), false);
        clearInvocations(handlerA, handlerB);

        final var again =
            registry.withMissingGatewayMetadata(upgraded, Set.of("processTool"), false);

        assertThat(again).isSameAs(upgraded);
        verify(handlerA, never()).elementIdFromToolName(any());
        verify(handlerB, never()).elementIdFromToolName(any());
      }

      @Test
      void definitionsThatAllHaveTheMetadataAskNoHandler() {
        final var stored =
            List.of(
                PROCESS_TOOL,
                STORED_A_TOOL.withMetadata(
                    new GatewayToolMetadata("handlerA", "elementA").toToolMetadata()));

        final var result =
            registry.withMissingGatewayMetadata(stored, Set.of("processTool"), false);

        assertThat(result).isSameAs(stored);
        verify(handlerA, never()).elementIdFromToolName(any());
        verify(handlerB, never()).elementIdFromToolName(any());
      }

      @Test
      void aToolOfTheProcessWhoseElementIdLooksLikeAGatewayToolNameStaysAProcessTool() {
        final var stored = List.of(STORED_A_TOOL);

        final var result =
            registry.withMissingGatewayMetadata(stored, Set.of("GWA_elementA"), false);

        assertThat(result).isSameAs(stored);
        assertThat(result.getFirst().gateway()).isEmpty();
        verify(handlerA, never()).elementIdFromToolName(any());
      }

      @Test
      void failsNamingTheToolWhenNoHandlerClaimsAStoredDefinitionWithoutMetadata() {
        final var stored =
            List.of(STORED_A_TOOL, new ToolDefinition("unclaimedTool", null, Map.of()));

        assertThatThrownBy(() -> registry.withMissingGatewayMetadata(stored, Set.of(), false))
            .isInstanceOfSatisfying(
                GatewayToolOwnerNotFoundException.class,
                e -> {
                  assertThat(e.getErrorCode()).isEqualTo("GATEWAY_TOOL_OWNER_NOT_FOUND");
                  assertThat(e.getMessage()).contains("unclaimedTool");
                });
      }

      @Test
      void
          whenTheProcessDefinitionChangedItUpgradesTheClaimedDefinitionsAndLeavesTheUnclaimedOne() {
        final var unclaimed = new ToolDefinition("unclaimedTool", null, Map.of());
        final var stored = List.of(STORED_A_TOOL, unclaimed);

        final var result = registry.withMissingGatewayMetadata(stored, Set.of(), true);

        assertThat(result)
            .containsExactly(
                STORED_A_TOOL.withMetadata(
                    new GatewayToolMetadata("handlerA", "elementA").toToolMetadata()),
                unclaimed);
      }

      @Test
      void whenTheProcessDefinitionChangedTwoClaimsStillFail() {
        lenient()
            .when(handlerB.elementIdFromToolName("GWA_elementA"))
            .thenReturn(Optional.of("other"));
        final var stored = List.of(STORED_A_TOOL);

        assertThatThrownBy(() -> registry.withMissingGatewayMetadata(stored, Set.of(), true))
            .isInstanceOf(GatewayToolOwnerNotFoundException.class);
      }

      @Test
      void failsNamingTheToolWhenTwoHandlersClaimAStoredDefinitionWithoutMetadata() {
        lenient()
            .when(handlerB.elementIdFromToolName("GWA_elementA"))
            .thenReturn(Optional.of("other"));
        final var stored = List.of(STORED_A_TOOL);

        assertThatThrownBy(() -> registry.withMissingGatewayMetadata(stored, Set.of(), false))
            .isInstanceOfSatisfying(
                GatewayToolOwnerNotFoundException.class,
                e -> {
                  assertThat(e.getErrorCode()).isEqualTo("GATEWAY_TOOL_OWNER_NOT_FOUND");
                  assertThat(e.getMessage()).contains("GWA_elementA");
                });
      }

      @Test
      void theDefaultOfTheHandlerClaimsNoName() {
        final var handler = mock(GatewayToolHandler.class, CALLS_REAL_METHODS);

        assertThat(handler.elementIdFromToolName("GWA_elementA")).isEmpty();
      }
    }
  }

  @Nested
  class ResolveUpdatedGatewayToolDefinitions {

    private static final AgentContext AGENT_CONTEXT = AgentContext.empty();

    @Mock private GatewayToolHandler handler1;
    @Mock private GatewayToolHandler handler2;

    private GatewayToolHandlerRegistry registry;

    @BeforeEach
    void setUp() {
      when(handler1.type()).thenReturn("type1");
      when(handler2.type()).thenReturn("type2");
      registry = new GatewayToolHandlerRegistryImpl(List.of(handler1, handler2));
    }

    @Test
    void returnsEmptyMap_whenNoChangesDetected() {
      var gatewayToolDefinitions =
          List.of(
              GatewayToolDefinition.builder()
                  .type("type1")
                  .name("gateway1")
                  .description("Gateway 1")
                  .build());

      when(handler1.resolveUpdatedGatewayToolDefinitions(AGENT_CONTEXT, gatewayToolDefinitions))
          .thenReturn(GatewayToolDefinitionUpdates.empty());
      when(handler2.resolveUpdatedGatewayToolDefinitions(AGENT_CONTEXT, gatewayToolDefinitions))
          .thenReturn(GatewayToolDefinitionUpdates.empty());

      var result =
          registry.resolveUpdatedGatewayToolDefinitions(AGENT_CONTEXT, gatewayToolDefinitions);

      assertThat(result).isEmpty();
    }

    @Test
    void returnsUpdatesFromSingleHandler() {
      var gatewayToolDefinitions =
          List.of(
              GatewayToolDefinition.builder()
                  .type("type1")
                  .name("gateway1")
                  .description("Gateway 1")
                  .build());

      final var handler1Updates = new GatewayToolDefinitionUpdates(List.of("gateway1"), List.of());
      when(handler1.resolveUpdatedGatewayToolDefinitions(AGENT_CONTEXT, gatewayToolDefinitions))
          .thenReturn(handler1Updates);
      when(handler2.resolveUpdatedGatewayToolDefinitions(AGENT_CONTEXT, gatewayToolDefinitions))
          .thenReturn(GatewayToolDefinitionUpdates.empty());

      var result =
          registry.resolveUpdatedGatewayToolDefinitions(AGENT_CONTEXT, gatewayToolDefinitions);

      assertThat(result).hasSize(1);
      assertThat(result).containsEntry("type1", handler1Updates);
    }

    @Test
    void aggregatesUpdatesFromMultipleHandlers() {
      var gatewayToolDefinitions =
          List.of(
              GatewayToolDefinition.builder()
                  .type("type1")
                  .name("gateway1")
                  .description("Gateway 1")
                  .build(),
              GatewayToolDefinition.builder()
                  .type("type2")
                  .name("gateway2")
                  .description("Gateway 2")
                  .build());

      final var handler1Updates = new GatewayToolDefinitionUpdates(List.of("gateway1"), List.of());
      final var handler2Updates =
          new GatewayToolDefinitionUpdates(List.of(), List.of("gateway-removed"));
      when(handler1.resolveUpdatedGatewayToolDefinitions(AGENT_CONTEXT, gatewayToolDefinitions))
          .thenReturn(handler1Updates);
      when(handler2.resolveUpdatedGatewayToolDefinitions(AGENT_CONTEXT, gatewayToolDefinitions))
          .thenReturn(handler2Updates);

      var result =
          registry.resolveUpdatedGatewayToolDefinitions(AGENT_CONTEXT, gatewayToolDefinitions);

      assertThat(result).hasSize(2);
      assertThat(result).containsEntry("type1", handler1Updates);
      assertThat(result).containsEntry("type2", handler2Updates);
    }

    @Test
    void excludesHandlersWithNoChanges() {
      var gatewayToolDefinitions =
          List.of(
              GatewayToolDefinition.builder()
                  .type("type1")
                  .name("gateway1")
                  .description("Gateway 1")
                  .build());

      final var handler1Updates = new GatewayToolDefinitionUpdates(List.of("gateway1"), List.of());
      when(handler1.resolveUpdatedGatewayToolDefinitions(AGENT_CONTEXT, gatewayToolDefinitions))
          .thenReturn(handler1Updates);
      when(handler2.resolveUpdatedGatewayToolDefinitions(AGENT_CONTEXT, gatewayToolDefinitions))
          .thenReturn(GatewayToolDefinitionUpdates.empty());

      var result =
          registry.resolveUpdatedGatewayToolDefinitions(AGENT_CONTEXT, gatewayToolDefinitions);

      assertThat(result).hasSize(1);
      assertThat(result).containsOnlyKeys("type1");
    }
  }
}
