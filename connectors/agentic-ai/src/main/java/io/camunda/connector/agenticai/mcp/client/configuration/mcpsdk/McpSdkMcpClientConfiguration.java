/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.mcp.client.configuration.mcpsdk;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.mcp.client.configuration.annotation.RuntimeMcpClientFactory;
import io.camunda.connector.agenticai.mcp.client.framework.bootstrap.McpClientHeadersSupplierFactory;
import io.camunda.connector.agenticai.mcp.client.framework.mcpsdk.McpSdkClientFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class McpSdkMcpClientConfiguration {

  @Bean
  @RuntimeMcpClientFactory
  public McpSdkClientFactory mcpSdkMcpClientFactory(
      ObjectMapper objectMapper, McpClientHeadersSupplierFactory headersSupplierFactory) {
    return new McpSdkClientFactory(objectMapper, headersSupplierFactory);
  }
}
