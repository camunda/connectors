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

public interface AgentToolsResolver {
  /** Loads tool definitions for the given execution context. */
  AdHocToolsSchemaResponse loadAdHocToolsSchema(AgentExecutionContext executionContext);

  /**
   * Updates tool definitions after the agent detected a process definition migration, potentially
   * introducing changes in tools.
   *
   * @throws io.camunda.connector.api.error.ConnectorException with code {@code
   *     MIGRATION_GATEWAY_TOOL_DEFINITIONS_CHANGED} if a gateway tool was added or removed, with
   *     code {@code MIGRATION_MISSING_TOOLS} if a tool of the process was removed or renamed, or
   *     with code {@code TOOL_NAME_CONFLICT} if a new tool has the name of a stored gateway tool or
   *     of another new tool
   */
  AgentContext updateToolDefinitions(
      AgentExecutionContext executionContext, AgentContext agentContext);
}
