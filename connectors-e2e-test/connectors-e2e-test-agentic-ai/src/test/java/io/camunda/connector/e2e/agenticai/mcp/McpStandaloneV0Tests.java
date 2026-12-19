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

import static io.camunda.connector.e2e.agenticai.BpmnUtil.serviceTasksByType;
import static io.camunda.connector.e2e.agenticai.BpmnUtil.updateInputMappings;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import io.camunda.client.api.response.ProcessInstanceEvent;
import io.camunda.connector.e2e.agenticai.BaseAgenticAiTest;
import io.camunda.connector.e2e.agenticai.McpV0TestServerConfiguration;
import io.camunda.connector.e2e.agenticai.McpV0TestServerConfiguration.McpV0TestServer;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.process.test.api.CamundaAssert;
import io.camunda.zeebe.model.bpmn.Bpmn;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.Resource;
import org.springframework.test.context.TestPropertySource;

/**
 * Runs MCP client and MCP remote client tasks of element template version 0 as 8.8.0 models them:
 * job types {@code :0} with the {@code operation}, {@code tools} and {@code connection} inputs. The
 * tests assert the result variables as JSON, so that they pass with every implementation of these
 * job types on 8.8.
 */
@SlowTest
@TestPropertySource(properties = {"camunda.connector.agenticai.mcp.client.enabled=true"})
@Import(McpV0TestServerConfiguration.class)
public class McpStandaloneV0Tests extends BaseAgenticAiTest {

  private static final String NOT_ALLOWED_BY_FILTER =
      "Executing tool 'greet' is not allowed by filter configuration";

  @Value("classpath:regression/mcp-connectors-standalone-8.8.0.bpmn")
  private Resource testProcess;

  @Autowired private McpV0TestServer mcpV0TestServer;

  @Test
  void clientListsAndCallsTheToolsOfItsFilter() throws IOException {
    CamundaAssert.assertThat(executeProcess(true))
        .hasVariableSatisfies(
            "clientListToolsResult",
            JsonNode.class,
            result -> assertThat(toolNames(result)).containsExactlyInAnyOrder("echo", "add"))
        .hasVariableSatisfies(
            "clientCallToolResult",
            JsonNode.class,
            result -> assertCallToolResult(result, "echo", false, "Hello version 0"))
        .hasVariableSatisfies(
            "clientCallExcludedToolResult",
            JsonNode.class,
            result -> assertCallToolResult(result, "greet", true, NOT_ALLOWED_BY_FILTER));
  }

  @Test
  void remoteClientListsAndCallsTheToolsOfItsFilter() throws IOException {
    CamundaAssert.assertThat(executeProcess(false))
        .hasVariableSatisfies(
            "remoteClientListToolsResult",
            JsonNode.class,
            result ->
                assertThat(toolNames(result)).containsExactlyInAnyOrder("uppercase", "lowercase"))
        .hasVariableSatisfies(
            "remoteClientCallToolResult",
            JsonNode.class,
            result -> assertCallToolResult(result, "uppercase", false, "HELLO"))
        .hasVariableSatisfies(
            "remoteClientCallExcludedToolResult",
            JsonNode.class,
            result -> assertCallToolResult(result, "greet", true, NOT_ALLOWED_BY_FILTER));
  }

  private ProcessInstanceEvent executeProcess(boolean runLocal) throws IOException {
    final var bpmnModel = Bpmn.readModelFromStream(testProcess.getInputStream());
    serviceTasksByType(bpmnModel, "io.camunda.agenticai:mcpremoteclient:0"::equals)
        .forEach(serviceTask ->
            updateInputMappings(
                bpmnModel,
                serviceTask,
                Map.of("data.connection.sseUrl", mcpV0TestServer.sseUrl())));

    return createProcessInstance(bpmnModel, Map.of("runLocal", runLocal, "runRemote", !runLocal))
        .waitForProcessCompletion()
        .getProcessInstanceEvent();
  }

  private static List<String> toolNames(JsonNode listToolsResult) {
    return StreamSupport.stream(listToolsResult.path("toolDefinitions").spliterator(), false)
        .map(toolDefinition -> toolDefinition.path("name").asText())
        .toList();
  }

  /**
   * Asserts the name, the error flag and the single text content of a tool call result. The text of
   * an error MUST start with the expected text.
   */
  private static void assertCallToolResult(
      JsonNode result, String name, boolean isError, String text) {
    assertThat(result.path("name").asText()).isEqualTo(name);
    assertThat(result.path("isError").isBoolean()).isTrue();
    assertThat(result.path("isError").asBoolean()).isEqualTo(isError);
    assertThat(result.path("content")).hasSize(1);
    final var content = result.path("content").path(0);
    assertThat(content.path("type").asText()).isEqualTo("text");
    if (isError) {
      assertThat(content.path("text").asText()).startsWith(text);
    } else {
      assertThat(content.path("text").asText()).isEqualTo(text);
    }
  }
}
