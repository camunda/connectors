/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.tool;

import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * What a {@link GatewayToolHandler} returns when it starts the tool discovery of its gateway tools.
 *
 * @param state the whole new value of the entry of the agent context {@code properties} under the
 *     {@link GatewayToolHandler#type()} of the handler; the agent replaces the entry with it and
 *     never merges, also when the map is empty. Null to keep the entry as it is.
 * @param toolDiscoveryToolCalls the tool calls that discover the tools, empty when there is nothing
 *     to discover
 */
public record GatewayToolDiscoveryInitiationResult(
    @Nullable Map<String, Object> state, List<ToolCall> toolDiscoveryToolCalls) {}
