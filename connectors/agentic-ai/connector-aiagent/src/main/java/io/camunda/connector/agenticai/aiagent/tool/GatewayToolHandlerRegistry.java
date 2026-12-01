/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.tool;

import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolCallTransformer;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolDefinitionUpdates;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolDiscoveryInitiationResult;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolDiscoveryResult;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolHandler;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.api.error.ConnectorException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Wrapper around multiple tool handlers, implementing distributing and merging gateway operations
 * across multiple handlers.
 */
public interface GatewayToolHandlerRegistry extends GatewayToolCallTransformer {

  /** The subject of the size and depth limit errors of the input schema of a tool, by name. */
  String TOOL_INPUT_SCHEMA_SUBJECT = "The input schema of the tool '%s'";

  /**
   * Determines whether a tool definition is managed by any registered gateway handler.
   *
   * @param toolName The name of the tool to check
   * @return true if any handler manages the tool definition, false otherwise
   */
  default boolean isGatewayManaged(String toolName) {
    return handlerForToolDefinition(toolName).isPresent();
  }

  /**
   * Resolves the BPMN element id for a gateway-managed tool name by delegating to the handler that
   * manages it.
   *
   * @param toolName the (namespaced) tool name
   * @return the resolved element id, or empty if the tool is not gateway-managed (callers default
   *     to the tool name, which equals the element id for ad-hoc tools)
   */
  default Optional<String> resolveElementId(String toolName) {
    return handlerForToolDefinition(toolName).map(handler -> handler.resolveElementId(toolName));
  }

  Optional<GatewayToolHandler> handlerForToolDefinition(String toolName);

  /**
   * Passes the tool call results through each registered handler in turn.
   *
   * <p>The input results that have an {@code id} MUST have unique ids. A duplicate {@code id}
   * causes an {@link IllegalStateException}.
   *
   * <p>For each returned result whose {@code id} matches an input result, fills the values that the
   * handlers left out from the input result: the {@code completedAt} of the input result when the
   * returned result has none, and the {@code properties} of the input result, with the entries of
   * the returned result winning on the same key. For each returned result with a {@code name} and
   * without an {@code elementId}, resolves the {@code elementId} from the {@code name}.
   */
  @Override
  List<ToolCallResult> transformToolCallResults(
      AgentContext agentContext, List<ToolCallResult> toolCallResults);

  GatewayToolDiscoveryInitiationResult initiateToolDiscovery(
      AgentContext agentContext, List<GatewayToolDefinition> gatewayToolDefinitions);

  Map<String, GatewayToolDefinitionUpdates> resolveUpdatedGatewayToolDefinitions(
      AgentContext agentContext, List<GatewayToolDefinition> gatewayToolDefinitions);

  boolean allToolDiscoveryResultsPresent(
      AgentContext agentContext, List<ToolCallResult> toolCallResults);

  /**
   * Adds the tool definitions that the handlers return for the tool discovery results to the tool
   * definitions of the agent context, and returns the other tool call results unchanged.
   *
   * @throws ConnectorException with code {@code TOOL_INPUT_SCHEMA_INVALID} when the input schema of
   *     a returned tool definition is nested deeper or is larger than the limits of the tool input
   *     schemas allow.
   */
  GatewayToolDiscoveryResult handleToolDiscoveryResults(
      AgentContext agentContext, List<ToolCallResult> toolCallResults);
}
