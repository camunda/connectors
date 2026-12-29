/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import java.util.List;

/**
 * What the {@link DocumentHandling} of the agent instance makes of one arrived tool call result
 * besides its stored content. It lives for one job and is never persisted.
 *
 * @param documents the agent documents the result brings into the agent context, ingested with the
 *     call as their origin ({@link AgentDocument#ingest}), to register; empty for an agent instance
 *     that does not track its documents
 * @param documentMessagePairs the XML tag and the document of each document of the result, in
 *     order, for the document message that follows the tool call results of an agent instance that
 *     does not track its documents; empty for one that tracks them
 */
public record ArrivedResultDocuments(
    List<AgentDocument> documents, List<Content> documentMessagePairs) {

  public ArrivedResultDocuments {
    documents = List.copyOf(documents);
    documentMessagePairs = List.copyOf(documentMessagePairs);
  }

  /** No documents: the result of a rejected call, which the agent writes and holds no document. */
  public static ArrivedResultDocuments none() {
    return new ArrivedResultDocuments(List.of(), List.of());
  }
}
