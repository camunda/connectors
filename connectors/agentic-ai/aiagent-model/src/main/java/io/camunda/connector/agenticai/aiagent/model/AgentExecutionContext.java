/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model;

import io.camunda.connector.agenticai.aiagent.model.request.PromptConfiguration.UserPromptConfiguration;
import io.camunda.connector.agenticai.aiagent.model.tool.AdHocToolElement;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.outbound.JobContext;
import java.util.List;

/** The input of one agent invocation, read from the job. */
public interface AgentExecutionContext {
  /**
   * Job context containing job-specific metadata (such as the element key).
   *
   * @return the job context
   */
  JobContext jobContext();

  /**
   * The document factory of the job. It resolves and creates documents in the document store of the
   * physical tenant of the job.
   *
   * @return the document factory
   */
  DocumentFactory documentFactory();

  /**
   * The agent instance features (see {@link AgentFeatures}) that a new agent instance of this
   * execution gets. An existing agent instance keeps the features it was created with.
   *
   * @return the features of a new agent instance
   */
  List<String> newInstanceFeatures();

  /**
   * Initial agent context object read from input variables, before further processing.
   *
   * @return the initial agent context
   */
  AgentContext initialAgentContext();

  /**
   * Initial tool call results read from input variables, before further processing.
   *
   * @return the initial tool call results
   */
  List<ToolCallResult> initialToolCallResults();

  /**
   * The tool elements of the ad-hoc sub-process, which the agent resolves into tool definitions.
   *
   * @return the tool elements
   */
  List<AdHocToolElement> toolElements();

  /**
   * Per-invocation user prompt (invocation input, not static configuration).
   *
   * @return the user prompt
   */
  UserPromptConfiguration userPrompt();

  /**
   * Static per-invocation configuration.
   *
   * @return the agent configuration
   */
  AgentConfiguration configuration();
}
