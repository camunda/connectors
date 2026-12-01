/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.tools.schema.model.AdHocToolsSchemaResponse;
import io.camunda.connector.api.error.ConnectorException;

public interface AgentToolsResolver {
  /**
   * Loads tool definitions for the given execution context.
   *
   * @throws ConnectorException when the input schema of a tool is over a limit of the tool input
   *     schemas, or has a document type where no document parameter can sit
   */
  AdHocToolsSchemaResponse loadAdHocToolsSchema(AgentExecutionContext executionContext);

  /**
   * Updates tool definitions after the agent detected a process definition migration, potentially
   * introducing changes in tools. The reloaded tool definitions are checked as {@link
   * #loadAdHocToolsSchema} does.
   */
  AgentContext updateToolDefinitions(
      AgentExecutionContext executionContext, AgentContext agentContext);
}
