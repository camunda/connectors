/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.integration;

import static io.camunda.connector.agenticai.a2a.client.common.A2aConstants.A2A_GATEWAY_TYPE;
import static io.camunda.connector.agenticai.a2a.client.common.A2aConstants.PROPERTY_A2A_CLIENTS;
import static io.camunda.connector.agenticai.common.json.ObjectMapperConstants.STRING_OBJECT_MAP_TYPE_REFERENCE;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aSendMessageResult;
import io.camunda.connector.agenticai.a2a.client.outbound.model.A2aStandaloneOperationConfiguration;
import io.camunda.connector.agenticai.a2a.client.outbound.model.A2aStandaloneOperationConfiguration.FetchAgentCardOperationConfiguration;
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
import io.camunda.connector.agenticai.common.util.CollectionUtils;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;

public class A2aGatewayToolHandler implements GatewayToolHandler {

  private static final Logger LOGGER = LoggerFactory.getLogger(A2aGatewayToolHandler.class);

  public static final String A2A_PREFIX = "A2A_";

  /** The key of the A2A state entry that holds the ids of the client elements. */
  public static final String STATE_ELEMENT_IDS = "elementIds";

  private static final String A2A_TOOLS_DISCOVERY_PREFIX = A2A_PREFIX + "fetchAgentCard_";
  private static final String TOOL_INPUT_JSON_SCHEMA_RESOURCE = "a2a/tool-input-schema.json";

  private final ObjectMapper objectMapper;
  private final Map<String, Object> toolInputSchema;

  public A2aGatewayToolHandler(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
    this.toolInputSchema = loadToolInputSchema();
  }

  @Override
  public String type() {
    return A2A_GATEWAY_TYPE;
  }

  /** Agents started before 8.11 named an A2A tool {@code A2A_<element id>}. */
  @Override
  public Optional<String> elementIdFromToolName(String toolName) {
    return A2aToolCallIdentifier.isA2aToolCallIdentifier(toolName)
        ? Optional.of(A2aToolCallIdentifier.fromToolCallName(toolName).elementId())
        : Optional.empty();
  }

  @Override
  public GatewayToolDiscoveryInitiationResult initiateToolDiscovery(
      AgentContext agentContext, List<GatewayToolDefinition> gatewayToolDefinitions) {
    final var a2aGatewayToolDefinitions = extractA2aGatewayToolDefinitions(gatewayToolDefinitions);

    // nothing to discover
    if (a2aGatewayToolDefinitions.isEmpty()) {
      return new GatewayToolDiscoveryInitiationResult(null, List.of());
    }

    Map<String, Object> fetchAgentCardOperation =
        Map.of("operation", FetchAgentCardOperationConfiguration.FETCH_AGENT_CARD_ID);
    List<ToolCall> discoveryToolCalls =
        a2aGatewayToolDefinitions.stream()
            .map(gatewayToolDefinition ->
                new ToolCall(
                    A2A_TOOLS_DISCOVERY_PREFIX + gatewayToolDefinition.name(),
                    gatewayToolDefinition.name(),
                    fetchAgentCardOperation))
            .toList();

    final var state =
        Map.<String, Object>of(
            STATE_ELEMENT_IDS,
            a2aGatewayToolDefinitions.stream().map(GatewayToolDefinition::name).toList());
    return new GatewayToolDiscoveryInitiationResult(state, discoveryToolCalls);
  }

  /** Agents started before 8.11 stored the ids of the client elements under {@code a2aClients}. */
  @Override
  public Optional<StoredStateUpgrade> upgradeStoredState(AgentContext agentContext) {
    return Optional.ofNullable(agentContext.properties().get(PROPERTY_A2A_CLIENTS))
        .map(elementIds ->
            new StoredStateUpgrade(
                Map.of(STATE_ELEMENT_IDS, elementIds), Set.of(PROPERTY_A2A_CLIENTS)));
  }

  @Override
  public GatewayToolDefinitionUpdates resolveUpdatedGatewayToolDefinitions(
      AgentContext agentContext, List<GatewayToolDefinition> gatewayToolDefinitions) {
    final var a2aClientIds = getA2aClientIds(agentContext);
    final var a2aGatewayToolDefinitionIds =
        extractA2aGatewayToolDefinitions(gatewayToolDefinitions).stream()
            .map(GatewayToolDefinition::name)
            .toList();

    return CollectionUtils.computeListItemChanges(
        a2aClientIds, a2aGatewayToolDefinitionIds, GatewayToolDefinitionUpdates::new);
  }

  @Override
  public boolean allToolDiscoveryResultsPresent(
      AgentContext agentContext, List<ToolCallResult> toolCallResults) {
    final var a2aClientIds = getA2aClientIds(agentContext);
    if (a2aClientIds.isEmpty()) {
      return true;
    }

    final var toolCallResultIds =
        toolCallResults.stream().map(ToolCallResult::id).collect(Collectors.toSet());
    final var missingToolDiscoveryResults =
        a2aClientIds.stream()
            .filter(clientId -> !toolCallResultIds.contains(A2A_TOOLS_DISCOVERY_PREFIX + clientId))
            .toList();

    if (!missingToolDiscoveryResults.isEmpty()) {
      LOGGER.debug(
          "Missing A2A client tool discovery results for clients: {}", missingToolDiscoveryResults);
      return false;
    }

    return true;
  }

