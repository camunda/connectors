/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.tool;

import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolCallTransformer;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolDefinitionUpdates;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolDiscoveryResult;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolHandler;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolCallRejection;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolMetadata;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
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
   * The BPMN element id of a tool definition: the element that the gateway metadata names if a
   * registered handler manages the tool, or the tool name itself, which is the element id of an
   * ad-hoc tool.
   */
  default String elementIdOf(ToolDefinition toolDefinition) {
    return handlerForToolDefinition(toolDefinition)
        .flatMap(handler -> toolDefinition.gateway())
        .map(GatewayToolMetadata::elementId)
        .orElse(toolDefinition.name());
  }

  /**
   * The handler of the gateway that the metadata of the tool definition names.
   *
   * @return the handler, or empty if the definition has no gateway metadata or no handler is
   *     registered for the type that the metadata names
   */
  Optional<GatewayToolHandler> handlerForToolDefinition(ToolDefinition toolDefinition);

  /**
   * The given stored tool definitions of an agent started before 8.11 with the gateway metadata
   * written into each definition that has none. It leaves a definition that has the gateway
   * metadata and a tool of the process unchanged, and returns the given list when nothing needs it.
   *
   * <p>The owner of a definition is the handler that claims the tool name with {@link
   * GatewayToolHandler#elementIdFromToolName}. Running it again on its result changes nothing, and
   * no lookup of this registry calls the handlers by tool name.
   *
   * @param toolDefinitions the tool definitions as stored
   * @param processToolElementIds the ids of the tool elements of the process, which name the tools
   *     of the process
   * @param processDefinitionChanged whether the job runs on another process definition than the one
   *     that the tool definitions were stored for. A name that no handler claims is then most
   *     likely a tool that the new process definition removed, and stays unchanged for the check of
   *     the tool definitions to report.
   * @throws GatewayToolOwnerNotFoundException if more than one handler claims the name of a stored
   *     tool definition that has no gateway metadata and is not a tool of the process, or if no
   *     handler claims it and the process definition has not changed
   */
  List<ToolDefinition> withMissingGatewayMetadata(
      List<ToolDefinition> toolDefinitions,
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

  /**
   * Asks the handler of each gateway that owns at least one of the given calls to admit them, with
   * {@link GatewayToolHandler#admitTurnToolCalls}. The owner of a call is the handler that the
   * gateway metadata of the tool definition of the call names. A call of no gateway has no owner,
   * and a handler cannot reject the call of another handler.
   *
   * @param agentContext the agent context the calls are answered with
   * @param toolCalls the calls of one assistant message that are not rejected, in call order
   * @return the rejection of each call that a handler rejected; empty when every call is admitted
   */
  List<ToolCallRejection> admitTurnToolCalls(AgentContext agentContext, List<ToolCall> toolCalls);

  /**
   * Asks the handler of each gateway that owns at least one of the given results for its updated
   * state with {@link GatewayToolHandler#updatedStateAfterTurn}. The owner of a result is the
   * handler that the gateway metadata of the tool definition of the result {@code name} names. A
   * result of no gateway has no owner.
   *
   * @param agentContext the agent context the turn is composed with
   * @param toolCallResults the process results of the turn, transformed, in tool call order,
   *     without cancelled results and without the results of rejected calls
   * @return the whole new {@code properties} entry of each handler that returned one, by the {@link
   *     GatewayToolHandler#type()} of the handler, which is the only key that a handler can change
   */
  Map<String, Map<String, Object>> updatedStatesAfterTurn(
      AgentContext agentContext, List<ToolCallResult> toolCallResults);

  /**
   * Starts the tool discovery of each registered handler with {@link
   * GatewayToolHandler#initiateToolDiscovery}, one after the other, each with the agent context
   * that holds the states of the handlers before it.
   *
   * @return the agent context with the state of each handler that returned one written under the
   *     {@link GatewayToolHandler#type()} of the handler, and the discovery tool calls of all
   *     handlers
   */
  GatewayToolDiscovery initiateToolDiscovery(
      AgentContext agentContext, List<GatewayToolDefinition> gatewayToolDefinitions);

  /**
   * The given agent context of an agent that stored the state of a handler under other keys, with
   * that state written under the {@link GatewayToolHandler#type()} of the handler. It asks each
   * handler whose entry {@code properties[type()]} is missing with {@link
   * GatewayToolHandler#upgradeStoredState} with the agent context as stored, removes the keys that
   * the upgrades replace and then writes the returned states, so the replaced keys of one upgrade
   * never remove a state that another upgrade writes. It returns the given agent context when no
   * handler returns a state. No lookup of this registry calls the handlers this way.
   *
   * @param agentContext the stored agent context
   */
  AgentContext withUpgradedHandlerStates(AgentContext agentContext);

  Map<String, GatewayToolDefinitionUpdates> resolveUpdatedGatewayToolDefinitions(
      AgentContext agentContext, List<GatewayToolDefinition> gatewayToolDefinitions);

  boolean allToolDiscoveryResultsPresent(
      AgentContext agentContext, List<ToolCallResult> toolCallResults);

  GatewayToolDiscoveryResult handleToolDiscoveryResults(
      AgentContext agentContext, List<ToolCallResult> toolCallResults);
}
