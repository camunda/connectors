/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.mcp.client;

import io.camunda.connector.agenticai.mcp.client.model.result.McpClientResult;
import io.camunda.connector.api.annotation.OutboundConnector;
import io.camunda.connector.api.outbound.OutboundConnectorContext;
import io.camunda.connector.api.outbound.OutboundConnectorFunction;

/**
 * Registers the MCP Remote Client for the job type of version 0 element templates and delegates to
 * {@link McpRemoteClientFunction}.
 *
 * @deprecated Only exists on 8.8 to keep process models with version 0 element templates working.
 *     Use {@link McpRemoteClientFunction} instead.
 */
@Deprecated(forRemoval = true)
@OutboundConnector(
    name = "MCP Remote Client (v0)",
    inputVariables = {"data"},
    type = "io.camunda.agenticai:mcpremoteclient:0")
public class McpRemoteClientV0Function implements OutboundConnectorFunction {

  private final McpRemoteClientFunction delegate;

  public McpRemoteClientV0Function(McpRemoteClientFunction delegate) {
    this.delegate = delegate;
  }

  @Override
  public McpClientResult execute(OutboundConnectorContext context) {
    return delegate.execute(context);
  }
}
