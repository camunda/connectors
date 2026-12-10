/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.tool.runtime;

import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolContext;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolDocuments;
import io.camunda.connector.agenticai.aiagent.document.DocumentRestorer;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.model.AgentInstanceKey;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.outbound.JobContext;
import java.util.List;
import java.util.Optional;

/**
 * The context of a runtime tool call, built from the execution context and the agent context of the
 * call site. It exposes only the members of {@link RuntimeToolContext}, so a tool reaches neither
 * of the two records.
 */
final class RuntimeToolContextImpl implements RuntimeToolContext {

  private final AgentExecutionContext executionContext;
  private final AgentContext agentContext;

  RuntimeToolContextImpl(AgentExecutionContext executionContext, AgentContext agentContext) {
    this.executionContext = executionContext;
    this.agentContext = agentContext;
  }

  @Override
  public JobContext jobContext() {
    return executionContext.jobContext();
  }

  @Override
  public DocumentFactory documentFactory() {
    return executionContext.documentFactory();
  }

  @Override
  public Optional<AgentInstanceKey> agentInstanceKey() {
    return Optional.ofNullable(agentContext.agentInstanceKey());
  }

  @Override
  public boolean supports(String feature) {
    return agentContext.supports(feature);
  }

  @Override
  public boolean tracksDocuments() {
    return agentContext.tracksDocuments();
  }

  @Override
  public RuntimeToolDocuments documents() {
    return new Documents();
  }

  private final class Documents implements RuntimeToolDocuments {

    @Override
    public Optional<Document> get(AgentDocumentId id) {
      return new DocumentRestorer(executionContext.documentFactory())
          .restore(agentContext.documents(), id);
    }

    @Override
    public List<AgentDocumentId> ids() {
      return agentContext.documents().all().stream().map(AgentDocument::id).toList();
    }
  }
}
