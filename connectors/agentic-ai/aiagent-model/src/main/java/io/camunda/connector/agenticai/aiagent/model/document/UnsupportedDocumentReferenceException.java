/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.document;

import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentReference;
import io.camunda.connector.api.document.DocumentReference.ExternalDocumentReference;
import io.camunda.connector.api.document.DocumentReference.InlineDocumentReference;
import io.camunda.connector.api.error.ConnectorException;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;

/**
 * The agent is given a document that is not a Camunda document, see {@link
 * AgentDocument#isSupported(DocumentReference)}. The message is meant for the users of the process:
 * it names the kind of the document and where it came from, never its file name or its URL. The job
 * fails with the code {@link #ERROR_CODE}.
 */
public class UnsupportedDocumentReferenceException extends ConnectorException {

  public static final String ERROR_CODE = "UNSUPPORTED_DOCUMENT_REFERENCE";

  public UnsupportedDocumentReferenceException(String message) {
    super(ERROR_CODE, message);
  }

  /** The exception for a document that enters the conversation at the place of {@code origin}. */
  static UnsupportedDocumentReferenceException in(AgentDocumentOrigin origin, Document document) {
    return in(
        switch (origin) {
          case AgentDocumentOrigin.UserMessage ignored -> "the user prompt";
          case AgentDocumentOrigin.Event ignored -> "an event";
          case AgentDocumentOrigin.ToolCall toolCall ->
              StringUtils.isBlank(toolCall.toolName())
                  ? "the result of a tool"
                  : "the result of the tool '%s'".formatted(toolCall.toolName());
        },
        document);
  }

  private static UnsupportedDocumentReferenceException in(String source, Document document) {
    return new UnsupportedDocumentReferenceException(
        "Only Camunda documents can be passed to the AI Agent, but %s contains %s."
            .formatted(source, kind(document.reference())));
  }

  private static String kind(@Nullable DocumentReference reference) {
    return switch (reference) {
      case ExternalDocumentReference ignored -> "an external document";
      case InlineDocumentReference ignored -> "an inline document";
      case null, default -> "a document of an unsupported type";
    };
  }
}
