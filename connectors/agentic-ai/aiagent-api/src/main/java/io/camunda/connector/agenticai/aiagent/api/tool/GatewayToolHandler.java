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
   * Returns the validator that checks the arguments of a call of a tool managed by this handler.
   * Use {@link ToolArgumentsValidator#forSchema} for the input schema of the tool, or {@link
   * ToolArgumentsValidator#allowAll()} when the handler checks nothing.
   *
   * <p>The runtime calls this method before it calls the model, once for each tool of this handler
   * in each round, and calls {@link ToolArgumentsValidator#validate} on the answer of the model. It
   * does not call this method when the check of tool call arguments is switched off.
   *
   * <p>The validator receives the prepared copy of the arguments: a document handle sent as a JSON
   * string is already decoded to an object, and an optional parameter that the model sent as {@code
   * null} is already removed. The removal follows {@code properties}, {@code patternProperties},
   * {@code additionalProperties}, {@code items}, {@code prefixItems}, a local {@code $ref} or
   * {@code $anchor}, {@code allOf}, {@code anyOf}, {@code oneOf}, {@code then} and {@code else}.
   * The copy is best effort: it can lack a property that the schema requires, when the model sent
   * {@code null} for it. When the validator rejects that copy, the runtime calls it a second time
   * with the decoded arguments and every {@code null} kept, and admits the call when either copy
   * passes. When both fail, the problems of the first copy count. The validator must accept every
   * value that the input schema offered to the model allows.
   *
   * @param toolDefinition the tool definition of the agent
   * @throws InvalidToolInputSchemaException when the input schema cannot be used. The runtime
   *     leaves the tool out of the model request and rejects each call of it. Any other {@link
   *     RuntimeException}, from this method or from the validator, fails the job with the error
   *     code {@code TOOL_INPUT_SCHEMA_INVALID}.
   */
  ToolArgumentsValidator argumentsValidator(ToolDefinition toolDefinition);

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

  /** Handles tool discovery results matching the handlesToolDiscoveryResult() predicate. */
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
