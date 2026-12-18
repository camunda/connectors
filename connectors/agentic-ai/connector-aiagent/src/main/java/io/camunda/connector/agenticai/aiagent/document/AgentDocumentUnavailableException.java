/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.document;

import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;

/**
 * Reading the content of a document that the expansion restored for a model call answered 404: the
 * document is not in its store. The model call catches it, also when a provider wrapped it in
 * another exception.
 */
public class AgentDocumentUnavailableException extends RuntimeException {

  private final AgentDocumentId documentId;

  public AgentDocumentUnavailableException(AgentDocumentId documentId, Throwable cause) {
    super(
        "The content of document '%s' is not available in its document store."
            .formatted(documentId.value()),
        cause);
    this.documentId = documentId;
  }

  public AgentDocumentId documentId() {
    return documentId;
  }
}
