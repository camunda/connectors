/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.tool;

import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import java.util.List;

/**
 * The result of {@link GatewayToolHandler#initiateToolDiscovery}.
 *
 * @param agentContext the agent context, with the changes that the handler made to it
 * @param toolDiscoveryToolCalls the tool calls that discover the tools of the gateways, or an empty
 *     list when there is nothing to discover
 */
public record GatewayToolDiscoveryInitiationResult(
    AgentContext agentContext, List<ToolCall> toolDiscoveryToolCalls) {}
