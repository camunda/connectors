/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.common.jsonschema.JsonSchemaLimits;
import io.camunda.connector.api.error.ConnectorException;

/** The schema limits for the input schema of a tool. */
final class ToolInputSchemaLimits {

  private ToolInputSchemaLimits() {}

  /**
   * Checks the input schema of the tool against the limits of {@link
   * JsonSchemaLimits#requireWithinLimits}.
   *
   * @throws ConnectorException with code {@code TOOL_INPUT_SCHEMA_INVALID} and a message that names
   *     the tool, when the input schema is over a limit
   */
  static void requireWithinLimits(ToolDefinition toolDefinition) {
    try {
      JsonSchemaLimits.requireWithinLimits(
          "The input schema of the tool '%s'".formatted(toolDefinition.name()),
          toolDefinition.inputSchema());
    } catch (IllegalArgumentException e) {
      throw new ConnectorException(
          AgentErrorCodes.ERROR_CODE_TOOL_INPUT_SCHEMA_INVALID, e.getMessage(), e);
    }
  }
}
