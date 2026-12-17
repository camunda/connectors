/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */

package io.camunda.connector.agenticai.aiagent.tool.runtime;

import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeTool;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolCall;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolContext;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolException;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolResult;
import io.camunda.connector.agenticai.aiagent.model.AgentFeatures;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * A runtime tool used to prove the API: it creates each note as a new document with the document
 * factory of the job and returns it, and the agent registers it after the calls of the message ran.
 * It is enabled while the agent tracks its documents, binds its arguments to a record, answers an
 * invalid call with an error result and changes the agent state through the documents of its
 * result.
 */
public final class SaveNoteTool implements RuntimeTool {

  public static final String NAME = "c8__save_note";
  private static final String FILE_NAME_PREFIX = "note-";

  private static final ToolDefinition DEFINITION =
      ToolDefinition.runtime(NAME, "Saves a note for later.", schema());

  public record Note(@Nullable String text) {}

  private static Map<String, Object> schema() {
    final var text = new LinkedHashMap<String, Object>();
    text.put("type", "string");
    text.put("description", "The text of the note");
    final var properties = new LinkedHashMap<String, Object>();
    properties.put("text", text);
    final var schema = new LinkedHashMap<String, Object>();
    schema.put("type", "object");
    schema.put("properties", properties);
    schema.put("required", List.of("text"));
    return schema;
  }

  @Override
  public ToolDefinition definition() {
    return DEFINITION;
  }

  @Override
  public boolean isEnabled(RuntimeToolContext context) {
    return context.supports(AgentFeatures.DOCUMENTS);
  }

  @Override
  public RuntimeToolResult call(RuntimeToolContext context, RuntimeToolCall call) {
    final var note = call.argumentsAs(Note.class);
    if (note.text() == null || note.text().isBlank()) {
      return RuntimeToolResult.error("The note must not be blank.");
    }
    if (note.text().equals("explode")) {
      throw new IllegalStateException("unexpected failure");
    }
    if (note.text().equals("reject")) {
      throw new RuntimeToolException("This note is not allowed.");
    }
    final var document = context.documentFactory().create(noteRequest(call.id(), note.text()));
    return RuntimeToolResult.success(
        List.of(
            TextContent.textContent("Saved note " + call.id()),
            DocumentContent.documentContent(document)));
  }

  /** The creation request of the note of the call, a document with a fixed id. */
  public static DocumentCreationRequest noteRequest(String callId, String text) {
    return DocumentCreationRequest.from(text.getBytes(StandardCharsets.UTF_8))
        .contentType("text/plain")
        .fileName(FILE_NAME_PREFIX + callId + ".txt")
        .documentId(FILE_NAME_PREFIX + callId)
        .build();
  }

  /** The texts of the notes among the documents the agent knows, in registration order. */
  public static List<String> notesOf(AgentDocuments documents) {
    return notesOf(
        documents.all().stream()
            .map(agentDocument -> agentDocument.toDocument(TestDocuments.documentFactory())));
  }

  private static List<String> notesOf(java.util.stream.Stream<Document> documents) {
    return documents
        .filter(document -> document.metadata().getFileName().startsWith(FILE_NAME_PREFIX))
        .map(document -> new String(document.asByteArray(), StandardCharsets.UTF_8))
        .toList();
  }
}
