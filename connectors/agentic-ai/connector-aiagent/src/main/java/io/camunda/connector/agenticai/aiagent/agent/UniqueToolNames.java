/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.api.error.ConnectorException;
import java.util.HashSet;
import java.util.List;

/** The names of the tools that an agent offers are unique. */
final class UniqueToolNames {

  private UniqueToolNames() {}

  /**
   * Checks that no two of the tools have the same name, whatever owns them: the process, a gateway
   * or a runtime tool.
   *
   * @throws ConnectorException with code {@code TOOL_NAME_CONFLICT} and a message that names the
   *     tool, when two tools have the same name
   */
  static void requireUnique(List<ToolDefinition> toolDefinitions) {
    final var names = new HashSet<String>();
    toolDefinitions.stream()
        .map(ToolDefinition::name)
        .filter(name -> !names.add(name))
        .findFirst()
        .ifPresent(name -> {
          throw new ConnectorException(
              AgentErrorCodes.ERROR_CODE_TOOL_NAME_CONFLICT,
              "Tool name conflict: more than one tool of the AI Agent has the name '%s'. Rename the tool in the process."
                  .formatted(name));
        });
  }
}
