/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.mcp.client.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.camunda.connector.agenticai.mcp.client.model.McpRemoteClientTransportConfiguration.SseHttpMcpRemoteClientTransportConfiguration;
import io.camunda.connector.agenticai.mcp.client.model.McpRemoteClientTransportConfiguration.SseHttpMcpRemoteClientTransportConfiguration.SseHttpMcpRemoteClientConnection;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.Map;
import org.springframework.lang.Nullable;

public record McpRemoteClientRequest(@Valid @NotNull McpRemoteClientRequestData data) {
  public record McpRemoteClientRequestData(
      @Valid @NotNull McpRemoteClientTransportConfiguration transport,
      @Valid McpRemoteClientOptionsConfiguration options,
      @Valid @NotNull McpConnectorModeConfiguration connectorMode) {

    /**
     * Creator method, especially for deserialization, for constructing McpClientRequestData from
     * deprecated structure, where filters are only applicable for MCP tools and not for other
     * connector modes, thus the filter being on this level instead of inside the connector mode.
     *
     * <p>When {@code connection} is set and {@code transport} is null, maps {@code connection} to
     * the SSE transport and sets {@code options.clientCache} to true if {@code options} is null.
     * When {@code operation} is set and {@code connectorMode} is null, maps {@code operation} to
     * the AI agent tool mode.
     *
     * @deprecated This is only used to ensure element templates of version below 2 are still
     *     supported
     */
    @JsonCreator
    @Deprecated(forRemoval = true)
    public static McpRemoteClientRequestData create(
        @JsonProperty("transport") @Valid @NotNull McpRemoteClientTransportConfiguration transport,
        @JsonProperty("options") @Valid McpRemoteClientOptionsConfiguration options,
        @JsonProperty("connectorMode") @Valid @NotNull McpConnectorModeConfiguration connectorMode,
        @JsonProperty("tools") @Valid @Nullable McpClientToolsFilterConfiguration tools,
        @JsonProperty("connection") @Nullable HttpConnectionConfiguration connection,
        @JsonProperty("operation") @Nullable McpClientOperationConfiguration operation) {
      if (transport == null && connection != null) {
        transport =
            new SseHttpMcpRemoteClientTransportConfiguration(
                new SseHttpMcpRemoteClientConnection(
                    null, connection.sseUrl(), connection.headers(), connection.timeout()));
        if (options == null) {
          options = new McpRemoteClientOptionsConfiguration(true);
        }
      }

      if (connectorMode == null && operation != null) {
        connectorMode =
            new McpConnectorModeConfiguration.ToolModeConfiguration(operation, null, null);
      }

      var targetConnectorMode =
          tools == null || connectorMode == null
              ? connectorMode
              : switch (connectorMode) {
                case McpConnectorModeConfiguration.StandaloneModeConfiguration
                        standaloneModeConfiguration
                    when standaloneModeConfiguration.standaloneModeFilters() == null ->
                    new McpConnectorModeConfiguration.StandaloneModeConfiguration(
                        standaloneModeConfiguration.operation(),
                        standaloneModeConfiguration.meta(),
                        new McpClientStandaloneFiltersConfiguration(tools, null, null));
                case McpConnectorModeConfiguration.ToolModeConfiguration toolModeConfiguration
                    when toolModeConfiguration.toolModeFilters() == null ->
                    new McpConnectorModeConfiguration.ToolModeConfiguration(
                        toolModeConfiguration.toolOperation(),
                        toolModeConfiguration.meta(),
                        new McpClientToolModeFiltersConfiguration(tools));
                default -> connectorMode;
              };

      return new McpRemoteClientRequestData(transport, options, targetConnectorMode);
    }

    /**
     * Connection input of version 0 element templates.
     *
     * @deprecated Only exists on 8.8 to keep process models with version 0 element templates
     *     working.
     */
    @Deprecated(forRemoval = true)
    public record HttpConnectionConfiguration(
        String sseUrl, Map<String, String> headers, Duration timeout) {}
  }
}
