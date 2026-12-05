/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.mcp.client.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.agenticai.mcp.client.configuration.McpClientConfigurationProperties.McpClientConfiguration.McpClientType;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class McpClientConfigurationPropertiesTest {

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class))
          .withUserConfiguration(PropertiesConfiguration.class);

  @Test
  void derivesTypeFromTransportOfConfigurationWithoutType() {
    contextRunner
        .withPropertyValues(
            "camunda.connector.agenticai.mcp.client.clients.filesystem.stdio.command=npx",
            "camunda.connector.agenticai.mcp.client.clients.filesystem.stdio.args[0]=server",
            "camunda.connector.agenticai.mcp.client.clients.filesystem.stdio.log-events=true",
            "camunda.connector.agenticai.mcp.client.clients.remote.sse.url=http://localhost:1234/sse",
            "camunda.connector.agenticai.mcp.client.clients.remote.sse.log-requests=true")
        .run(context -> {
          assertThat(context).hasNotFailed();

          final var clients = context.getBean(McpClientConfigurationProperties.class).clients();
          assertThat(clients.get("filesystem").type()).isEqualTo(McpClientType.STDIO);
          assertThat(clients.get("remote").type()).isEqualTo(McpClientType.SSE);
        });
  }

  @Test
  void failsWhenTypeIsMissingAndMultipleTransportsAreConfigured() {
    contextRunner
        .withPropertyValues(
            "camunda.connector.agenticai.mcp.client.clients.ambiguous.stdio.command=npx",
            "camunda.connector.agenticai.mcp.client.clients.ambiguous.sse.url=http://localhost:1234/sse")
        .run(context ->
            assertThat(context)
                .getFailure()
                .rootCause()
                .hasMessageContaining("MCP client type must not be null"));
  }

  @EnableConfigurationProperties(McpClientConfigurationProperties.class)
  static class PropertiesConfiguration {}
}
