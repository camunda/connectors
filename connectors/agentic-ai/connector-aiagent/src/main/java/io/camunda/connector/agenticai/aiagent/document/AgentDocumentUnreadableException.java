/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.document;

import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.api.document.Document;
import org.jspecify.annotations.Nullable;

/**
 * The converter of a model provider cannot convert the content type of a document that the
 * expansion restored for a model call: the type is not one the converter converts, or it is unset.
 * A converter attaches it, from {@link #causeFor(Document)}, as the cause of the exception it
 * throws for that document, which keeps its type, error code and message. The model call catches
 * it, also when a provider wrapped it in another exception.
 */
public final class AgentDocumentUnreadableException extends AgentDocumentContentException {

  private AgentDocumentUnreadableException(AgentDocumentId documentId) {
    super(documentId, "The model provider cannot read the content type of the document.", null);
  }

  /**
   * The cause for the exception of a converter that cannot convert the content type of {@code
   * document}, or {@code null} when the document is not one that the expansion restored for a model
   * call.
   */
  public static @Nullable AgentDocumentUnreadableException causeFor(Document document) {
    return document instanceof RestoredDocument restored
        ? new AgentDocumentUnreadableException(restored.id())
        : null;
  }
}
