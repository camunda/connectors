/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. Camunda licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.camunda.connector.e2e.agenticai;

import io.camunda.connector.test.utils.DockerImages;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;

/**
 * Starts one mcp-test-server over SSE for the element template version 0 tests, and configures one
 * runtime MCP client for it as 8.8.0 configures it: with an {@code sse} block and without a {@code
 * type}. The tests that use it MUST also pass on 8.8 releases before the MCP SDK, so this
 * configuration uses only properties that these releases know.
 */
@TestConfiguration(proxyBeanMethods = false)
public class McpV0TestServerConfiguration {

  /** The id of the runtime MCP client. */
  private static final String CLIENT_ID = "a-mcp-client-v0";

  private static final int PORT = 12001;

  @Bean
  public GenericContainer<?> mcpV0TestServerContainer() {
    final var container =
        new GenericContainer<>(DockerImages.get("mcp-test-server"))
            .withExposedPorts(PORT)
            .withEnv("SPRING_PROFILES_ACTIVE", "transport-sse");
    container.start();
    return container;
  }

  @Bean
  public McpV0TestServer mcpV0TestServer(
      @Qualifier("mcpV0TestServerContainer") GenericContainer<?> container) {
    return new McpV0TestServer(
        "http://%s:%s/sse".formatted(container.getHost(), container.getMappedPort(PORT)));
  }

  @Bean
  public DynamicPropertyRegistrar mcpV0TestServerClientRegistrar(McpV0TestServer server) {
    return registry ->
        registry.add(
            "camunda.connector.agenticai.mcp.client.clients.%s.sse.url".formatted(CLIENT_ID),
            server::sseUrl);
  }

  /** The SSE URL of the running server, for the runtime client and the remote client tasks. */
  public record McpV0TestServer(String sseUrl) {}
}
