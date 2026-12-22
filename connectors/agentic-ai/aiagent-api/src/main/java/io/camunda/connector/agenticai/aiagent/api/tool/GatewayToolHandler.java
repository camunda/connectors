/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.tool;

import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import java.util.List;
import java.util.Map;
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
   * Derives the BPMN element id from the name of a tool that this handler named, or returns empty
   * for any other name. The default returns empty.
   *
   * <p>Agents started before 8.11 stored the tool definitions of a gateway without the gateway
   * metadata. The agent calls this method only for a stored tool definition without gateway
   * metadata that is not a tool of the process, before anything reads the tool definitions. If
   * exactly one handler returns an element id, the agent writes the gateway metadata into the
   * stored definition; otherwise it fails the job with an incident that names the tool. The
   * exception is a job that runs on another process definition than the stored one: a name that no
   * handler claims stays unchanged then, and the check of the tool definitions after a process
   * instance migration reports it.
   *
   * <p>No lookup calls this method. A custom handler implements it only when agents started before
   * 8.11 use the handler.
   *
   * @param toolName the name of a stored tool definition without gateway metadata
   * @return the BPMN element id that the tool belongs to, or empty if this handler did not name the
   *     tool
   */
  default Optional<String> elementIdFromToolName(String toolName) {
    return Optional.empty();
  }

  /**
   * Admits the tool calls of one turn that this handler owns, and rejects the ones that break a
   * rule that only the handler sees across the calls of the turn, such as two calls that must not
   * run together.
   *
   * <p>The agent asks after it has admitted each call of an assistant message on its own, with the
   * calls of this handler that it did not reject yet, in call order. It does not ask when the
   * message has no such call. A call that this handler did not get, or that another handler owns,
   * cannot be rejected here: the agent ignores such an entry.
   *
   * <p>A rejected call is never carried out. Its rejection text is its tool call result for the
   * model, and the agent stores it with the call like the other rejections. The text names the
   * problem and how the model can call the tool again, but no value of the arguments. The agent
   * decides once, when the model answers, and never asks again for the same message.
   *
   * <p>The default admits every call.
   *
   * @param agentContext the agent context the message is answered with
   * @param toolCalls the calls of this handler that the agent did not reject, in call order
   * @return the rejection of each call to reject; an empty list admits every call
   */
  default List<ToolCallRejection> admitTurnToolCalls(
      AgentContext agentContext, List<ToolCall> toolCalls) {
    return List.of();
  }

  /**
   * Returns the updated state of this handler once the results of the tool calls of a turn have
   * arrived. The state is the entry of the agent context {@code properties} under the key {@link
   * #type()}, and a handler touches only this entry: the agent writes the returned value under that
   * key, and nothing else.
   *
   * <p>The returned value is the whole new entry. The agent replaces the entry with it and never
   * merges it with the current entry. A handler that changes one field starts from its current
   * entry, {@code agentContext.properties().get(type())}, and returns it with the change.
   *
   * <p>The agent asks when the process results of the turn are complete, or the missing ones are
   * cancelled because an event interrupts the turn, and only when at least one result belongs to
   * this handler. The results are the ones of this handler's tools that the process returned, after
   * the transformation of {@link #transformToolCallResults}, in the order of the tool calls. A
   * result that the agent cancels, the result of a rejected call and the result of a runtime tool
   * are not among them. The agent applies the new state to the agent context of the turn that these
   * results answer, together with the documents of the results. It asks again, with the same
   * results, when a job runs again for the same turn, for example after a failure, so the result of
   * this method must be a function of its arguments alone: the stored agent context, which holds
   * the state before the turn, and the results. It reads no clock, counter or other state outside
   * its arguments. The {@code completedAt} of a result that the engine did not time-stamp is the
   * time when the job reads it, and so differs between two jobs; a state derived from it does not
   * repeat.
   *
   * <p>The default returns no change.
   *
   * @param agentContext the agent context the turn is composed with, which holds the state of this
   *     handler before the turn
   * @param toolCallResults the results of this handler's tools, in tool call order, at least one
   * @return the whole new value of the entry under {@link #type()}, or empty to keep the entry as
   *     it is
   */
  default Optional<Map<String, Object>> updatedStateAfterTurn(
      AgentContext agentContext, List<ToolCallResult> toolCallResults) {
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

  /**
   * Starts the tool discovery of this handler's gateway tools. The agent asks once, when the agent
   * starts, with the gateway tool definitions of all gateways.
   *
   * <p>Returns the tool calls that discover the tools, and the state of this handler. The state is
   * the whole new value of the entry of the agent context {@code properties} under the key {@link
   * #type()}: the agent writes it under that key, replaces the entry and never merges, also when
   * the map is empty, and a handler cannot write another key. A null state keeps the entry as it
   * is.
   */
  GatewayToolDiscoveryInitiationResult initiateToolDiscovery(
      AgentContext agentContext, List<GatewayToolDefinition> gatewayToolDefinitions);

  /**
   * Builds the state of this handler from the properties that it stored under other keys before it
   * kept its state under {@link #type()}, or returns empty when the agent context has no such
   * properties. The default returns empty.
   *
   * <p>The agent calls this method on every job with a stored agent context, before anything reads
   * the agent context, and only when the entry {@code properties[type()]} is missing. It writes
   * {@link StoredStateUpgrade#state()} under {@link #type()} and removes {@link
   * StoredStateUpgrade#replacedKeys()}. This serves agent contexts that this handler stored under
   * other keys before.
   *
   * <p>No lookup calls this method. A custom handler implements it only when agents started with an
   * earlier version of the handler use it.
   *
   * @param agentContext the stored agent context
   * @return the state and the keys that it replaces, or empty when there is nothing to upgrade
   */
  default Optional<StoredStateUpgrade> upgradeStoredState(AgentContext agentContext) {
    return Optional.empty();
  }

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
   * <p>Returns each tool with the BPMN element id that it comes from. The agent stores each tool
   * definition with {@code metadata.gateway}, which names the {@link #type()} of this handler and
   * the element id, and reads it to find the handler and the element of a tool. It replaces a
   * {@code gateway} entry that a returned definition carries and keeps the other metadata.
   *
   * <p>The input schema of each returned definition must be valid.
   *
   * <p>By default, the agent checks the arguments of each call of a returned tool against its input
   * schema before the call reaches the handler, and a handler cannot skip the check. A call that
   * breaks the schema is rejected with an error result for the model.
   */
  List<DiscoveredGatewayTool> handleToolDiscoveryResults(
      AgentContext agentContext, List<ToolCallResult> toolCallResults);
}
