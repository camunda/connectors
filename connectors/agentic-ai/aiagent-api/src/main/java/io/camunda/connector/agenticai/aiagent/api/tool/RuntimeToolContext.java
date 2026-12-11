/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.tool;

import io.camunda.connector.agenticai.aiagent.model.AgentFeatures;
import io.camunda.connector.agenticai.aiagent.model.AgentInstanceKey;
import io.camunda.connector.agenticai.common.annotation.Experimental;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.outbound.JobContext;
import java.util.Optional;

/**
 * What a runtime tool knows about the agent it runs for, as of a call. It has no member for the
 * conversation; the raw job variables of {@link #jobContext()} are outside this contract. The
 * context is read-only and safe to read from several threads. The framework implements this
 * interface and may add methods in a later release. {@link Experimental}, see {@link RuntimeTool}.
 */
@Experimental
public interface RuntimeToolContext {

  /**
   * The job of the agent: the process, element and tenant it runs in. The raw variables of the job
   * are the job input, which includes the persisted state of the agent, and are not part of this
   * contract.
   */
  JobContext jobContext();

  /**
   * The document factory of the job: it creates and resolves documents in the document store of the
   * physical tenant of the job. A created document becomes known to the agent when the tool returns
   * it in its result.
   */
  DocumentFactory documentFactory();

  /** The key of the agent instance, empty before the engine created it. */
  Optional<AgentInstanceKey> agentInstanceKey();

  /** Whether the agent instance was created with the feature, see {@link AgentFeatures}. */
  boolean supports(String feature);

  /**
   * Whether the agent instance tracks its documents (the documents feature). A tool that takes a
   * document or returns a document effect must be enabled only when this is true, see {@link
   * RuntimeTool#isEnabled}.
   */
  boolean tracksDocuments();

  /** The documents the agent knows as of the call. */
  RuntimeToolDocuments documents();
}
