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
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolMetadata;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Wrapper around multiple tool handlers, implementing distributing and merging gateway operations
 * across multiple handlers.
 */
public interface GatewayToolHandlerRegistry extends GatewayToolCallTransformer {

  /**
   * Determines whether a tool definition is managed by any registered gateway handler.
   *
   * @param toolDefinition the tool definition to check
   * @return true if any handler manages the tool definition, false otherwise
   */
  default boolean isGatewayManaged(ToolDefinition toolDefinition) {
    return handlerForToolDefinition(toolDefinition).isPresent();
  }

  /**
   * Resolves the BPMN element id of a gateway-managed tool definition: the element id of its
   * gateway metadata, or for a definition stored without metadata, the element id that the managing
   * handler derives from the (namespaced) tool name.
   *
   * @param toolDefinition the tool definition
   * @return the resolved element id, or empty if the tool is not gateway-managed
   */
  default Optional<String> resolveElementId(ToolDefinition toolDefinition) {
    return handlerForToolDefinition(toolDefinition)
        .map(handler ->
            toolDefinition
                .gateway()
                .map(GatewayToolMetadata::elementId)
                .orElseGet(() -> handler.resolveElementId(toolDefinition.name())));
  }

  /**
   * The BPMN element id of the tool called {@code toolName}: the element of its definition among
   * the given tool definitions if a gateway manages it, otherwise the tool name itself, which is
   * the element id of an ad-hoc tool.
   *
   * @param toolDefinitions the tool definitions of the agent
   * @param toolName the name of the tool
   */
  default String elementIdOfTool(List<ToolDefinition> toolDefinitions, String toolName) {
    return toolDefinitions.stream()
        .filter(tool -> tool.name().equals(toolName))
        .findFirst()
        .map(this::elementIdOf)
        .orElse(toolName);
  }

  /**
   * The BPMN element id of a tool definition: the element that the gateway manages it for, or the
   * tool name itself, which is the element id of an ad-hoc tool.
   */
  default String elementIdOf(ToolDefinition toolDefinition) {
    return resolveElementId(toolDefinition).orElse(toolDefinition.name());
  }

  /**
   * The handler of the gateway that the metadata of the tool definition names. A tool definition
   * stored without gateway metadata belongs to the handler that claims its tool name.
   *
   * @return the handler, or empty if no handler is registered for the type that the metadata names,
   *     or if the definition has no metadata and no handler claims its name
   */
  Optional<GatewayToolHandler> handlerForToolDefinition(ToolDefinition toolDefinition);

  /**
   * Writes the gateway metadata into each stored tool definition of an agent started before 8.11,
   * which has none. It leaves a tool definition that has the gateway metadata and a tool of the
   * process unchanged, and returns the given agent context when nothing needs the upgrade.
   *
   * <p>The owner of a definition is the handler that claims the tool name with {@link
   * GatewayToolHandler#elementIdOfLegacyToolName}. Running the upgrade again changes nothing, and
   * no lookup of this registry calls the handlers by tool name.
   *
   * @param agentContext the agent context as stored
   * @param processToolElementIds the ids of the tool elements of the process, which name the tools
   *     of the process
   * @param processDefinitionChanged whether the job runs on another process definition than the one
   *     that the agent context was stored for. A name that no handler claims is then most likely a
   *     tool that the new process definition removed, and stays unchanged for the check of the tool
   *     definitions to report.
   * @throws GatewayToolOwnerNotFoundException if more than one handler claims the name of a stored
   *     tool definition that has no gateway metadata and is not a tool of the process, or if no
   *     handler claims it and the process definition has not changed
   */
  AgentContext upgradeStoredToolDefinitions(
      AgentContext agentContext,
      Set<String> processToolElementIds,
      boolean processDefinitionChanged);

  /**
   * Passes the tool call results through each registered handler in turn.
   *
   * <p>The input results that have an {@code id} MUST have unique ids. A duplicate {@code id}
   * causes an {@link IllegalStateException}.
   *
   * <p>For each returned result whose {@code id} matches an input result, fills the values that the
   * handlers left out from the input result: the {@code completedAt} of the input result when the
   * returned result has none, the {@code error} flag, which is set when the returned result or the
   * input result is flagged, and the {@code properties} of the input result, with the entries of
   * the returned result winning on the same key. For each returned result with a {@code name} and
   * without an {@code elementId}, resolves the {@code elementId} from the tool definition of that
   * {@code name} in the agent context, or uses the {@code name} when the context has no gateway
   * tool definition of it.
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

  GatewayToolDiscoveryResult handleToolDiscoveryResults(
      AgentContext agentContext, List<ToolCallResult> toolCallResults);
}
