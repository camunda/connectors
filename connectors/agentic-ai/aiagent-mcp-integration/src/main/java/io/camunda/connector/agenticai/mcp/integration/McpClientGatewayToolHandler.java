/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.mcp.integration;

import static io.camunda.connector.agenticai.mcp.integration.McpToolCallIdentifier.MCP_NAMESPACE_SEPARATOR;
import static io.camunda.connector.agenticai.mcp.integration.McpToolCallIdentifier.MCP_PREFIX;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import io.camunda.connector.agenticai.common.json.ObjectMapperConstants;
import io.camunda.connector.agenticai.common.util.CollectionUtils;
import io.camunda.connector.agenticai.mcp.client.McpClientConstants;
import io.camunda.connector.agenticai.mcp.client.model.McpClientOperation;
import io.camunda.connector.agenticai.mcp.client.model.McpClientOperationDefinitions;
import io.camunda.connector.agenticai.mcp.client.model.content.McpTextContent;
import io.camunda.connector.agenticai.mcp.client.model.result.McpClientCallToolResult;
import io.camunda.connector.agenticai.mcp.client.model.result.McpClientListToolsResult;
import io.camunda.connector.api.error.ConnectorException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class McpClientGatewayToolHandler implements GatewayToolHandler {

  private static final Logger LOGGER = LoggerFactory.getLogger(McpClientGatewayToolHandler.class);

  public static final String GATEWAY_TYPE = McpClientConstants.GATEWAY_TYPE;
  private static final String ELEMENT_IDS = "elementIds";
  private static final String STORED_CLIENTS_KEY = "mcpClients";
  public static final String MCP_TOOLS_DISCOVERY_PREFIX = MCP_PREFIX + "toolsList_";

  private static final String ERROR_CODE_MCP_GATEWAY_INVALID_TOOL_DEFINITIONS =
      "MCP_GATEWAY_INVALID_TOOL_DEFINITIONS";

  private final ObjectMapper objectMapper;

  public McpClientGatewayToolHandler(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  @Override
  public String type() {
    return GATEWAY_TYPE;
  }

  /** Agents started before 8.11 named an MCP tool {@code MCP_<element id>___<tool name>}. */
  @Override
  public Optional<String> elementIdFromToolName(String toolName) {
    return McpToolCallIdentifier.isMcpToolCallIdentifier(toolName)
        ? Optional.of(McpToolCallIdentifier.fromToolCallName(toolName).elementId())
        : Optional.empty();
  }

  @Override
  public GatewayToolDiscoveryInitiationResult initiateToolDiscovery(
      AgentContext agentContext, List<GatewayToolDefinition> gatewayToolDefinitions) {
    final var mcpGatewayToolDefinitions = extractMcpGatewayToolDefinitions(gatewayToolDefinitions);

    // nothing to discover
    if (mcpGatewayToolDefinitions.isEmpty()) {
      return new GatewayToolDiscoveryInitiationResult(null, List.of());
    }

    validateMcpToolDefinitions(mcpGatewayToolDefinitions);

    final var listToolsOperation =
        mcpClientOperationAsMap(McpClientOperationDefinitions.listTools());
    List<ToolCall> discoveryToolCalls =
        mcpGatewayToolDefinitions.stream()
            .map(gatewayToolDefinition ->
                new ToolCall(
                    MCP_TOOLS_DISCOVERY_PREFIX + gatewayToolDefinition.name(),
                    gatewayToolDefinition.name(),
                    listToolsOperation))
            .toList();

    final var state =
        Map.<String, Object>of(
            ELEMENT_IDS,
            mcpGatewayToolDefinitions.stream().map(GatewayToolDefinition::name).toList());
    return new GatewayToolDiscoveryInitiationResult(state, discoveryToolCalls);
  }

  /** Agents started before 8.11 stored the ids of the client elements under {@code mcpClients}. */
  @Override
  public Optional<StoredStateUpgrade> upgradeStoredState(AgentContext agentContext) {
    return Optional.ofNullable(agentContext.properties().get(STORED_CLIENTS_KEY))
        .map(elementIds ->
            new StoredStateUpgrade(Map.of(ELEMENT_IDS, elementIds), Set.of(STORED_CLIENTS_KEY)));
  }

  private void validateMcpToolDefinitions(List<GatewayToolDefinition> mcpGatewayToolDefinitions) {
    final var invalidMcpTools =
        mcpGatewayToolDefinitions.stream()
            .map(GatewayToolDefinition::name)
            .filter(name -> name.contains(MCP_NAMESPACE_SEPARATOR))
            .toList();

    if (!invalidMcpTools.isEmpty()) {
      throw new ConnectorException(
          ERROR_CODE_MCP_GATEWAY_INVALID_TOOL_DEFINITIONS,
          "Invalid MCP client activity ID(s) detected: [%s]. Activity IDs must not contain the reserved separator '%s'. Please rename the affected activities in the BPMN model."
              .formatted(
                  invalidMcpTools.stream().map("'%s'"::formatted).collect(Collectors.joining(", ")),
                  MCP_NAMESPACE_SEPARATOR));
    }
  }

  @Override
  public GatewayToolDefinitionUpdates resolveUpdatedGatewayToolDefinitions(
      AgentContext agentContext, List<GatewayToolDefinition> gatewayToolDefinitions) {
    final var mcpClientIds = getMcpClientIds(agentContext);
    final var mcpGatewayToolDefinitionIds =
        extractMcpGatewayToolDefinitions(gatewayToolDefinitions).stream()
            .map(GatewayToolDefinition::name)
            .toList();

    return CollectionUtils.computeListItemChanges(
        mcpClientIds, mcpGatewayToolDefinitionIds, GatewayToolDefinitionUpdates::new);
  }

  @Override
  public boolean allToolDiscoveryResultsPresent(
      AgentContext agentContext, List<ToolCallResult> toolCallResults) {
    final var mcpClientIds = getMcpClientIds(agentContext);
    if (mcpClientIds.isEmpty()) {
      return true;
    }

    final var toolCallResultIds =
        toolCallResults.stream().map(ToolCallResult::id).collect(Collectors.toSet());
    final var missingToolDiscoveryResults =
        mcpClientIds.stream()
            .filter(clientId -> !toolCallResultIds.contains(MCP_TOOLS_DISCOVERY_PREFIX + clientId))
            .toList();

    if (!missingToolDiscoveryResults.isEmpty()) {
      LOGGER.debug(
          "Missing MCP client tool discovery results for clients: {}", missingToolDiscoveryResults);
      return false;
    }

    return true;
  }

  @Override
  public boolean handlesToolDiscoveryResult(ToolCallResult toolCallResult) {
    if (StringUtils.isBlank(toolCallResult.id())) {
      return false;
    }

    return toolCallResult.id().startsWith(MCP_TOOLS_DISCOVERY_PREFIX);
  }

  @Override
  public List<DiscoveredGatewayTool> handleToolDiscoveryResults(
      AgentContext agentContext, List<ToolCallResult> toolDiscoveryResults) {

    return toolDiscoveryResults.stream()
        .map(this::toolDefinitionsFromDiscoveryResult)
        .flatMap(List::stream)
        .toList();
  }

  /**
   * Resolves an MCP discovery result to a list of tool definitions mapping to the same MCP client
   * element activity. Each tool is prefixed with a MCP prefix and the activity name in order to
   * uniquely identify it.
   */
  private List<DiscoveredGatewayTool> toolDefinitionsFromDiscoveryResult(
      ToolCallResult toolCallResult) {
    final var listToolsResult =
        objectMapper.convertValue(toolCallResult.content(), McpClientListToolsResult.class);
    return listToolsResult.toolDefinitions().stream()
        .map(toolDefinition -> {
          final var elementId = elementId(toolCallResult);
          return new DiscoveredGatewayTool(
              elementId,
              ToolDefinition.builder()
                  .name(
                      new McpToolCallIdentifier(elementId, toolDefinition.name())
                          .fullyQualifiedName())
                  .description(toolDefinition.description())
                  .inputSchema(toolDefinition.inputSchema())
                  .build());
        })
        .toList();
  }

  private String elementId(ToolCallResult toolCallResult) {
    final var name = toolCallResult.name();
    if (name == null) {
      throw new ConnectorException(
          ERROR_CODE_MCP_GATEWAY_INVALID_TOOL_DEFINITIONS, "Tool call result is missing name");
    }
    return name;
  }

  /**
   * Transforms the calls of the tools that this gateway defines to route to the MCP client activity
   * named in the gateway metadata of the tool definition. The actual tool name within the MCP
   * client is extracted from the tool call name.
   */
  @Override
  public List<ToolCall> transformToolCalls(AgentContext agentContext, List<ToolCall> toolCalls) {
    return toolCalls.stream()
        .map(toolCall -> {
          final var elementId = elementIdOfMcpTool(agentContext, toolCall.name());
          if (elementId.isPresent()) {
            final var mcpToolName =
                McpToolCallIdentifier.fromToolCallName(toolCall.name()).mcpToolName();
            return new ToolCall(
                toolCall.id(),
                elementId.get(),
                mcpClientOperationAsMap(
                    McpClientOperationDefinitions.callTool(mcpToolName, toolCall.arguments())));
          }

          return toolCall;
        })
        .toList();
  }

  private Optional<String> elementIdOfMcpTool(AgentContext agentContext, String toolName) {
    return agentContext
        .toolDefinition(toolName)
        .flatMap(ToolDefinition::gateway)
        .filter(gateway -> GATEWAY_TYPE.equals(gateway.type()))
        .map(GatewayToolMetadata::elementId);
  }

  @Override
  public List<ToolCallResult> transformToolCallResults(
      AgentContext agentContext, List<ToolCallResult> toolCallResults) {

    final var mcpClientIds = getMcpClientIds(agentContext);
    return toolCallResults.stream()
        .map(toolCallResult -> {
          if (!mcpClientIds.contains(toolCallResult.name())) {
            return toolCallResult;
          }

          return toolCallResultFromMcpToolCall(toolCallResult);
        })
        .toList();
  }

  private List<GatewayToolDefinition> extractMcpGatewayToolDefinitions(
      List<GatewayToolDefinition> gatewayToolDefinitions) {
    return gatewayToolDefinitions.stream()
        .filter(gatewayToolDefinition -> GATEWAY_TYPE.equals(gatewayToolDefinition.type()))
        .toList();
  }

  @SuppressWarnings("unchecked")
  private List<String> getMcpClientIds(AgentContext agentContext) {
    final var state =
        (Map<String, Object>) agentContext.properties().getOrDefault(type(), Map.of());
    return (List<String>) state.getOrDefault(ELEMENT_IDS, List.of());
  }

  private ToolCallResult toolCallResultFromMcpToolCall(ToolCallResult toolCallResult) {
    final var name = toolCallResult.name();
    if (name == null) {
      throw new ConnectorException(
          ERROR_CODE_MCP_GATEWAY_INVALID_TOOL_DEFINITIONS, "Tool call result is missing name");
    }
    final var callToolResult =
        objectMapper.convertValue(toolCallResult.content(), McpClientCallToolResult.class);
    final var identifier = new McpToolCallIdentifier(name, callToolResult.name());

    final var namedToolCallResult = toolCallResult.withName(identifier.fullyQualifiedName());

    // directly use the string content if the returned content is a single text content
    if (callToolResult.content().size() == 1
        && callToolResult.content().getFirst() instanceof McpTextContent textContent) {
      return namedToolCallResult.withContent(textContent.text());
    }

    return namedToolCallResult.withContent(callToolResult.content());
  }

  private Map<String, Object> mcpClientOperationAsMap(McpClientOperation mcpClientOperation) {
    return objectMapper.convertValue(
        mcpClientOperation, ObjectMapperConstants.STRING_OBJECT_MAP_TYPE_REFERENCE);
  }
}
