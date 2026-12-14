/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.tool.runtime.builtin;

import static io.camunda.connector.agenticai.aiagent.model.message.content.TextContent.textContent;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.PROPERTY_PROPERTIES;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.PROPERTY_REQUIRED;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.PROPERTY_TYPE;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.TYPE_OBJECT;

import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeTool;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolCall;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolContext;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolResult;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolCallEffect;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The built-in {@code c8__load_document} tool. The model calls it to read the content of a known
 * document, which it otherwise sees as a handle only. It takes a document, so it is offered to
 * every agent instance with the documents feature.
 *
 * <p>A call for a known document returns the text "Requested the content of the document." and asks
 * the agent to add the content of the document ({@link ToolCallEffect#addDocumentContent}). The
 * agent appends the marker of the document with the delivery {@code content} to the stored result
 * of the call, which the model reads as the handle; when the model is called, the expansion checks
 * the document against the model provider's capabilities and adds either the content or an
 * explanatory sentence in a message after the tool call results.
 */
public final class LoadDocumentTool implements RuntimeTool {

  /** The tool name, with the prefix of the built-in tools. */
  public static final String NAME = BuiltInToolNames.PREFIX + "load_document";

  /** The parameter carrying the document to load. */
  public static final String PARAMETER_DOCUMENT = "document";

  private static final String CONTENT_REQUESTED = "Requested the content of the document.";

  private static final ToolDefinition DEFINITION =
      ToolDefinition.runtime(
          NAME,
          "Loads the content of a document from the conversation. A document handle is an object"
              + " with the type \""
              + AgentDocumentHandle.TYPE
              + "\"; it holds no content. Pass the handle of the document to load. Do not call it"
              + " when the conversation has no document handle. Do not load content that you"
              + " already have.",
          schema());

  /** The arguments of a call: the document to load. */
  record Arguments(@Nullable AgentDocumentId document) {}

  private static Map<String, Object> schema() {
    final var schema = new LinkedHashMap<String, Object>();
    schema.put(PROPERTY_TYPE, TYPE_OBJECT);
    schema.put(
        PROPERTY_PROPERTIES,
        Map.of(
            PARAMETER_DOCUMENT, AgentDocumentHandle.schema("The handle of the document to load.")));
    schema.put(PROPERTY_REQUIRED, List.of(PARAMETER_DOCUMENT));
    return schema;
  }

  @Override
  public ToolDefinition definition() {
    return DEFINITION;
  }

  /** The tool takes a document: only an agent instance that tracks its documents is offered it. */
  @Override
  public boolean isEnabled(RuntimeToolContext context) {
    return context.agentContext().tracksDocuments();
  }

  @Override
  public RuntimeToolResult call(RuntimeToolContext context, RuntimeToolCall call) {
    final var document = call.argumentsAs(Arguments.class).document();
    if (document == null) {
      return RuntimeToolResult.error(
          "Parameter '%s' is required: pass the handle of a document from the conversation."
              .formatted(PARAMETER_DOCUMENT));
    }

    return RuntimeToolResult.success(List.of(textContent(CONTENT_REQUESTED)))
        .withEffect(ToolCallEffect.addDocumentContent(document));
  }
}
