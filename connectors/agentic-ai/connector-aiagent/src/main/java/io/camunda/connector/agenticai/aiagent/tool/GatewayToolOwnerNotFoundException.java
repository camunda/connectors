/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.tool;

import io.camunda.connector.api.error.ConnectorException;

/**
 * A stored tool definition without gateway metadata has no single owner: no gateway tool handler
 * claims it, or more than one does. The job fails with the code {@link #ERROR_CODE}.
 */
public class GatewayToolOwnerNotFoundException extends ConnectorException {

  public static final String ERROR_CODE = "GATEWAY_TOOL_OWNER_NOT_FOUND";

  public GatewayToolOwnerNotFoundException(String toolName) {
    super(
        ERROR_CODE,
        "The AI Agent cannot find the element that provides the tool '%s'. Check that the process still defines the tool."
            .formatted(toolName));
  }
}
