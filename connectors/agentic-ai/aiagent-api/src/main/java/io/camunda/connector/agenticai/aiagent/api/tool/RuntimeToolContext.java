/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.tool;

import io.camunda.connector.agenticai.aiagent.model.AgentFeatures;
import io.camunda.connector.agenticai.aiagent.model.AgentInstanceKey;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.common.annotation.Experimental;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.outbound.JobContext;
import java.util.Optional;

/**
 * What a runtime tool knows about its job and its agent instance as of a call. Read-only and safe
 * to read from several threads. The framework implements this interface and may add methods in a
 * later release. {@link Experimental}, see {@link RuntimeTool}.
 */
@Experimental
public interface RuntimeToolContext {

  /**
   * The job of the agent: the process, element and tenant it runs in, and its variables. The
   * variables include the persisted state of the agent, whose shape, such as of the conversation,
   * is not part of this contract.
   */
  JobContext jobContext();

  /** The key of the agent instance, empty before the engine created it. */
  Optional<AgentInstanceKey> agentInstanceKey();

  /**
   * Whether the agent instance was created with the feature, see {@link AgentFeatures}. A tool that
   * takes a document or returns a document effect must be enabled only when the agent instance
   * supports {@link AgentFeatures#DOCUMENTS}, see {@link RuntimeTool#isEnabled}.
   */
  boolean supports(String feature);

  /**
   * The document with this id, such as the value of a document parameter of the call. A result can
   * hold the document.
   *
   * @return empty when the agent does not know the id
   */
  Optional<Document> document(AgentDocumentId id);

  /**
   * The document factory of the job, to create a document. When the agent instance supports {@link
   * AgentFeatures#DOCUMENTS}, a document that the tool returns in its result becomes known to the
   * agent after all calls of the message ran.
   */
  DocumentFactory documentFactory();
}
