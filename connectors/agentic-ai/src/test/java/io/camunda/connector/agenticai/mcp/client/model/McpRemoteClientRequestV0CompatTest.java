/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.mcp.client.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.agenticai.mcp.client.model.McpClientOperation.McpMethod;
import io.camunda.connector.agenticai.mcp.client.model.McpConnectorModeConfiguration.StandaloneModeConfiguration;
import io.camunda.connector.agenticai.mcp.client.model.McpConnectorModeConfiguration.ToolModeConfiguration;
import io.camunda.connector.agenticai.mcp.client.model.McpRemoteClientTransportConfiguration.SseHttpMcpRemoteClientTransportConfiguration;
import io.camunda.connector.agenticai.mcp.client.model.McpRemoteClientTransportConfiguration.StreamableHttpMcpRemoteClientTransportConfiguration;
import io.camunda.connector.agenticai.mcp.client.model.auth.NoAuthentication;
import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.runtime.test.outbound.OutboundConnectorContextBuilder;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class McpRemoteClientRequestV0CompatTest {

  @Test
  void keepsConnectorModeFiltersWhenV0ToolsAreAlsoSet() {
    final var request =
        bind(
            """
            {
              "data": {
                "transport": { "type": "http", "http": { "url": "http://localhost:1234/mcp" } },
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
            io.camunda.connector.agenticai.mcp.client.model.McpConnectorModeConfiguration
                .ToolModeConfiguration.class,
            toolMode ->
                assertThat(toolMode.toolModeFilters().tools().included())
                    .containsExactly("fromMode"));
  }

  @Test
  void mapsV0ConnectionToCachedSseTransport() {
    final var request =
        bind(
            """
            {
              "data": {
                "connection": { "sseUrl": "http://localhost:1234/sse" },
                "operation": { "method": "tools/list" }
              }
            }
            """);

    assertThat(request.data().transport())
        .isInstanceOfSatisfying(
            SseHttpMcpRemoteClientTransportConfiguration.class,
            transport -> {
              assertThat(transport.sse().url()).isEqualTo("http://localhost:1234/sse");
              assertThat(transport.sse().headers()).isNull();
              assertThat(transport.sse().timeout()).isNull();
              assertThat(transport.sse().authentication()).isInstanceOf(NoAuthentication.class);
            });
    assertThat(request.data().options().clientCache()).isTrue();
    assertThat(request.data().connectorMode()).isInstanceOf(ToolModeConfiguration.class);
    assertThat(request.data().connectorMode().toMcpClientOperation().method())
        .isEqualTo(McpMethod.LIST_TOOLS);
  }

  @Test
  void mapsV0ConnectionHeadersTimeoutAndToolFilters() {
    final var request =
        bind(
            """
            {
              "data": {
                "connection": {
                  "sseUrl": "http://localhost:1234/sse",
                  "headers": { "X-Api-Key": "secret" },
                  "timeout": "PT30S"
                },
                "tools": { "included": ["toolA"] },
                "operation": {
                  "method": "tools/call",
                  "params": { "name": "toolA", "arguments": { "a": 1 } }
                }
              }
            }
            """);

    assertThat(request.data().transport())
        .isInstanceOfSatisfying(
            SseHttpMcpRemoteClientTransportConfiguration.class,
            transport -> {
              assertThat(transport.sse().headers())
                  .containsExactly(Map.entry("X-Api-Key", "secret"));
              assertThat(transport.sse().timeout()).isEqualTo(Duration.ofSeconds(30));
            });

    final var operation = request.data().connectorMode().toMcpClientOperation();
    assertThat(operation.method()).isEqualTo(McpMethod.CALL_TOOL);
    assertThat(operation.params())
        .containsExactly(Map.entry("name", "toolA"), Map.entry("arguments", Map.of("a", 1)));
    assertThat(request.data().connectorMode())
        .isInstanceOfSatisfying(
            ToolModeConfiguration.class,
            toolMode ->
                assertThat(toolMode.toolModeFilters().tools())
                    .isEqualTo(new McpClientToolsFilterConfiguration(List.of("toolA"), null)));
  }

  @Test
  void failsValidationWhenV0SseUrlIsBlank() {
    assertThatThrownBy(() ->
            bind(
                """
                {
                  "data": {
                    "connection": { "sseUrl": " " },
                    "operation": { "method": "tools/list" }
                  }
                }
                """))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("data.transport.sse.url");
  }

  @Test
  void prefersTransportAndOptionsOverV0Connection() {
    final var request =
        bind(
            """
            {
              "data": {
                "transport": {
                  "type": "http",
                  "http": { "url": "http://localhost:1234/mcp" }
                },
                "options": { "clientCache": false },
                "connection": { "sseUrl": "http://localhost:1234/sse" },
                "connectorMode": {
                  "type": "aiAgentTool",
                  "toolOperation": { "method": "tools/list" }
                }
              }
            }
            """);

    assertThat(request.data().transport())
        .isInstanceOf(StreamableHttpMcpRemoteClientTransportConfiguration.class);
    assertThat(request.data().options().clientCache()).isFalse();
  }

  @Test
  void keepsStandaloneModeFiltersWhenV0ToolsAreAlsoSet() {
    final var request =
        bind(
            """
            {
              "data": {
                "transport": { "type": "http", "http": { "url": "http://localhost:1234/mcp" } },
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
                "transport": { "type": "http", "http": { "url": "http://localhost:1234/mcp" } },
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
                    "connection": { "sseUrl": "http://localhost:1234/sse" },
                    "tools": { "included": ["toolA"] }
                  }
                }
                """))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("data.connectorMode");
  }

  private McpRemoteClientRequest bind(String variables) {
    return OutboundConnectorContextBuilder.create()
        .variables(variables)
        .build()
        .bindVariables(McpRemoteClientRequest.class);
  }
}
