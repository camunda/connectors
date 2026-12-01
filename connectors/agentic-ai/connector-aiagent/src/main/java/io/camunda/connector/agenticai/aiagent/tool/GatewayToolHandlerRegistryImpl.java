/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.tool;

import io.camunda.connector.agenticai.aiagent.agent.AgentErrorCodes;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolDefinitionUpdates;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolDiscoveryInitiationResult;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolDiscoveryResult;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolHandler;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.common.jsonschema.JsonSchemaLimits;
import io.camunda.connector.api.error.ConnectorException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;

public class GatewayToolHandlerRegistryImpl implements GatewayToolHandlerRegistry {
  private static final String DEFAULT_TYPE = "_default";

  private final Map<String, GatewayToolHandler> handlers = new LinkedHashMap<>();

  private final JsonSchemaLimits toolSchemaLimits;

  public GatewayToolHandlerRegistryImpl(JsonSchemaLimits toolSchemaLimits) {
    this(List.of(), toolSchemaLimits);
  }

  public GatewayToolHandlerRegistryImpl(
      List<GatewayToolHandler> handlers, JsonSchemaLimits toolSchemaLimits) {
    this.toolSchemaLimits = toolSchemaLimits;
    handlers.forEach(this::register);
  }

  public void register(GatewayToolHandler handler) {
    final var type = Optional.ofNullable(handler).map(GatewayToolHandler::type).orElse(null);
    if (StringUtils.isBlank(type) || type.equals(DEFAULT_TYPE)) {
      throw new IllegalArgumentException("Invalid gateway tool handler type: '%s'".formatted(type));
    }

    if (handlers.containsKey(type)) {
      throw new IllegalArgumentException(
          "Duplicate gateway tool handler type: '%s'".formatted(type));
    }

    handlers.put(type, handler);
  }

  @Override
  public Optional<GatewayToolHandler> handlerForToolDefinition(String toolName) {
    return handlers.values().stream()
        .filter(handler -> handler.isGatewayManaged(toolName))
        .findFirst();
  }

  @Override
  public GatewayToolDiscoveryInitiationResult initiateToolDiscovery(
      final AgentContext agentContext, final List<GatewayToolDefinition> gatewayToolDefinitions) {
    var updatedAgentContext = agentContext;

    // initiate tool discovery
    List<ToolCall> toolDiscoveryToolCalls = new ArrayList<>();
    for (GatewayToolHandler gatewayToolHandler : handlers.values()) {
      GatewayToolDiscoveryInitiationResult handlerResult =
          gatewayToolHandler.initiateToolDiscovery(updatedAgentContext, gatewayToolDefinitions);

      // update agent context with updated context from discovery (e.g. added properties)
      updatedAgentContext = handlerResult.agentContext();
      toolDiscoveryToolCalls.addAll(handlerResult.toolDiscoveryToolCalls());
    }

    return new GatewayToolDiscoveryInitiationResult(
        updatedAgentContext, List.copyOf(toolDiscoveryToolCalls));
  }

  @Override
  public Map<String, GatewayToolDefinitionUpdates> resolveUpdatedGatewayToolDefinitions(
      AgentContext agentContext, List<GatewayToolDefinition> gatewayToolDefinitions) {
    final var updateSummary = new LinkedHashMap<String, GatewayToolDefinitionUpdates>();
    handlers.forEach((type, handler) -> {
      final var updates =
          handler.resolveUpdatedGatewayToolDefinitions(agentContext, gatewayToolDefinitions);
      if (!updates.isEmpty()) {
        updateSummary.put(type, updates);
      }
    });

    return updateSummary;
  }

  @Override
  public boolean allToolDiscoveryResultsPresent(
      final AgentContext agentContext, final List<ToolCallResult> toolCallResults) {
    return handlers.values().stream()
        .allMatch(handler -> handler.allToolDiscoveryResultsPresent(agentContext, toolCallResults));
  }

