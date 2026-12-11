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
package io.camunda.connector.e2e.agenticai.aiagent.langchain4j.common;

import static io.camunda.connector.e2e.agenticai.BpmnUtil.updateInputMappings;
import static io.camunda.connector.e2e.agenticai.aiagent.langchain4j.Langchain4JAiAgentToolSpecifications.DOWNLOAD_A_FILE_TOOL;
import static io.camunda.connector.e2e.agenticai.aiagent.langchain4j.Langchain4JAiAgentToolSpecifications.GET_DATE_AND_TIME_TOOL;
import static io.camunda.connector.e2e.agenticai.aiagent.langchain4j.Langchain4JAiAgentToolSpecifications.SEARCH_THE_WEB_TOOL;
import static io.camunda.connector.e2e.agenticai.aiagent.langchain4j.Langchain4JAiAgentToolSpecifications.SUPERFLUX_PRODUCT_TOOL;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import io.camunda.client.api.response.ProcessInstanceEvent;
import io.camunda.process.test.api.CamundaAssert;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import java.util.List;
import java.util.Map;

/**
 * The scenario of the AI agent tests with MCP gateways of element template version 0, as 8.8.0
 * models them. Two gateways use the runtime client of {@code McpV0TestServerConfiguration}, two are
 * remote clients. All of them reach the same mcp-test-server over SSE. The expectations hold for
 * every implementation of the version 0 job types on 8.8.
 */
public final class AgentMcpV0IntegrationTestSupport {

  public static final List<String> GATEWAYS =
      List.of(
          "A_MCP_Client",
          "A_Remote_MCP_Client",
          "Another_Remote_MCP_Client",
          "Filesystem_MCP_Flow");

  /** The tools that the tool filters of the gateways select. */
  public static final List<ToolSpecification> EXPECTED_TOOL_SPECIFICATIONS =
      List.of(
          GET_DATE_AND_TIME_TOOL,
          SUPERFLUX_PRODUCT_TOOL,
          SEARCH_THE_WEB_TOOL,
          DOWNLOAD_A_FILE_TOOL,
          messageTool(
              "MCP_A_MCP_Client___echo", "Echo the provided message", "The message to return"),
          ToolSpecification.builder()
              .name("MCP_A_Remote_MCP_Client___add")
              .description("Add two numbers")
              .parameters(
                  JsonObjectSchema.builder()
                      .addIntegerProperty("a")
                      .addIntegerProperty("b")
                      .required("a", "b")
                      .build())
              .build(),
          messageTool(
              "MCP_Another_Remote_MCP_Client___lowercase",
              "Lowercase the provided message",
              "The message to lowercase"),
          messageTool(
              "MCP_Filesystem_MCP_Flow___uppercase",
              "Uppercase the provided message",
              "The message to uppercase"));

  /** One tool call per gateway, and the text of its result. */
  private static final List<ScenarioToolCall> TOOL_CALLS =
      List.of(
          new ScenarioToolCall(
              "echo111", "MCP_A_MCP_Client___echo", "{\"message\": \"hello\"}", "hello"),
          new ScenarioToolCall(
              "add222", "MCP_A_Remote_MCP_Client___add", "{\"a\": 5, \"b\": 3}", "8"),
          new ScenarioToolCall(
              "lowercase333",
              "MCP_Another_Remote_MCP_Client___lowercase",
              "{\"message\": \"HELLO\"}",
              "hello"),
          new ScenarioToolCall(
              "uppercase444",
              "MCP_Filesystem_MCP_Flow___uppercase",
              "{\"message\": \"hello\"}",
              "HELLO"));

  private AgentMcpV0IntegrationTestSupport() {}

  public static List<ToolExecutionRequest> toolExecutionRequests() {
    return TOOL_CALLS.stream()
        .map(call ->
            ToolExecutionRequest.builder()
                .id(call.toolCallId())
                .name(call.name())
                .arguments(call.arguments())
                .build())
        .toList();
  }

  public static List<ToolExecutionResultMessage> toolExecutionResultMessages() {
    return TOOL_CALLS.stream()
        .map(call -> new ToolExecutionResultMessage(call.toolCallId(), call.name(), call.text()))
        .toList();
  }

  /**
   * Sets the SSE URL of the remote client gateways. The server port is known only at runtime.
   * Returns a customized copy and leaves the given model unchanged.
   */
  public static BpmnModelInstance configureRemoteClientUrls(
      BpmnModelInstance model, String sseUrl) {
    final var customized = model.clone();
    for (final var elementId : List.of("A_Remote_MCP_Client", "Another_Remote_MCP_Client")) {
      updateInputMappings(customized, elementId, Map.of("data.connection.sseUrl", sseUrl));
    }
    return customized;
  }

  /**
   * Asserts that every gateway element completed the given number of times. Tool discovery
   * activates every gateway once, and the tool calls of the scenario activate every gateway once
   * more. The inner Filesystem task completes as often as its flow element.
   */
  public static void assertGatewayCompletions(
      ProcessInstanceEvent processInstance, int expectedCompletions) {
    for (final var gateway : GATEWAYS) {
      CamundaAssert.assertThat(processInstance).hasCompletedElement(gateway, expectedCompletions);
    }
    CamundaAssert.assertThat(processInstance)
        .hasCompletedElement("Filesystem", expectedCompletions);
  }

  private static ToolSpecification messageTool(
      String name, String description, String messageDescription) {
    return ToolSpecification.builder()
        .name(name)
        .description(description)
        .parameters(
            JsonObjectSchema.builder()
                .addStringProperty("message", messageDescription)
                .required("message")
                .build())
        .build();
  }

  private record ScenarioToolCall(String toolCallId, String name, String arguments, String text) {}
}
