/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.mcp.client.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.agenticai.mcp.client.filters.AllowDenyList;
import io.camunda.connector.agenticai.mcp.client.model.McpClientOperation.McpMethod;
import io.camunda.connector.agenticai.mcp.client.model.McpConnectorModeConfiguration.StandaloneModeConfiguration;
import io.camunda.connector.agenticai.mcp.client.model.McpConnectorModeConfiguration.ToolModeConfiguration;
import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.runtime.test.outbound.OutboundConnectorContextBuilder;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class McpClientRequestV0CompatTest {

  @Test
  void mapsV0ListToolsOperationToToolMode() {
    final var request =
        bind(
            """
            {
              "data": {
                "client": { "clientId": "a-mcp-client" },
                "operation": { "method": "tools/list" }
              }
            }
            """);

    assertThat(request.data().client().clientId()).isEqualTo("a-mcp-client");
    assertThat(request.data().connectorMode())
        .isInstanceOfSatisfying(
            ToolModeConfiguration.class,
            toolMode -> {
              assertThat(toolMode.toolOperation().method()).isEqualTo("tools/list");
              assertThat(toolMode.meta()).isNull();
              assertThat(toolMode.toolModeFilters()).isNull();
            });
    assertThat(request.data().connectorMode().toMcpClientOperation())
        .satisfies(operation -> {
          assertThat(operation.method()).isEqualTo(McpMethod.LIST_TOOLS);
          assertThat(operation.params()).isEmpty();
        });
    assertThat(request.data().connectorMode().createFilterOptions()).isEmpty();
  }

  @Test
  void mapsV0CallToolOperationAndToolFiltersToToolMode() {
    final var request =
        bind(
            """
            {
              "data": {
                "client": { "clientId": "a-mcp-client" },
                "tools": { "included": ["toolA", "toolB"], "excluded": ["toolB"] },
                "operation": {
                  "method": "tools/call",
                  "params": { "name": "toolA", "arguments": { "a": 1, "b": "two" } }
                }
              }
            }
            """);

    final var operation = request.data().connectorMode().toMcpClientOperation();
    assertThat(operation.method()).isEqualTo(McpMethod.CALL_TOOL);
    assertThat(operation.params())
        .containsExactly(
            Map.entry("name", "toolA"), Map.entry("arguments", Map.of("a", 1, "b", "two")));

    assertThat(request.data().connectorMode())
        .isInstanceOfSatisfying(
            ToolModeConfiguration.class,
            toolMode ->
                assertThat(toolMode.toolModeFilters().tools())
                    .isEqualTo(
                        new McpClientToolsFilterConfiguration(
                            List.of("toolA", "toolB"), List.of("toolB"))));
    assertThat(request.data().connectorMode().createFilterOptions())
        .hasValueSatisfying(filterOptions -> {
          final AllowDenyList toolFilters = filterOptions.toolFilters();
          assertThat(toolFilters.isPassing("toolA")).isTrue();
          assertThat(toolFilters.isPassing("toolB")).isFalse();
          assertThat(toolFilters.isPassing("toolC")).isFalse();
        });
  }

  @Test
  void prefersConnectorModeOverV0Operation() {
    final var request =
        bind(
            """
            {
              "data": {
                "client": { "clientId": "a-mcp-client" },
                "connectorMode": {
                  "type": "standalone",
                  "operation": { "type": "resources/list" }
                },
                "operation": { "method": "tools/list" }
              }
            }
            """);

    assertThat(request.data().connectorMode()).isInstanceOf(StandaloneModeConfiguration.class);
    assertThat(request.data().connectorMode().toMcpClientOperation().method())
        .isEqualTo(McpMethod.LIST_RESOURCES);
  }

  @Test
  void keepsConnectorModeFiltersWhenV0ToolsAreAlsoSet() {
    final var request =
        bind(
            """
            {
              "data": {
                "client": { "clientId": "a-mcp-client" },
                "connectorMode": {
                  "type": "aiAgentTool",
                  "toolOperation": { "method": "tools/list" },
                  "toolModeFilters": { "tools": { "included": ["fromMode"] } }
                },
                "tools": { "included": ["legacy"] }
              }
            }
            """);

    assertThat(request.data().connectorMode())
        .isInstanceOfSatisfying(
            ToolModeConfiguration.class,
            toolMode ->
                assertThat(toolMode.toolModeFilters().tools().included())
                    .containsExactly("fromMode"));
  }

  @Test
  void keepsStandaloneModeFiltersWhenV0ToolsAreAlsoSet() {
    final var request =
        bind(
            """
            {
              "data": {
                "client": { "clientId": "a-mcp-client" },
                "connectorMode": {
                  "type": "standalone",
                  "operation": { "type": "tools/list" },
                  "standaloneModeFilters": { "tools": { "included": ["fromMode"] } }
                },
                "tools": { "included": ["legacy"] }
              }
            }
            """);

    assertThat(request.data().connectorMode())
        .isInstanceOfSatisfying(
            StandaloneModeConfiguration.class,
            standalone ->
                assertThat(standalone.standaloneModeFilters().tools().included())
                    .containsExactly("fromMode"));
  }

  @Test
  void appliesV0ToolsToStandaloneModeWithoutFilters() {
    final var request =
        bind(
            """
            {
              "data": {
                "client": { "clientId": "a-mcp-client" },
                "connectorMode": {
                  "type": "standalone",
                  "operation": { "type": "tools/list" }
                },
                "tools": { "included": ["legacy"] }
              }
            }
            """);

    assertThat(request.data().connectorMode())
        .isInstanceOfSatisfying(
            StandaloneModeConfiguration.class,
            standalone ->
                assertThat(standalone.standaloneModeFilters().tools().included())
                    .containsExactly("legacy"));
  }

  @Test
  void failsValidationWhenV0ToolFiltersHaveNoOperation() {
    assertThatThrownBy(() ->
            bind(
                """
                {
                  "data": {
                    "client": { "clientId": "a-mcp-client" },
                    "tools": { "included": ["toolA"] }
                  }
                }
                """))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("data.connectorMode");
  }

  private McpClientRequest bind(String variables) {
    return OutboundConnectorContextBuilder.create()
        .variables(variables)
        .build()
        .bindVariables(McpClientRequest.class);
  }
}
