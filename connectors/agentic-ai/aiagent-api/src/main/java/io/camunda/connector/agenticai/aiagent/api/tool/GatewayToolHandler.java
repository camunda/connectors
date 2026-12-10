/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.tool;

import io.camunda.connector.agenticai.aiagent.api.document.ContentTreeDocumentWalker;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.api.document.Document;
import java.util.List;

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
   * Determines whether a tool is managed by this gateway handler.
   *
   * @param toolName The name of the tool to check
   * @return true if this handler manages the tool definition, false otherwise
   */
  boolean isGatewayManaged(String toolName);

  /**
   * Resolves the BPMN element id handling the given gateway tool from its (namespaced) tool name.
   *
   * @param toolName the namespaced gateway tool name (e.g. {@code MCP_myElement___myTool})
   * @return the BPMN element id (e.g. {@code myElement})
   */
  String resolveElementId(String toolName);

  /**
   * Maps the tool call results of the gateway elements of this handler back to the tool names of
   * the LLM.
   *
   * <p>Returns one result for each input result, in the same order. Returns the results that this
   * handler does not manage unchanged. Each result that it manages keeps the {@code id} of its
   * input result and sets the {@code name} and the {@code content}. The simplest way is to derive
   * it from the input result with {@code withName} and {@code withContent}. It does not need to
   * copy the {@code completedAt}, the {@code error} flag, the {@code properties} or the {@code
   * elementId} of the input result. The agent keeps the values that the handler sets, with one
   * exception: the returned result is flagged when the handler or the input result flags it, so a
   * handler cannot clear the flag.
   */
  @Override
  List<ToolCallResult> transformToolCallResults(
      AgentContext agentContext, List<ToolCallResult> toolCallResults);

  GatewayToolDiscoveryInitiationResult initiateToolDiscovery(
      AgentContext agentContext, List<GatewayToolDefinition> gatewayToolDefinitions);

  /**
   * Resolves updated gateway tool definitions compared to what is stored on the agent context. Used
   * for tool reconciliation.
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
   * <p>The input schema of each returned definition must compile: no {@code $ref} to a resource
   * outside the schema, a known {@code $schema}, and a {@code pattern} that the Java regular
   * expression engine accepts. Otherwise the job fails with the error code {@code
   * TOOL_INPUT_SCHEMA_INVALID} when the model calls the tool.
   *
   * <p>The agent checks the arguments of each call of a returned tool against its input schema
   * before the call reaches the handler, and a handler cannot skip the check. A call that breaks
   * the schema is rejected with an error result for the model, unless the operator switched the
   * check off.
   */
  List<ToolDefinition> handleToolDiscoveryResults(
      AgentContext agentContext, List<ToolCallResult> toolCallResults);

  /**
   * Extracts {@link Document} instances from a tool call result managed by this handler. Called
   * after {@link #transformToolCallResults} so the {@code toolCallResult.content()} carries this
   * handler's transformed shape (typically a typed domain object).
   *
   * <p>The agent calls this method only for agent instances without the {@code documents} feature.
   * An instance with the feature finds the documents of a result the way it renders them as handles
   * for the model, at any depth and also inside typed records, and does not call it.
   *
   * <p>The default implementation delegates to {@link ContentTreeDocumentWalker}, which walks
   * {@link java.util.Map}, {@link java.util.Collection}, {@code Object[]} and {@link Document}
   * nodes. This is sufficient for handlers whose transformed content remains a raw tree.
   *
   * <p>Handlers that return typed records or POJOs as content must override this method and walk
   * their own structure (typically via a sealed-type switch). For mixed shapes — typed wrappers
   * around nested raw subtrees — call {@link
   * ContentTreeDocumentWalker#extractDocumentsFromContent(Object)} on the raw parts.
   */
  default List<Document> extractDocuments(ToolCallResult toolCallResult) {
    return ContentTreeDocumentWalker.extractDocumentsFromContent(toolCallResult.content());
  }
}
