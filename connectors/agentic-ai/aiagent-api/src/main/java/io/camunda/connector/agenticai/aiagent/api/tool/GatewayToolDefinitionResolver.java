/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.tool;

import io.camunda.connector.agenticai.aiagent.model.tool.AdHocToolElement;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolDefinition;
import io.camunda.connector.agenticai.common.tool.GatewayToolConstants;
import java.util.List;

/**
 * Given a list of elements identified as root activities within an ad-hoc sub-process, resolves
 * gateway activities which are not an individual tool but rather a gateway for a set of tools. Most
 * prominent use-case is MCP.
 *
 * <p>This resolver's responsibility is to identify supported gateway activities and to map them to
 * a gateway tool definition which can be handled by a matching {@link
 * io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolHandler}.
 */
public interface GatewayToolDefinitionResolver {
  /** The name of the extension property that sets the gateway type of an element. */
  String GATEWAY_TYPE_EXTENSION = GatewayToolConstants.GATEWAY_TYPE_EXTENSION;

  /**
   * Resolves the gateway tool definitions for the supported elements.
   *
   * @param elements the root activities of the ad-hoc sub-process
   * @return a gateway tool definition for each supported element, or an empty list
   */
  List<GatewayToolDefinition> resolveGatewayToolDefinitions(List<AdHocToolElement> elements);
}