  @Override
  public GatewayToolDiscoveryResult handleToolDiscoveryResults(
      final AgentContext agentContext, final List<ToolCallResult> toolCallResults) {
    // group tool call results by gateway type - keep non-gateway tool call results in DEFAULT_TYPE
    Map<String, List<ToolCallResult>> groupedByGateway =
        groupToolCallResultsByGateway(toolCallResults);

    // merge tool definitions from all gateways to existing tool definitions
    List<ToolDefinition> mergedToolDefinitions = new ArrayList<>(agentContext.toolDefinitions());
    groupedByGateway.entrySet().stream()
        .filter(entry -> !entry.getKey().equals(DEFAULT_TYPE))
        .forEach(entry -> {
          final var handler =
              Objects.requireNonNull(
                  handlers.get(entry.getKey()),
                  "No handler registered for gateway type: " + entry.getKey());
          final var gatewayToolDefinitions =
              handler.handleToolDiscoveryResults(agentContext, entry.getValue());
          gatewayToolDefinitions.forEach(this::requireWithinLimits);
          mergedToolDefinitions.addAll(gatewayToolDefinitions);
        });

    // remaining tool call results not being part of tool discovery
    final var nonGatewayToolCallResults =
        groupedByGateway.getOrDefault(DEFAULT_TYPE, Collections.emptyList());

    return new GatewayToolDiscoveryResult(
        agentContext.withToolDefinitions(mergedToolDefinitions), nonGatewayToolCallResults);
  }

  private void requireWithinLimits(ToolDefinition toolDefinition) {
    try {
      toolSchemaLimits.requireWithin(
          TOOL_INPUT_SCHEMA_SUBJECT.formatted(toolDefinition.name()), toolDefinition.inputSchema());
    } catch (IllegalArgumentException e) {
      throw new ConnectorException(
          AgentErrorCodes.ERROR_CODE_TOOL_INPUT_SCHEMA_INVALID, e.getMessage(), e);
    }
  }

  private Map<String, List<ToolCallResult>> groupToolCallResultsByGateway(
      final List<ToolCallResult> toolCallResults) {
    return toolCallResults.stream()
        .collect(
            Collectors.groupingBy(toolCallResult -> {
              for (GatewayToolHandler gatewayToolHandler : handlers.values()) {
                if (gatewayToolHandler.handlesToolDiscoveryResult(toolCallResult)) {
                  return gatewayToolHandler.type();
                }
              }

              return DEFAULT_TYPE;
            }));
  }

  @Override
  public List<ToolCall> transformToolCalls(
      final AgentContext agentContext, final List<ToolCall> toolCalls) {
    List<ToolCall> transformedToolCalls = toolCalls;
    for (GatewayToolHandler gatewayToolHandler : handlers.values()) {
      transformedToolCalls =
          gatewayToolHandler.transformToolCalls(agentContext, transformedToolCalls);
    }

    return transformedToolCalls;
  }

  @Override
  public List<ToolCallResult> transformToolCallResults(
      final AgentContext agentContext, final List<ToolCallResult> toolCallResults) {
    List<ToolCallResult> transformedToolCallResults = toolCallResults;
    for (GatewayToolHandler gatewayToolHandler : handlers.values()) {
      transformedToolCallResults =
          gatewayToolHandler.transformToolCallResults(agentContext, transformedToolCallResults);
    }

    final var inputsById =
        toolCallResults.stream()
            .filter(result -> result.id() != null)
            .collect(Collectors.toMap(ToolCallResult::id, Function.identity()));
    return transformedToolCallResults.stream()
        .map(result -> {
          final var input = inputsById.get(result.id());
          return input == null ? result : result.withMissingValuesFrom(input);
        })
        .map(this::withElementId)
        .toList();
  }

  private ToolCallResult withElementId(ToolCallResult result) {
    if (result.elementId() != null || result.name() == null) {
      return result;
    }
    return result.withElementId(resolveElementId(result.name()).orElse(result.name()));
  }
}
