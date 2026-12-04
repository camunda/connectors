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
 * Registers the MCP Client for the job type of version 0 element templates and delegates to {@link
 * McpClientFunction}.
 *
 * @deprecated Only exists on 8.8 to keep process models with version 0 element templates working.
 *     Use {@link McpClientFunction} instead.
 */
@Deprecated(forRemoval = true)
@OutboundConnector(
    name = "MCP Client (v0)",
    inputVariables = {"data"},
    type = "io.camunda.agenticai:mcpclient:0")
public class McpClientV0Function implements OutboundConnectorFunction {

  private final McpClientFunction delegate;

  public McpClientV0Function(McpClientFunction delegate) {
    this.delegate = delegate;
  }

  @Override
  public McpClientResult execute(OutboundConnectorContext context) {
    return delegate.execute(context);
  }
}
