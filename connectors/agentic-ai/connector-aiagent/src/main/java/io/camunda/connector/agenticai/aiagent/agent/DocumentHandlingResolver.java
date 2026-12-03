/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import io.camunda.connector.agenticai.aiagent.document.DocumentExpander;
import io.camunda.connector.agenticai.aiagent.document.ObjectHandleRenderer;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;

/**
 * Resolves the document handling of an agent instance. It builds the handlings from the beans of
 * the auto-configuration, so that a replaced bean, such as the {@link
 * ToolCallResultDocumentExtractor}, takes effect in the handling.
 */
public class DocumentHandlingResolver {

  private final DocumentHandling tracked;
  private final DocumentHandling untracked;

  public DocumentHandlingResolver(
      ObjectHandleRenderer objectHandleRenderer,
      ToolCallResultDocumentExtractor documentExtractor,
      ToolCallResultsInputBuilder toolCallResultsInputBuilder,
      DocumentExpander documentExpander) {
    this.tracked =
        new TrackedDocumentHandling(
            objectHandleRenderer, toolCallResultsInputBuilder, documentExpander);
    this.untracked = new UntrackedDocumentHandling(documentExtractor, toolCallResultsInputBuilder);
  }

  /**
   * The document handling of the agent instance of {@code agentContext}, by whether the instance
   * {@link AgentContext#tracksDocuments() tracks its documents}. The request handler resolves it
   * once per job and hands it to the steps of the job.
   */
  public DocumentHandling resolve(AgentContext agentContext) {
    return agentContext.tracksDocuments() ? tracked : untracked;
  }
}