  @Override
  public boolean handlesToolDiscoveryResult(ToolCallResult toolCallResult) {
    if (StringUtils.isBlank(toolCallResult.id())) {
      return false;
    }

    return toolCallResult.id().startsWith(A2A_TOOLS_DISCOVERY_PREFIX);
  }

  @Override
  public List<DiscoveredGatewayTool> handleToolDiscoveryResults(
      AgentContext agentContext, List<ToolCallResult> toolDiscoveryResults) {

    return toolDiscoveryResults.stream().map(this::toolDefinitionsFromDiscoveryResult).toList();
  }

  private DiscoveredGatewayTool toolDefinitionsFromDiscoveryResult(ToolCallResult toolCallResult) {
    if (toolCallResult.content() == null) {
      throw new IllegalArgumentException(
          "Tool call result content for A2A client tool discovery is null.");
    }

    if (!(toolCallResult.content() instanceof Map<?, ?>)) {
      throw new IllegalArgumentException(
          "Tool call result content for A2A client tool discovery is not a map.");
    }

    final var elementId =
        Objects.requireNonNull(toolCallResult.name(), "Tool call result name is required");
    return new DiscoveredGatewayTool(
        elementId,
        ToolDefinition.builder()
            .name(new A2aToolCallIdentifier(elementId).fullyQualifiedName())
            .description(createToolDefinitionDescription(toolCallResult))
            .inputSchema(toolInputSchema)
            .build());
  }

  /**
   * Transforms the calls of the tools that this gateway defines to route to the A2A client activity
   * named in the gateway metadata of the tool definition.
   */
  @Override
  public List<ToolCall> transformToolCalls(AgentContext agentContext, List<ToolCall> toolCalls) {
    return toolCalls.stream()
        .map(toolCall -> {
          final var elementId = elementIdOfA2aTool(agentContext, toolCall.name());
          if (elementId.isPresent()) {
            return new ToolCall(
                toolCall.id(),
                elementId.get(),
                Map.of(
                    "operation",
                    A2aStandaloneOperationConfiguration.SendMessageOperationConfiguration
                        .SEND_MESSAGE_ID,
                    "params",
                    toolCall.arguments()));
          }

          return toolCall;
        })
        .toList();
  }

  private Optional<String> elementIdOfA2aTool(AgentContext agentContext, String toolName) {
    return agentContext
        .toolDefinition(toolName)
        .flatMap(ToolDefinition::gateway)
        .filter(gateway -> A2A_GATEWAY_TYPE.equals(gateway.type()))
        .map(GatewayToolMetadata::elementId);
  }

  @Override
  public List<ToolCallResult> transformToolCallResults(
      AgentContext agentContext, List<ToolCallResult> toolCallResults) {

    final var a2aClientIds = getA2aClientIds(agentContext);
    return toolCallResults.stream()
        .map(toolCallResult -> {
          if (!a2aClientIds.contains(toolCallResult.name())) {
            return toolCallResult;
          }

          return toolCallResultFromA2aSendMessage(toolCallResult);
        })
        .toList();
  }

  private List<GatewayToolDefinition> extractA2aGatewayToolDefinitions(
      List<GatewayToolDefinition> gatewayToolDefinitions) {
    return gatewayToolDefinitions.stream()
        .filter(gatewayToolDefinition -> A2A_GATEWAY_TYPE.equals(gatewayToolDefinition.type()))
        .toList();
  }

  @SuppressWarnings("unchecked")
  private List<String> getA2aClientIds(AgentContext agentContext) {
    final var state =
        (Map<String, Object>) agentContext.properties().getOrDefault(type(), Map.of());
    return (List<String>) state.getOrDefault(STATE_ELEMENT_IDS, List.of());
  }

  private ToolCallResult toolCallResultFromA2aSendMessage(ToolCallResult toolCallResult) {
    final var sendMessageResult =
        objectMapper.convertValue(toolCallResult.content(), A2aSendMessageResult.class);
    final var identifier =
        new A2aToolCallIdentifier(
            Objects.requireNonNull(toolCallResult.name(), "Tool call result name is required"));

    return toolCallResult.withName(identifier.fullyQualifiedName()).withContent(sendMessageResult);
  }

  /**
   * Creates a description for the tool definition by serializing the agent card and appending a
   * fixed explanation of the tool call result structure.
   */
  private String createToolDefinitionDescription(ToolCallResult toolCallResult) {
    try {
      String agentCard = objectMapper.writeValueAsString(toolCallResult.content());
      return "This tool allows interaction with the remote A2A agent represented by the following agent card:\n%s"
          .formatted(agentCard);
    } catch (JsonProcessingException e) {
      throw new RuntimeException(
          "Failed to serialize A2A client tool description for tool %s: %s"
              .formatted(toolCallResult.name(), toolCallResult.content()),
          e);
    }
  }

  private Map<String, Object> loadToolInputSchema() {
    try {
      ClassPathResource resource = new ClassPathResource(TOOL_INPUT_JSON_SCHEMA_RESOURCE);
      return objectMapper.readValue(resource.getInputStream(), STRING_OBJECT_MAP_TYPE_REFERENCE);
    } catch (IOException e) {
      LOGGER.error(
          "Failed to load A2A tool input schema from {}: {}",
          TOOL_INPUT_JSON_SCHEMA_RESOURCE,
          e.getMessage());
      throw new IllegalStateException(e);
    }
  }
}
