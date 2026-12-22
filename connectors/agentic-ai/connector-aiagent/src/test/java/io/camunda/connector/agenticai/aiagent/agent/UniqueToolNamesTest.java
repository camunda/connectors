/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolMetadata;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.api.error.ConnectorException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class UniqueToolNamesTest {

  private static ToolDefinition tool(String name) {
    return new ToolDefinition(name, null, Map.of());
  }

  @Test
  void acceptsToolsWithDistinctNames() {
    assertThatCode(() ->
            UniqueToolNames.requireUnique(
                List.of(
                    tool("lookup"),
                    tool("MCP_files___read")
                        .withMetadata(
                            new GatewayToolMetadata("mcpClient", "files").toToolMetadata()),
                    ToolDefinition.runtime("acme_lookup", null, Map.of()))))
        .doesNotThrowAnyException();
  }

  @Test
  void rejectsAProcessToolWithTheNameOfAGatewayTool() {
    assertThatThrownBy(() ->
            UniqueToolNames.requireUnique(
                List.of(
                    tool("sandbox_exec")
                        .withMetadata(
                            new GatewayToolMetadata("sandbox", "sandbox1").toToolMetadata()),
                    tool("sandbox_exec"))))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e -> {
              org.assertj.core.api.Assertions.assertThat(e.getErrorCode())
                  .isEqualTo(AgentErrorCodes.ERROR_CODE_TOOL_NAME_CONFLICT);
              org.assertj.core.api.Assertions.assertThat(e.getMessage())
                  .contains("conflict", "'sandbox_exec'", "Rename the tool");
            });
  }

  @Test
  void rejectsAProcessToolWithTheNameOfARuntimeTool() {
    assertThatThrownBy(() ->
            UniqueToolNames.requireUnique(
                List.of(
                    tool("acme_lookup"), ToolDefinition.runtime("acme_lookup", null, Map.of()))))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e ->
                org.assertj.core.api.Assertions.assertThat(e.getErrorCode())
                    .isEqualTo(AgentErrorCodes.ERROR_CODE_TOOL_NAME_CONFLICT));
  }
}
