/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.tool;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The gateway that owns a tool: the {@code type} of its gateway tool handler and the BPMN {@code
 * elementId} that runs it.
 */
public record GatewayToolMetadata(String type, String elementId) {

  /**
   * The tool definition {@code metadata} entry that names this gateway, as {@link
   * ToolDefinition#gateway()} reads it.
   */
  public Map<String, Object> toToolMetadata() {
    final var gateway = new LinkedHashMap<String, Object>();
    gateway.put("type", type);
    gateway.put("elementId", elementId);
    return Map.of(ToolDefinition.GATEWAY_METADATA_KEY, gateway);
  }
}
