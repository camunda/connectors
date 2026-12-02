/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.mcp.client.framework.mcpsdk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
import io.camunda.connector.agenticai.mcp.client.configuration.McpClientConfigurationProperties.AuthenticationConfiguration;
import io.camunda.connector.agenticai.mcp.client.configuration.McpClientConfigurationProperties.AuthenticationConfiguration.AuthenticationType;
import io.camunda.connector.agenticai.mcp.client.configuration.McpClientConfigurationProperties.McpClientConfiguration;
import io.camunda.connector.agenticai.mcp.client.configuration.McpClientConfigurationProperties.McpClientConfiguration.McpClientType;
import io.camunda.connector.agenticai.mcp.client.configuration.McpClientConfigurationProperties.SseHttpMcpClientTransportConfiguration;
import io.camunda.connector.agenticai.mcp.client.configuration.McpClientConfigurationProperties.StreamableHttpMcpClientTransportConfiguration;
import io.camunda.connector.agenticai.mcp.client.filters.AllowDenyList;
import io.camunda.connector.agenticai.mcp.client.framework.bootstrap.McpClientHeadersSupplierFactory;
import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class McpSdkClientFactoryProxyTest {

  private static final AuthenticationConfiguration NO_AUTHENTICATION =
      new AuthenticationConfiguration(AuthenticationType.NONE, null, null, null);

  private final McpClientHeadersSupplierFactory headersSupplierFactory =
      new McpClientHeadersSupplierFactory(mock(OAuthClientCredentialsTokenResolver.class));

  @Test
  void streamableHttpTransportRoutesThroughConfiguredProxy() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}")) {
      final var client =
          factory(fakeProxy)
              .createClient(
                  "client-id",
                  configuration(
                      McpClientType.HTTP,
                      new StreamableHttpMcpClientTransportConfiguration(
                          "http://192.0.2.1:1/mcp",
                          Map.of(),
                          NO_AUTHENTICATION,
                          Duration.ofSeconds(1)),
                      null));

      try (client) {
        listToolsIgnoringFailure(client);
      }

      assertThat(
              fakeProxy.awaitRequestLineContaining("http://192.0.2.1:1/mcp", Duration.ofSeconds(3)))
          .isTrue();
    }
  }

  @Test
  void streamableHttpsTransportOpensConnectTunnelThroughConfiguredProxy() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}")) {
      final var client =
          factory(fakeProxy)
              .createClient(
                  "client-id",
                  configuration(
                      McpClientType.HTTP,
                      new StreamableHttpMcpClientTransportConfiguration(
                          "https://192.0.2.1:1/mcp",
                          Map.of(),
                          NO_AUTHENTICATION,
                          Duration.ofSeconds(1)),
                      null));

      try (client) {
        listToolsIgnoringFailure(client);
      }

      assertThat(fakeProxy.awaitRequestLineContaining("CONNECT 192.0.2.1:1", Duration.ofSeconds(3)))
          .isTrue();
    }
  }

  @Test
  void sseTransportRoutesThroughConfiguredProxy() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}")) {
      final var client =
          factory(fakeProxy)
              .createClient(
                  "client-id",
                  configuration(
                      McpClientType.SSE,
                      null,
                      new SseHttpMcpClientTransportConfiguration(
                          "http://192.0.2.1:1/sse",
                          Map.of(),
                          NO_AUTHENTICATION,
                          Duration.ofSeconds(1))));

      try (client) {
        listToolsIgnoringFailure(client);
      }

      assertThat(
              fakeProxy.awaitRequestLineContaining("http://192.0.2.1:1/sse", Duration.ofSeconds(3)))
          .isTrue();
    }
  }

  private McpSdkClientFactory factory(FakeProxyServer fakeProxy) {
    return new McpSdkClientFactory(
        new ObjectMapper(),
        new AgenticAiHttpProxySupport(fakeProxy.toProxyConfiguration())
            .getJdkHttpClientProxyConfigurator(),
        headersSupplierFactory);
  }

  private static McpClientConfiguration configuration(
      McpClientType type,
      StreamableHttpMcpClientTransportConfiguration http,
      SseHttpMcpClientTransportConfiguration sse) {
    return new McpClientConfiguration(
        true,
        type,
        null,
        http,
        sse,
        Duration.ofMillis(500),
        Duration.ofMillis(500),
        Duration.ofMillis(500));
  }

  private static void listToolsIgnoringFailure(
      io.camunda.connector.agenticai.mcp.client.execution.McpClientDelegate client) {
    try {
      client.listTools(AllowDenyList.allowingEverything(), null);
    } catch (RuntimeException expected) {
      // the fake proxy does not speak MCP, only the recorded request line matters
    }
  }
}
