/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.tool;

import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.common.annotation.Experimental;
import io.camunda.connector.api.document.Document;
import java.util.List;
import java.util.Optional;

/**
 * The documents the agent knows as of a call, a snapshot that does not change while the call is
 * executed. Read-only and safe to read from several threads. {@link Experimental}, see {@link
 * RuntimeTool}.
 */
@Experimental
public interface RuntimeToolDocuments {

  /**
   * The document with this id, such as the value of a document parameter of the call, restored with
   * the document factory of the job. A result can hold the document.
   *
   * @return empty when the agent does not know the id
   */
  Optional<Document> get(AgentDocumentId id);

  /** The ids of the documents the agent knows, in registration order. */
  List<AgentDocumentId> ids();
}
