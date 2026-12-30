/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.tool;

import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;

/**
 * A tool that a gateway tool handler found for one of its elements.
 *
 * @param elementId the id of the BPMN element that the tool comes from
 * @param definition the definition of the tool, without gateway metadata; the agent adds it when it
 *     stores the definition
 */
public record DiscoveredGatewayTool(String elementId, ToolDefinition definition) {}
