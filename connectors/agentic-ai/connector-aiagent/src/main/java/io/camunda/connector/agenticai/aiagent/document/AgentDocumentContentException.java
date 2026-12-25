/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.document;

import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import org.jspecify.annotations.Nullable;

/**
 * The content of a document that the expansion restored for a model call cannot be sent to the
 * model. It names the agent document. The cause is the failure of the read, when there is one.
 */
public abstract class AgentDocumentContentException extends RuntimeException {

  private final AgentDocumentId documentId;

  protected AgentDocumentContentException(
      AgentDocumentId documentId, String message, @Nullable Throwable cause) {
    super(message, cause);
    this.documentId = documentId;
  }

  public AgentDocumentId documentId() {
    return documentId;
  }
}
