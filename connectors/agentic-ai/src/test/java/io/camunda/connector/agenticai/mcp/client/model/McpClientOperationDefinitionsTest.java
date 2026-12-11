/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.mcp.client.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class McpClientOperationDefinitionsTest {

  @Test
  void callToolTreatsNullArgumentsAsEmpty() {
    final var operation = McpClientOperationDefinitions.callTool("aTool", null);

    assertThat(operation.params())
        .containsEntry("name", "aTool")
        .containsEntry("arguments", Map.of());
  }
}
