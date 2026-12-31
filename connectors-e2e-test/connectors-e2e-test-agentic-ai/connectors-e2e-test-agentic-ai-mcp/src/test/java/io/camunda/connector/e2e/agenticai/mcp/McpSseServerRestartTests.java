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
package io.camunda.connector.e2e.agenticai.mcp;

import static io.camunda.connector.agenticai.mcp.client.model.content.McpTextContent.textContent;
import static io.camunda.connector.e2e.agenticai.BpmnUtil.serviceTasksByType;
import static io.camunda.connector.e2e.agenticai.BpmnUtil.updateInputMappings;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.camunda.connector.agenticai.mcp.client.model.result.McpClientCallToolResult;
import io.camunda.connector.e2e.ZeebeTest;
import io.camunda.connector.e2e.agenticai.BaseAgenticAiTest;
import io.camunda.connector.e2e.agenticai.McpTestServerTransport;
import io.camunda.connector.test.utils.DockerImages;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.process.test.api.CamundaAssert;
import io.camunda.zeebe.model.bpmn.Bpmn;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.GenericContainer;

/**
 * An MCP server on the SSE transport restarts and loses its sessions. The MCP clients of the
 * connectors recover without a restart of the connector runtime: the instance that starts after the
 * restart completes with the result of the tool call, also when the tool call is the first request
 * of its client.
 */
@SlowTest
@TestPropertySource(properties = {"camunda.connector.agenticai.mcp.client.enabled=true"})
@Import(McpSseServerRestartTests.RestartableSseServerConfiguration.class)
class McpSseServerRestartTests extends BaseAgenticAiTest {

  private static final String RUNTIME_CLIENT_ID = "a-mcp-client-sse-restart";
  private static final int SERVER_PORT = 12001;

  @Autowired private GenericContainer<?> restartableSseServer;

  @Test
  void runtimeClientRecoversAfterTheServerRestarts() throws IOException {
    final var deployment = deployModel(bootstrapTestProcess(ClientKind.LOCAL));

    completeInstance(deployment, ClientKind.LOCAL);

    restartServer();

    completeInstance(deployment, ClientKind.LOCAL);
  }

  @Test
  void cachedRemoteClientRecoversAfterTheServerRestarts() throws IOException {
    final var deployment = deployModel(bootstrapTestProcess(ClientKind.REMOTE));

    completeInstance(deployment, ClientKind.REMOTE);

    restartServer();

    completeInstance(deployment, ClientKind.REMOTE);
  }

  private void completeInstance(ZeebeTest deployment, ClientKind clientKind) {
    final var instance = deployment.createInstance(clientKind.startVariables());

    CamundaAssert.assertThat(awaitProcessCompletion(instance).getProcessInstanceEvent())
        .hasVariableSatisfies(
            clientKind.callToolResultVariable,
            McpClientCallToolResult.class,
            result -> assertThat(result).isEqualTo(clientKind.expectedCallToolResult));
  }

  /**
   * Restarts the container of the server, which keeps its host port. The server starts without any
   * of the sessions of the clients.
   */
  private void restartServer() {
    restartableSseServer
        .getDockerClient()
        .restartContainerCmd(restartableSseServer.getContainerId())
        .exec();

    final var httpClient = HttpClient.newHttpClient();
    final var request =
        HttpRequest.newBuilder(URI.create(baseUrl(restartableSseServer) + "/sse")).build();
    await()
        .atMost(Duration.ofMinutes(1))
        .ignoreExceptions()
        .until(() -> {
          final var response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
          response.body().close();
          return response.statusCode() == 200;
        });
  }

  private BpmnModelInstance bootstrapTestProcess(ClientKind clientKind) throws IOException {
    final var bpmnModel =
        Bpmn.readModelFromStream(
            new ClassPathResource("mcp-connectors-standalone.bpmn").getInputStream());

    final var inputMappings = new LinkedHashMap<String, String>();
    switch (clientKind) {
      case LOCAL -> inputMappings.put("data.client.clientId", RUNTIME_CLIENT_ID);
      case REMOTE -> {
        McpTestServerTransport.SSE.applyRemoteConnectorInputMappings(
            inputMappings, baseUrl(restartableSseServer));
        inputMappings.put("data.options.clientCache", "=true");
      }
    }
    serviceTasksByType(bpmnModel, type -> type.startsWith(clientKind.taskTypePrefix))
        .forEach(serviceTask -> updateInputMappings(bpmnModel, serviceTask, inputMappings));

    return bpmnModel;
  }

  private static String baseUrl(GenericContainer<?> container) {
    return "http://%s:%s".formatted(container.getHost(), container.getMappedPort(SERVER_PORT));
  }

  /** The client chain that a process instance runs. The other chain stays untouched. */
  enum ClientKind {
    LOCAL(
        "io.camunda.agenticai:mcpclient",
        "clientCallToolResult",
        new McpClientCallToolResult(
            "echoMeta", List.of(textContent("{\"exampleMetaKey\":\"exampleMetaValue\"}")), false)),
    REMOTE(
        "io.camunda.agenticai:mcpremoteclient",
        "remoteClientCallToolResult",
        new McpClientCallToolResult("add", List.of(textContent("8")), false));

    private final String taskTypePrefix;
    private final String callToolResultVariable;
    private final McpClientCallToolResult expectedCallToolResult;

    ClientKind(
        String taskTypePrefix,
        String callToolResultVariable,
        McpClientCallToolResult expectedCallToolResult) {
      this.taskTypePrefix = taskTypePrefix;
      this.callToolResultVariable = callToolResultVariable;
      this.expectedCallToolResult = expectedCallToolResult;
    }

    Map<String, Object> startVariables() {
      return Map.of("path", "tools", "runLocal", this == LOCAL, "runRemote", this == REMOTE);
    }
  }

  /**
   * Starts an mcp-test-server on the SSE transport on a fixed host port, so that the URL of the
   * clients stays valid when the container restarts, and registers the runtime client for it.
   */
  @TestConfiguration(proxyBeanMethods = false)
  static class RestartableSseServerConfiguration {

    @Bean
    GenericContainer<?> restartableSseServer() throws IOException {
      final int hostPort;
      try (var socket = new ServerSocket(0)) {
        hostPort = socket.getLocalPort();
      }

      final var container =
          new GenericContainer<>(DockerImages.get("mcp-test-server"))
              .withExposedPorts(SERVER_PORT)
              .withEnv(
                  "SPRING_PROFILES_ACTIVE",
                  McpTestServerTransport.SSE.getTestServerProfile().orElseThrow());
      container.setPortBindings(List.of("%d:%d".formatted(hostPort, SERVER_PORT)));
      container.start();
      return container;
    }

    @Bean
    DynamicPropertyRegistrar restartableSseClientRegistrar(
        GenericContainer<?> restartableSseServer) {
      final var properties = new LinkedHashMap<String, String>();
      McpTestServerTransport.SSE.applySpringConfigProperties(
          properties, RUNTIME_CLIENT_ID, baseUrl(restartableSseServer));
      return registry -> properties.forEach((key, value) -> registry.add(key, () -> value));
    }
  }
}
