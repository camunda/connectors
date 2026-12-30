/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.tool;

import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import java.util.List;

/**
 * The start of the tool discovery of all gateway tool handlers.
 *
 * @param agentContext the agent context with the state of each handler under its type
 * @param toolDiscoveryToolCalls the discovery tool calls of all handlers, empty when there is
 *     nothing to discover
 */
public record GatewayToolDiscovery(
    AgentContext agentContext, List<ToolCall> toolDiscoveryToolCalls) {}
