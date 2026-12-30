/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import io.camunda.connector.agenticai.aiagent.document.DocumentExpander;
import io.camunda.connector.agenticai.aiagent.document.DocumentMarkerCodec;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentFeatures;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistry;

/**
 * Resolves the document handling of an agent instance. The handlings use the collaborators given to
 * the constructor.
 */
public class DocumentHandlingResolver {

  private final DocumentHandling tracked;
  private final DocumentHandling untracked;

  public DocumentHandlingResolver(
      DocumentMarkerCodec documentMarkerCodec,
      GatewayToolHandlerRegistry gatewayToolHandlers,
      DocumentExpander documentExpander) {
    this.tracked = new TrackedDocumentHandling(documentMarkerCodec, documentExpander);
    this.untracked = new UntrackedDocumentHandling(documentMarkerCodec, gatewayToolHandlers);
  }

  /**
   * The document handling of the agent instance of {@code agentContext}, by whether the instance
   * tracks its documents, the {@link AgentFeatures#DOCUMENTS} feature.
   */
  public DocumentHandling resolve(AgentContext agentContext) {
    return agentContext.supports(AgentFeatures.DOCUMENTS) ? tracked : untracked;
  }
}
