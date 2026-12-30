/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.integration;

import static io.camunda.connector.agenticai.common.json.ObjectMapperConstants.STRING_OBJECT_MAP_TYPE_REFERENCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aTextPart;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aArtifact;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aMessage;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTask;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTaskStatus;
import io.camunda.connector.agenticai.aiagent.api.tool.DiscoveredGatewayTool;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolMetadata;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import java.io.IOException;
import java.io.InputStream;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class A2aGatewayToolHandlerTest {

  public static final String A2A_CLIENT_GATEWAY_TYPE = "a2aClient";
  private final ObjectMapper objectMapper = new ObjectMapper();
  private A2aGatewayToolHandler handler;

  @BeforeEach
  void setUp() {
    handler = new A2aGatewayToolHandler(objectMapper);
  }

  @Nested
  class TypeIdentification {

    @Test
    void returnsCorrectType() {
      assertThat(handler.type()).isEqualTo(A2A_CLIENT_GATEWAY_TYPE);
    }
  }

  @Nested
  class ElementIdFromToolName {

    @Test
    void claimsTheNameOfAnA2aToolAndReturnsItsElementId() {
      assertThat(handler.elementIdFromToolName("A2A_myElement")).contains("myElement");
    }

    @ParameterizedTest
    @ValueSource(strings = {"regular_tool", "A2A_", "MCP_myElement___myTool"})
    void claimsNoOtherName(String toolName) {
      assertThat(handler.elementIdFromToolName(toolName)).isEmpty();
    }
  }

  @Nested
  class AgentStartedBeforeTheGatewayMetadata {

    private final ToolDefinition storedTool =
        new ToolDefinition("A2A_a2a1", "A2A agent", Map.of("type", "object"));

    /**
     * The context as the agent holds it after it wrote the gateway metadata of the claimed tool.
     */
    private AgentContext upgradedContext() {
      final var elementId = handler.elementIdFromToolName(storedTool.name()).orElseThrow();
      return AgentContext.empty()
          .withToolDefinitions(
              List.of(
                  storedTool.withMetadata(
                      new GatewayToolMetadata(handler.type(), elementId).toToolMetadata())))
          .withProperty("a2aClient", Map.of("elementIds", List.of("a2a1")));
    }

    @Test
    void routesAToolCallOfTheStoredDefinitionToItsA2aClientElement() {
      var result =
          handler.transformToolCalls(
              upgradedContext(), List.of(new ToolCall("call1", "A2A_a2a1", Map.of("m", "hello"))));

      assertThat(result)
          .singleElement()
          .satisfies(toolCall -> {
            assertThat(toolCall.name()).isEqualTo("a2a1");
            assertThat(toolCall.arguments())
                .containsEntry("operation", "sendMessage")
                .containsEntry("params", Map.of("m", "hello"));
          });
    }

    @Test
    void mapsTheResultOfTheA2aClientElementBackToTheStoredToolName() {
      var a2aMessage =
          A2aMessage.builder()
              .role(A2aMessage.Role.AGENT)
              .messageId("message-1")
              .contextId("context-1")
              .contents(List.of(A2aTextPart.textPart("Agent response")))
              .build();

      var result =
          handler.transformToolCallResults(
              upgradedContext(),
              List.of(createToolCallResultWithContent("call1", "a2a1", a2aMessage)));

      assertThat(result)
          .singleElement()
          .satisfies(toolCallResult -> {
            assertThat(toolCallResult.name()).isEqualTo("A2A_a2a1");
            assertThat(toolCallResult.content()).isEqualTo(a2aMessage);
          });
    }
  }

  @Nested
  class UpgradeOfStoredState {

    @Test
    void turnsTheStoredClientIdsIntoTheStateAndNamesTheStoredKeyAsReplaced() {
      var storedContext = AgentContext.empty().withProperty("a2aClients", List.of("a2a1", "a2a2"));

      var upgrade = handler.upgradeStoredState(storedContext);

      assertThat(upgrade)
          .hasValueSatisfying(stateUpgrade -> {
            assertThat(stateUpgrade.state())
                .isEqualTo(Map.of("elementIds", List.of("a2a1", "a2a2")));
            assertThat(stateUpgrade.replacedKeys()).containsExactly("a2aClients");
          });
    }

    @Test
    void returnsEmpty_whenTheStoredContextHasNoClientIds() {
      var storedContext = AgentContext.empty().withProperty("other", "value");

      assertThat(handler.upgradeStoredState(storedContext)).isEmpty();
    }
  }

  @Nested
  class ToolDiscoveryInitiation {

    @Test
    void returnsEmptyResult_whenNoA2aGatewayToolDefinitions() {
      var agentContext = AgentContext.empty();
      var gatewayToolDefinitions =
          List.of(
              createGatewayToolDefinition("other", "tool1"),
              createGatewayToolDefinition("different", "tool2"));

      var result = handler.initiateToolDiscovery(agentContext, gatewayToolDefinitions);

      assertThat(result.state()).isNull();
      assertThat(result.toolDiscoveryToolCalls()).isEmpty();
    }

    @Test
    void createsDiscoveryToolCalls_whenA2aGatewayToolDefinitionsPresent() {
      var agentContext = AgentContext.empty();
      var gatewayToolDefinitions =
          List.of(
              createGatewayToolDefinition(A2A_CLIENT_GATEWAY_TYPE, "a2a1"),
              createGatewayToolDefinition(A2A_CLIENT_GATEWAY_TYPE, "a2a2"));

      var result = handler.initiateToolDiscovery(agentContext, gatewayToolDefinitions);

      assertThat(result.state()).isEqualTo(Map.of("elementIds", List.of("a2a1", "a2a2")));
      assertThat(result.toolDiscoveryToolCalls()).hasSize(2);
      assertThat(result.toolDiscoveryToolCalls())
          .satisfiesExactly(
              toolCall -> {
                assertThat(toolCall.id()).isEqualTo("A2A_fetchAgentCard_a2a1");
                assertThat(toolCall.name()).isEqualTo("a2a1");
                assertThat(toolCall.arguments())
                    .containsExactly(Map.entry("operation", "fetchAgentCard"));
              },
              toolCall -> {
                assertThat(toolCall.id()).isEqualTo("A2A_fetchAgentCard_a2a2");
                assertThat(toolCall.name()).isEqualTo("a2a2");
                assertThat(toolCall.arguments())
                    .containsExactly(Map.entry("operation", "fetchAgentCard"));
              });
    }

    @Test
    void filtersA2aGatewayTools_whenMixedGatewayToolDefinitions() {
      var agentContext = AgentContext.empty();
      var gatewayToolDefinitions =
          List.of(
              createGatewayToolDefinition(A2A_CLIENT_GATEWAY_TYPE, "a2a1"),
              createGatewayToolDefinition("other", "other1"),
              createGatewayToolDefinition(A2A_CLIENT_GATEWAY_TYPE, "a2a2"));

      var result = handler.initiateToolDiscovery(agentContext, gatewayToolDefinitions);

      assertThat(result.state()).isEqualTo(Map.of("elementIds", List.of("a2a1", "a2a2")));
      assertThat(result.toolDiscoveryToolCalls()).hasSize(2);
    }
  }

  @Nested
  class AllToolDiscoveryResultsPresent {

    @Test
    void returnsTrue_whenAllA2aClientToolDiscoveryResultsPresent() {
      var agentContext =
          AgentContext.empty()
              .withProperty("a2aClient", Map.of("elementIds", List.of("a2a1", "a2a2")));
      var toolCallResults =
          List.of(
              ToolCallResult.builder()
                  .id("A2A_fetchAgentCard_a2a1")
                  .name("a2a1")
                  .content("result1")
                  .build(),
              ToolCallResult.builder()
                  .id("A2A_fetchAgentCard_a2a2")
                  .name("a2a2")
                  .content("result2")
                  .build());

      assertThat(handler.allToolDiscoveryResultsPresent(agentContext, toolCallResults)).isTrue();
    }

    @Test
    void returnsFalse_whenSomeA2aClientToolDiscoveryResultsMissing() {
      var agentContext =
          AgentContext.empty()
              .withProperty("a2aClient", Map.of("elementIds", List.of("a2a1", "a2a2")));
      var toolCallResults =
          List.of(
              ToolCallResult.builder()
                  .id("A2A_fetchAgentCard_a2a1")
                  .name("a2a1")
                  .content("result1")
                  .build());

      assertThat(handler.allToolDiscoveryResultsPresent(agentContext, toolCallResults)).isFalse();
    }

    @Test
    void returnsFalse_whenNoToolCallResultsProvided() {
      var agentContext =
          AgentContext.empty()
              .withProperty("a2aClient", Map.of("elementIds", List.of("a2a1", "a2a2")));
      var toolCallResults = List.<ToolCallResult>of();

      assertThat(handler.allToolDiscoveryResultsPresent(agentContext, toolCallResults)).isFalse();
    }

    @Test
    void returnsTrue_whenNoA2aClientsConfigured() {
      var agentContext = AgentContext.empty();
      var toolCallResults = List.<ToolCallResult>of();

      assertThat(handler.allToolDiscoveryResultsPresent(agentContext, toolCallResults)).isTrue();
    }

    @Test
    void readsOnlyTheEntryUnderTheTypeOfTheHandler() {
      var agentContext = AgentContext.empty().withProperty("a2aClients", List.of("a2a1"));

      assertThat(handler.allToolDiscoveryResultsPresent(agentContext, List.of())).isTrue();
    }

    @Test
    void returnsTrue_whenEmptyA2aClientsList() {
      var agentContext =
          AgentContext.empty().withProperty("a2aClient", Map.of("elementIds", List.of()));
      var toolCallResults = List.<ToolCallResult>of();

      assertThat(handler.allToolDiscoveryResultsPresent(agentContext, toolCallResults)).isTrue();
    }

    @Test
    void ignoresNonDiscoveryToolCallResults() {
      var agentContext =
          AgentContext.empty().withProperty("a2aClient", Map.of("elementIds", List.of("a2a1")));
      var toolCallResults =
          List.of(
              ToolCallResult.builder()
                  .id("A2A_fetchAgentCard_a2a1")
                  .name("a2a1")
                  .content("result1")
                  .build(),
              ToolCallResult.builder()
                  .id("regular_tool_call")
                  .name("regular_tool")
                  .content("result")
                  .build());

      assertThat(handler.allToolDiscoveryResultsPresent(agentContext, toolCallResults)).isTrue();
    }
  }

  @Nested
  class ToolDiscoveryResultHandling {

    @ParameterizedTest
    @MethodSource("toolDiscoveryResultScenarios")
    void handlesToolDiscoveryResult_correctly(String toolCallId, boolean expected) {
      var toolCallResult =
          ToolCallResult.builder().id(toolCallId).name("a2a1").content("result").build();

      assertThat(handler.handlesToolDiscoveryResult(toolCallResult)).isEqualTo(expected);
    }

    @Test
    void returnsFalse_whenToolCallResultIdIsBlank() {
      var toolCallResult = ToolCallResult.builder().id("").name("a2a1").content("result").build();

      assertThat(handler.handlesToolDiscoveryResult(toolCallResult)).isFalse();
    }

    @Test
    void convertsA2aDiscoveryResults_toToolDefinitions() {
      var agentContext = AgentContext.empty();
      Map<String, Object> content = Map.of("title", "Agent 1", "version", 1);
      var toolDiscoveryResults =
          List.of(createToolCallResultWithContent("A2A_fetchAgentCard_a2a1", "a2a1", content));

      var result = handler.handleToolDiscoveryResults(agentContext, toolDiscoveryResults);

      assertThat(result).hasSize(1);
      assertThat(result)
          .extracting(DiscoveredGatewayTool::definition)
          .satisfiesExactly(toolDefinition -> {
            assertThat(toolDefinition.name()).isEqualTo("A2A_a2a1");
            // description contains JSON string of the map; parse and compare
            assertThat(toolDefinition.description()).isNotNull();
            var parsed = readDescriptionAsMap(toolDefinition.description());
            assertThat(parsed).isEqualTo(content);
            assertThat(toolDefinition.inputSchema())
                .satisfies(schema -> {
                  assertThat(schema).containsOnlyKeys("type", "properties", "required");
                  assertThat(schema).containsEntry("required", List.of("text"));
                  //noinspection unchecked
                  assertThat((Map<String, Object>) schema.get("properties"))
                      .containsOnlyKeys("text", "contextId", "taskId", "referenceTaskIds");
                });
          });
    }

    @Test
    void returnsTheElementIdOfEachToolAndNoGatewayMetadata() {
      var toolDiscoveryResults =
          List.of(
              createToolCallResultWithContent(
                  "A2A_fetchAgentCard_a2a1", "a2a1", Map.of("title", "Desc 1")));

      var result = handler.handleToolDiscoveryResults(AgentContext.empty(), toolDiscoveryResults);

      assertThat(result).extracting(DiscoveredGatewayTool::elementId).containsExactly("a2a1");
      assertThat(result)
          .extracting(tool -> tool.definition().gateway())
          .containsExactly(Optional.empty());
    }

    @Test
    void handlesMultipleDiscoveryResults() {
      Map<String, Object> content1 = Map.of("title", "Desc 1");
      Map<String, Object> content2 = Map.of("title", "Desc 2");
      var agentContext = AgentContext.empty();
      var toolDiscoveryResults =
          List.of(
              createToolCallResultWithContent("A2A_fetchAgentCard_a2a1", "a2a1", content1),
              createToolCallResultWithContent("A2A_fetchAgentCard_a2a2", "a2a2", content2));

      var result = handler.handleToolDiscoveryResults(agentContext, toolDiscoveryResults);

      assertThat(result).hasSize(2);
      assertThat(result)
          .extracting(DiscoveredGatewayTool::definition)
          .satisfiesExactly(
              td -> {
                assertThat(td.name()).isEqualTo("A2A_a2a1");
                assertThat(td.description()).isNotNull();
                var parsed = readDescriptionAsMap(td.description());
                assertThat(parsed).isEqualTo(content1);
              },
              td -> {
                assertThat(td.name()).isEqualTo("A2A_a2a2");
                assertThat(td.description()).isNotNull();
                var parsed = readDescriptionAsMap(td.description());
                assertThat(parsed).isEqualTo(content2);
              });
    }

    static Stream<Arguments> toolDiscoveryResultScenarios() {
      return Stream.of(
          arguments("A2A_fetchAgentCard_a2a1", true),
          arguments("A2A_fetchAgentCard_client", true),
          arguments("A2A_fetchAgentCard_client_1", true),
          arguments("regular_tool_call", false),
          arguments("A2A_different_prefix", false),
          arguments(null, false));
    }

    @Test
    void throwsException_whenDiscoveryResultContentIsNull() {
      var agentContext = AgentContext.empty();
      var toolDiscoveryResults =
          List.of(ToolCallResult.builder().id("A2A_fetchAgentCard_a2a1").name("a2a1").build());

      assertThatThrownBy(
              () -> handler.handleToolDiscoveryResults(agentContext, toolDiscoveryResults))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("Tool call result content for A2A client tool discovery is null.");
    }

    @Test
    void throwsException_whenDiscoveryResultContentIsNotAMap() {
      var agentContext = AgentContext.empty();
      var toolDiscoveryResults =
          List.of(createToolCallResultWithContent("A2A_fetchAgentCard_a2a1", "a2a1", "not a map"));

      assertThatThrownBy(
              () -> handler.handleToolDiscoveryResults(agentContext, toolDiscoveryResults))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("Tool call result content for A2A client tool discovery is not a map.");
    }

    @Test
    void throwsRuntimeException_whenJsonSerializationFails() throws Exception {
      ObjectMapper mockMapper = mock(ObjectMapper.class);
      // Mock successful loading of schema
      when(mockMapper.readValue(any(InputStream.class), any(TypeReference.class)))
          .thenReturn(Map.of("type", "object"));
      // But fail when serializing agent card
      when(mockMapper.writeValueAsString(any()))
          .thenThrow(new JsonProcessingException("Serialization failed") {});

      var handler = new A2aGatewayToolHandler(mockMapper);
      var agentContext = AgentContext.empty();
      Map<String, Object> content = Map.of("title", "Agent 1");
      var toolDiscoveryResults =
          List.of(createToolCallResultWithContent("A2A_fetchAgentCard_a2a1", "a2a1", content));

      assertThatThrownBy(
              () -> handler.handleToolDiscoveryResults(agentContext, toolDiscoveryResults))
          .isInstanceOf(RuntimeException.class)
          .hasMessageContaining("Failed to serialize A2A client tool description");
    }
  }

  @Nested
  class ToolCallTransformation {

    private ToolDefinition tool(String name) {
      return new ToolDefinition(name, null, Map.of("type", "object"));
    }

    @Test
    void transformsA2aToolCalls_toA2aClientOperations() {
      var agentContext =
          AgentContext.empty()
              .withToolDefinitions(
                  List.of(
                      tool("A2A_a2a1")
                          .withMetadata(
                              new GatewayToolMetadata(A2A_CLIENT_GATEWAY_TYPE, "a2a1")
                                  .toToolMetadata()),
                      tool("regular_tool")));
      var toolCalls =
          List.of(
              new ToolCall("call1", "A2A_a2a1", Map.of("message", "hello")),
              new ToolCall("call2", "regular_tool", Map.of("arg", "value")));

      var result = handler.transformToolCalls(agentContext, toolCalls);

      assertThat(result).hasSize(2);
      assertThat(result)
          .satisfiesExactly(
              toolCall -> {
                assertThat(toolCall.id()).isEqualTo("call1");
                assertThat(toolCall.name()).isEqualTo("a2a1");
                assertThat(toolCall.arguments()).containsKeys("operation", "params");
                assertThat(toolCall.arguments().get("operation")).isEqualTo("sendMessage");
                assertThat(toolCall.arguments().get("params"))
                    .isEqualTo(Map.of("message", "hello"));
              },
              toolCall -> {
                assertThat(toolCall.id()).isEqualTo("call2");
                assertThat(toolCall.name()).isEqualTo("regular_tool");
                assertThat(toolCall.arguments()).containsEntry("arg", "value");
              });
    }

    @Test
    void doesNotTransform_aToolOfTheProcessThatIsNamedLikeAnA2aTool() {
      var agentContext = AgentContext.empty().withToolDefinitions(List.of(tool("A2A_a2a1")));
      var toolCalls = List.of(new ToolCall("call1", "A2A_a2a1", Map.of("message", "hello")));

      var result = handler.transformToolCalls(agentContext, toolCalls);

      assertThat(result).isEqualTo(toolCalls);
    }

    @Test
    void doesNotTransform_aToolOfAnotherGateway() {
      var agentContext =
          AgentContext.empty()
              .withToolDefinitions(
                  List.of(
                      tool("A2A_a2a1")
                          .withMetadata(
                              new GatewayToolMetadata("otherGateway", "a2a1").toToolMetadata())));
      var toolCalls = List.of(new ToolCall("call1", "A2A_a2a1", Map.of("message", "hello")));

      var result = handler.transformToolCalls(agentContext, toolCalls);

      assertThat(result).isEqualTo(toolCalls);
    }

    @Test
    void doesNotTransform_nonA2aToolCalls() {
      var agentContext = AgentContext.empty();
      var toolCalls =
          List.of(
              new ToolCall("call1", "regular_tool1", Map.of("arg1", "value1")),
              new ToolCall("call2", "regular_tool2", Map.of("arg2", "value2")));

      var result = handler.transformToolCalls(agentContext, toolCalls);

      assertThat(result).isEqualTo(toolCalls);
    }
  }

  @Nested
  class ToolCallResultTransformation {

    @Test
    void transformsA2aClientResults_toA2aToolCallResults() {
      var agentContext =
          AgentContext.empty()
              .withProperty("a2aClient", Map.of("elementIds", List.of("a2a1", "a2a2")));
      List<A2aArtifact> artifacts =
          List.of(
              A2aArtifact.builder()
                  .artifactId("artifact-1")
                  .contents(List.of(A2aTextPart.textPart("Agent response as task")))
                  .build());
      var a2aTask =
          A2aTask.builder()
              .id("task-1")
              .status(A2aTaskStatus.builder().state(A2aTaskStatus.TaskState.COMPLETED).build())
              .contextId("context-1")
              .artifacts(artifacts)
              .build();
      var a2aMessage =
          A2aMessage.builder()
              .role(A2aMessage.Role.AGENT)
              .messageId("message-1")
              .contextId("context-1")
              .contents(List.of(A2aTextPart.textPart("Agent response as message")))
              .build();
      var toolCallResults =
          List.of(
              createToolCallResultWithContent("call1", "a2a1", a2aTask),
              createToolCallResultWithContent("call2", "a2a2", a2aMessage),
              createToolCallResult("call3", "regular_tool"));

      var result = handler.transformToolCallResults(agentContext, toolCallResults);

      assertThat(result)
          .satisfiesExactly(
              toolCallResult -> {
                assertThat(toolCallResult.id()).isEqualTo("call1");
                assertThat(toolCallResult.name()).isEqualTo("A2A_a2a1");
                assertThat(toolCallResult.content()).isInstanceOf(A2aTask.class);
                assertThat(toolCallResult.content()).isEqualTo(a2aTask);
              },
              toolCallResult -> {
                assertThat(toolCallResult.id()).isEqualTo("call2");
                assertThat(toolCallResult.name()).isEqualTo("A2A_a2a2");
                assertThat(toolCallResult.content()).isInstanceOf(A2aMessage.class);
                assertThat(toolCallResult.content()).isEqualTo(a2aMessage);
              },
              toolCallResult -> {
                assertThat(toolCallResult.id()).isEqualTo("call3");
                assertThat(toolCallResult.name()).isEqualTo("regular_tool");
              });
    }

    @Test
    void keepsCompletedAtPropertiesAndElementIdOfTheInputResult() {
      var agentContext =
          AgentContext.empty().withProperty("a2aClient", Map.of("elementIds", List.of("a2a1")));
      var a2aMessage =
          A2aMessage.builder()
              .role(A2aMessage.Role.AGENT)
              .messageId("message-1")
              .contextId("context-1")
              .contents(List.of(A2aTextPart.textPart("Agent response as message")))
              .build();
      var completedAt = OffsetDateTime.parse("2026-07-02T10:00:00Z");
      var toolCallResult =
          ToolCallResult.builder()
              .id("call1")
              .name("a2a1")
              .elementId("a2a1Element")
              .content(a2aMessage)
              .completedAt(completedAt)
              .properties(Map.of("custom", "value"))
              .build();

      var result = handler.transformToolCallResults(agentContext, List.of(toolCallResult));

      assertThat(result)
          .containsExactly(
              ToolCallResult.builder()
                  .id("call1")
                  .name("A2A_a2a1")
                  .elementId("a2a1Element")
                  .content(a2aMessage)
                  .completedAt(completedAt)
                  .properties(Map.of("custom", "value"))
                  .build());
    }

    @Test
    void preservesOriginalResult_whenNotA2aClient() {
      var agentContext =
          AgentContext.empty().withProperty("a2aClient", Map.of("elementIds", List.of("a2a1")));
      var toolCallResults = List.of(createToolCallResult("call1", "other_tool"));

      var result = handler.transformToolCallResults(agentContext, toolCallResults);

      assertThat(result).isEqualTo(toolCallResults);
    }

    @Test
    void handlesEmptyA2aClientsList() {
      var agentContext = AgentContext.empty();
      var toolCallResults = List.of(createToolCallResult("call1", "a2a1"));

      var result = handler.transformToolCallResults(agentContext, toolCallResults);

      assertThat(result).isEqualTo(toolCallResults);
    }

    @Test
    void convertsRawMapContentIntoTypedA2aSendMessageResult() {
      var agentContext =
          AgentContext.empty().withProperty("a2aClient", Map.of("elementIds", List.of("a2a1")));

      // simulate raw content as it arrives from the engine: a Map tree
      var rawContent =
          Map.of(
              "kind",
              "message",
              "role",
              "agent",
              "messageId",
              "msg-1",
              "contextId",
              "ctx-1",
              "contents",
              List.of(Map.of("type", "text", "text", "Agent reply")));
      var toolCallResults = List.of(createToolCallResultWithContent("call1", "a2a1", rawContent));

      var result = handler.transformToolCallResults(agentContext, toolCallResults);

      assertThat(result).hasSize(1);
      assertThat(result.getFirst().name()).isEqualTo("A2A_a2a1");
      assertThat(result.getFirst().content())
          .isInstanceOfSatisfying(
              A2aMessage.class,
              message -> {
                assertThat(message.role()).isEqualTo(A2aMessage.Role.AGENT);
                assertThat(message.contents()).containsExactly(A2aTextPart.textPart("Agent reply"));
              });
    }
  }

  @SuppressWarnings("unchecked")
  @Nested
  class ResourceLoading {

    @Test
    void shouldThrowIllegalStateExceptionWhenResourceLoadingFails() throws IOException {
      ObjectMapper mockMapper = mock(ObjectMapper.class);
      when(mockMapper.readValue(any(InputStream.class), any(TypeReference.class)))
          .thenThrow(new IOException("Simulated resource loading failure"));

      assertThatThrownBy(() -> new A2aGatewayToolHandler(mockMapper))
          .isInstanceOf(IllegalStateException.class)
          .hasCauseInstanceOf(IOException.class)
          .cause()
          .hasMessageContaining("Simulated resource loading failure");
    }

    @Test
    void shouldThrowIllegalStateExceptionWhenJsonIsInvalid() throws IOException {
      ObjectMapper mockMapper = mock(ObjectMapper.class);
      when(mockMapper.readValue(any(InputStream.class), any(TypeReference.class)))
          .thenThrow(new JsonParseException(null, "Invalid JSON"));

      assertThatThrownBy(() -> new A2aGatewayToolHandler(mockMapper))
          .isInstanceOf(IllegalStateException.class)
          .hasCauseInstanceOf(JsonParseException.class)
          .cause()
          .hasMessageContaining("Invalid JSON");
    }
  }

  private GatewayToolDefinition createGatewayToolDefinition(String type, String name) {
    return GatewayToolDefinition.builder()
        .type(type)
        .name(name)
        .description("Description for " + name)
        .properties(Map.of())
        .build();
  }

  private ToolCallResult createToolCallResult(String id, String name) {
    return ToolCallResult.builder().id(id).name(name).content("result content").build();
  }

  private ToolCallResult createToolCallResultWithContent(String id, String name, Object content) {
    return ToolCallResult.builder().id(id).name(name).content(content).build();
  }

  private Map<String, Object> readDescriptionAsMap(String description) {
    try {
      assertThat(description).startsWith("This tool allows interaction");
      final var startOfJson = description.indexOf("\n") + 1;
      final var descriptionJson = description.substring(startOfJson).trim();
      return objectMapper.readValue(descriptionJson, STRING_OBJECT_MAP_TYPE_REFERENCE);
    } catch (Exception e) {
      throw new RuntimeException("Failed to parse tool description JSON", e);
    }
  }

  @Nested
  class ResolveUpdatedGatewayToolDefinitions {

    @Test
    void returnsEmptyUpdates_whenNoChanges() {
      var agentContext =
          AgentContext.empty()
              .withProperty("a2aClient", Map.of("elementIds", List.of("a2a1", "a2a2")));
      var gatewayToolDefinitions =
          List.of(
              createGatewayToolDefinition(A2A_CLIENT_GATEWAY_TYPE, "a2a1"),
              createGatewayToolDefinition(A2A_CLIENT_GATEWAY_TYPE, "a2a2"));

      var result =
          handler.resolveUpdatedGatewayToolDefinitions(agentContext, gatewayToolDefinitions);

      assertThat(result.added()).isEmpty();
      assertThat(result.removed()).isEmpty();
    }

    @Test
    void detectsAddedA2aClients() {
      var agentContext =
          AgentContext.empty().withProperty("a2aClient", Map.of("elementIds", List.of("a2a1")));
      var gatewayToolDefinitions =
          List.of(
              createGatewayToolDefinition(A2A_CLIENT_GATEWAY_TYPE, "a2a1"),
              createGatewayToolDefinition(A2A_CLIENT_GATEWAY_TYPE, "a2a2"),
              createGatewayToolDefinition(A2A_CLIENT_GATEWAY_TYPE, "a2a3"));

      var result =
          handler.resolveUpdatedGatewayToolDefinitions(agentContext, gatewayToolDefinitions);

      assertThat(result.added()).containsExactly("a2a2", "a2a3");
      assertThat(result.removed()).isEmpty();
    }

    @Test
    void detectsRemovedA2aClients() {
      var agentContext =
          AgentContext.empty()
              .withProperty("a2aClient", Map.of("elementIds", List.of("a2a1", "a2a2", "a2a3")));
      var gatewayToolDefinitions =
          List.of(createGatewayToolDefinition(A2A_CLIENT_GATEWAY_TYPE, "a2a1"));

      var result =
          handler.resolveUpdatedGatewayToolDefinitions(agentContext, gatewayToolDefinitions);

      assertThat(result.added()).isEmpty();
      assertThat(result.removed()).containsExactly("a2a2", "a2a3");
    }

    @Test
    void detectsBothAddedAndRemovedA2aClients() {
      var agentContext =
          AgentContext.empty()
              .withProperty("a2aClient", Map.of("elementIds", List.of("a2a1", "a2a2")));
      var gatewayToolDefinitions =
          List.of(
              createGatewayToolDefinition(A2A_CLIENT_GATEWAY_TYPE, "a2a2"),
              createGatewayToolDefinition(A2A_CLIENT_GATEWAY_TYPE, "a2a3"));

      var result =
          handler.resolveUpdatedGatewayToolDefinitions(agentContext, gatewayToolDefinitions);

      assertThat(result.added()).containsExactly("a2a3");
      assertThat(result.removed()).containsExactly("a2a1");
    }

    @Test
    void ignoresNonA2aGatewayToolDefinitions() {
      var agentContext =
          AgentContext.empty().withProperty("a2aClient", Map.of("elementIds", List.of("a2a1")));
      var gatewayToolDefinitions =
          List.of(
              createGatewayToolDefinition(A2A_CLIENT_GATEWAY_TYPE, "a2a1"),
              createGatewayToolDefinition("other", "other1"),
              createGatewayToolDefinition("mcpClient", "mcp1"));

      var result =
          handler.resolveUpdatedGatewayToolDefinitions(agentContext, gatewayToolDefinitions);

      assertThat(result.added()).isEmpty();
      assertThat(result.removed()).isEmpty();
    }

    @Test
    void handlesEmptyExistingClients() {
      var agentContext = AgentContext.empty();
      var gatewayToolDefinitions =
          List.of(
              createGatewayToolDefinition(A2A_CLIENT_GATEWAY_TYPE, "a2a1"),
              createGatewayToolDefinition(A2A_CLIENT_GATEWAY_TYPE, "a2a2"));

      var result =
          handler.resolveUpdatedGatewayToolDefinitions(agentContext, gatewayToolDefinitions);

      assertThat(result.added()).containsExactly("a2a1", "a2a2");
      assertThat(result.removed()).isEmpty();
    }

    @Test
    void handlesEmptyNewGatewayToolDefinitions() {
      var agentContext =
          AgentContext.empty()
              .withProperty("a2aClient", Map.of("elementIds", List.of("a2a1", "a2a2")));
      var gatewayToolDefinitions = List.<GatewayToolDefinition>of();

      var result =
          handler.resolveUpdatedGatewayToolDefinitions(agentContext, gatewayToolDefinitions);

      assertThat(result.added()).isEmpty();
      assertThat(result.removed()).containsExactly("a2a1", "a2a2");
    }
  }
}
