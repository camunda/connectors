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
import io.camunda.connector.agenticai.aiagent.model.document.DocumentHandling;

/**
 * The document flows of agent instances, built from the beans of the auto-configuration, so that a
 * replaced bean, such as the {@link ToolCallResultDocumentExtractor}, takes effect in the flow.
 */
public class DocumentFlows {

  private final DocumentFlow tracked;
  private final DocumentFlow untracked;

  public DocumentFlows(
      ObjectHandleRenderer objectHandleRenderer,
      ToolCallResultDocumentExtractor documentExtractor,
      ToolCallResultsInputBuilder toolCallResultsInputBuilder,
      DocumentExpander documentExpander) {
    this.tracked =
        new TrackedDocumentFlow(
            objectHandleRenderer, toolCallResultsInputBuilder, documentExpander);
    this.untracked = new UntrackedDocumentFlow(documentExtractor, toolCallResultsInputBuilder);
  }

  /**
   * The document flow of the agent instance of {@code agentContext}, by its {@link
   * AgentContext#documentHandling() document handling}. The request handler resolves it once per
   * job and hands it to the steps of the job.
   */
  public DocumentFlow of(AgentContext agentContext) {
    return switch (agentContext.documentHandling()) {
      case DocumentHandling.Tracked ignored -> tracked;
      case DocumentHandling.Untracked ignored -> untracked;
    };
  }
}
