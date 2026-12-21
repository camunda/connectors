/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.tool;

import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import java.util.List;
import java.util.Optional;

/**
 * A specific gateway tool handler, implementing all the logic necessary to handle gateway tools for
 * a specific type.
 *
 * <p>A single handler is expected to handle gateway tools identified by a specific {@link
 * GatewayToolDefinitionResolver}.
 */
public interface GatewayToolHandler extends GatewayToolCallTransformer {
  String type();

  /**
   * Determines whether a tool is managed by this gateway handler. The agent asks only for a tool
   * definition that it stored without gateway metadata, see {@link #handleToolDiscoveryResults}.
   *
   * @param toolName The name of the tool to check
   * @return true if this handler manages the tool definition, false otherwise
   */
  boolean isGatewayManaged(String toolName);

  /**
   * Resolves the BPMN element id handling the given gateway tool from its (namespaced) tool name.
   * The agent asks only for a tool definition that it stored without gateway metadata, see {@link
   * #handleToolDiscoveryResults}.
   *
   * @param toolName the namespaced gateway tool name (e.g. {@code MCP_myElement___myTool})
   * @return the BPMN element id (e.g. {@code myElement})
   */
  String resolveElementId(String toolName);

  /**
   * Upgrade path for agents started before 8.11, which stored the tool definitions of a gateway
   * without the gateway metadata. Returns the BPMN element id for the name of such a stored tool
   * definition when this handler named the tool that way, and empty otherwise. The default returns
   * empty.
   *
   * <p>The agent asks each handler for each stored tool definition that has no gateway metadata and
   * is not a tool of the process. If exactly one handler returns an element id, the agent writes
   * the gateway metadata into the stored definition with {@link ToolDefinition#withGateway};
   * otherwise it fails the job with an incident that names the tool. The exception is a job that
   * runs on another process definition than the stored one: a name that no handler claims stays
   * unchanged then, and the check of the tool definitions after a process instance migration
   * reports it.
   *
   * <p>This method only serves agent contexts stored before 8.11, and no lookup calls it. A custom
   * handler implements it only when agents started before 8.11 use the handler.
   *
   * @param toolName the name of a stored tool definition without gateway metadata
   * @return the BPMN element id that the tool belongs to, or empty if this handler did not name the
   *     tool
   */
  default Optional<String> elementIdOfLegacyToolName(String toolName) {
    return Optional.empty();
  }

  /**
   * Maps the tool call results of the gateway elements of this handler back to the tool names of
   * the LLM.
   *
   * <p>Returns one result for each input result, in the same order. Returns the results that this
   * handler does not manage unchanged. Each result that it manages keeps the {@code id} of its
   * input result and sets the {@code name} and the {@code content}. The simplest way is to derive
   * it from the input result with {@code withName} and {@code withContent}. It does not need to
   * copy the {@code completedAt}, the {@code error} flag, the {@code properties} or the {@code
   * elementId} of the input result. The values that the handler sets win over the values of the
   * input result, with one exception: the returned result is flagged when the handler or the input
   * result flags it, so a handler cannot clear the flag. A {@code toolCallError} entry in the
   * {@code properties} is dropped, and flags the result when it reads as true.
   *
   * <p>The agent finds every {@code Document} in the content that the handler sets, at any depth
   * and also inside a typed record, in every field that Jackson writes. A document in a field that
   * Jackson skips, such as one marked {@code @JsonIgnore}, is not found. The handler does not
   * extract documents. An agent instance without the {@code documents} feature finds only the
   * Camunda documents in the content of a result that a handler manages; a reference of another
   * kind stays reference JSON in the result.
   */
  @Override
  List<ToolCallResult> transformToolCallResults(
      AgentContext agentContext, List<ToolCallResult> toolCallResults);

  GatewayToolDiscoveryInitiationResult initiateToolDiscovery(
      AgentContext agentContext, List<GatewayToolDefinition> gatewayToolDefinitions);

  /**
   * Resolves the names of the gateway tool definitions of this handler that were added or removed
   * compared to the gateway tool definitions that the agent context records. A definition that
   * keeps its name is not reported.
   */
  GatewayToolDefinitionUpdates resolveUpdatedGatewayToolDefinitions(
      AgentContext agentContext, List<GatewayToolDefinition> gatewayToolDefinitions);

  /**
   * Determines whether requested tool discovery results are present in the list of tool call
   * results.
   */
  boolean allToolDiscoveryResultsPresent(
      AgentContext agentContext, List<ToolCallResult> toolCallResults);

  /** Defines whether this specific handler is able to handle the given tool call result. */
  boolean handlesToolDiscoveryResult(ToolCallResult toolCallResult);

  /**
   * Handles tool discovery results matching the handlesToolDiscoveryResult() predicate.
   *
   * <p>Each returned definition names this gateway and its BPMN element in the tool definition
   * metadata, which the agent reads to find the handler and the element of a tool: {@link
   * ToolDefinition#withGateway(String, String)} with the {@link #type()} of this handler and the
   * element id.
   *
   * <p>The input schema of each returned definition must be valid.
   *
   * <p>By default, the agent checks the arguments of each call of a returned tool against its input
   * schema before the call reaches the handler, and a handler cannot skip the check. A call that
   * breaks the schema is rejected with an error result for the model.
   */
  List<ToolDefinition> handleToolDiscoveryResults(
      AgentContext agentContext, List<ToolCallResult> toolCallResults);
}
