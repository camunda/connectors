/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.tool;

import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import java.util.List;

/**
 * The result of handling the tool discovery results of all gateway tool handlers.
 *
 * @param agentContext the agent context with the discovered tool definitions
 * @param remainingToolCallResults the tool call results that are not tool discovery results
 */
public record GatewayToolDiscoveryResult(
    AgentContext agentContext, List<ToolCallResult> remainingToolCallResults) {}
