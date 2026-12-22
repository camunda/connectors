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
package io.camunda.connector.e2e.agenticai.aiagent;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolMetadata;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;

/**
 * Tool specification constants for AI agent e2e tests. Uses {@link ToolDefinition} records (name +
 * description + input schema) so these lists serve as a full regression baseline for what the
 * connector sends to the LLM.
 */
public interface AgentToolSpecifications {

  // ── Standard tools ──────────────────────────────────────────────────────────

  String GET_DATE_AND_TIME_TOOL_NAME = "GetDateAndTime";
  String SUPERFLUX_PRODUCT_TOOL_NAME = "SuperfluxProduct";
  String SEARCH_THE_WEB_TOOL_NAME = "Search_The_Web";
  String DOWNLOAD_A_FILE_TOOL_NAME = "Download_A_File";

  List<ToolDefinition> EXPECTED_TOOL_SPECIFICATIONS = parseExpectedToolDefinitions();

  Map<String, ToolDefinition> EXPECTED_TOOL_SPECIFICATIONS_BY_NAME =
      parseExpectedToolDefinitions().stream()
          .collect(Collectors.toMap(ToolDefinition::name, Function.identity()));

  private static List<ToolDefinition> parseExpectedToolDefinitions() {
    try {
      var objectMapper = new ObjectMapper();
      JsonNode result =
          objectMapper
              .readTree(new ClassPathResource("expected-schema-result.json").getInputStream())
              .get("toolDefinitions");

      return objectMapper.treeToValue(result, new TypeReference<>() {});
    } catch (IOException e) {
      throw new RuntimeException(e);
    }
  }

  // ── MCP tools ───────────────────────────────────────────────────────────────
  // The tools of mcp-test-server that the tool filters of the gateways select. The schemas are
  // passed through from the server without modification.

  private static ToolDefinition mcpTool(
      String gatewayElementId,
      String toolName,
      String description,
      Map<String, Object> properties,
      List<String> required) {
    return ToolDefinition.builder()
        .name("MCP_%s___%s".formatted(gatewayElementId, toolName))
        .description(description)
        .inputSchema(
            Map.of(
                "$schema",
                "https://json-schema.org/draft/2020-12/schema",
                "type",
                "object",
                "properties",
                properties,
                "required",
                required))
        .build()
        .withMetadata(new GatewayToolMetadata("mcpClient", gatewayElementId).toToolMetadata());
  }

  private static ToolDefinition mcpEchoMetaTool(String gatewayElementId) {
    return mcpTool(
        gatewayElementId,
        "echoMeta",
        "Echo the MCP _meta data provided with the tool call request",
        Map.of(),
        List.of());
  }

  private static ToolDefinition mcpEchoHeadersTool(String gatewayElementId) {
    return mcpTool(
        gatewayElementId,
        "echoHeaders",
        "Echo the HTTP request headers provided with the tool call request",
        Map.of(),
        List.of());
  }

  /** The tool definitions that the agent stores for the MCP gateways, with their metadata. */
  List<ToolDefinition> EXPECTED_MCP_STORED_TOOL_DEFINITIONS =
      List.of(
          EXPECTED_TOOL_SPECIFICATIONS_BY_NAME.get(GET_DATE_AND_TIME_TOOL_NAME),
          EXPECTED_TOOL_SPECIFICATIONS_BY_NAME.get(SUPERFLUX_PRODUCT_TOOL_NAME),
          EXPECTED_TOOL_SPECIFICATIONS_BY_NAME.get(SEARCH_THE_WEB_TOOL_NAME),
          EXPECTED_TOOL_SPECIFICATIONS_BY_NAME.get(DOWNLOAD_A_FILE_TOOL_NAME),
          mcpEchoMetaTool("A_MCP_Client"),
          mcpTool("A_MCP_Client", "image", "Return a small PNG image", Map.of(), List.of()),
          mcpTool(
              "A_HTTP_MCP_Client",
              "add",
              "Add two numbers",
              Map.of(
                  "a", Map.of("type", "integer", "format", "int32"),
                  "b", Map.of("type", "integer", "format", "int32")),
              List.of("a", "b")),
          mcpEchoMetaTool("A_HTTP_Remote_MCP_Client"),
          mcpEchoHeadersTool("A_HTTP_Remote_MCP_Client"),
          mcpEchoHeadersTool("A_SSE_Remote_MCP_Client"),
          mcpTool(
              "Filesystem_MCP_Flow",
              "uppercase",
              "Uppercase the provided message",
              Map.of(
                  "message", Map.of("type", "string", "description", "The message to uppercase")),
              List.of("message")));

  /** The tools as the model receives them: without the metadata of their definitions. */
  List<ToolDefinition> EXPECTED_MCP_TOOL_SPECIFICATIONS =
      EXPECTED_MCP_STORED_TOOL_DEFINITIONS.stream()
          .map(toolDefinition -> toolDefinition.withMetadata(Map.of()))
          .toList();

  // ── A2A tools ───────────────────────────────────────────────────────────────
  // A2A tool input schema is loaded from a2a/tool-input-schema.json in the connector resources.

  Map<String, Object> A2A_INPUT_SCHEMA =
      Map.of(
          "type", "object",
          "properties",
              Map.of(
                  "text",
                  Map.of(
                      "type", "string",
                      "description", "The request or the follow-up message to send to the agent."),
                  "taskId",
                  Map.of(
                      "type", "string",
                      "description",
                          "The ID of the task this message is part of. ONLY include if continuing an existing task (e.g., input-required); otherwise OMIT."),
                  "contextId",
                  Map.of(
                      "type", "string",
                      "description",
                          "The context ID for this message, used to group related interactions. OMIT on first message; include on subsequent messages."),
                  "referenceTaskIds",
                  Map.of(
                      "type",
                      "array",
                      "description",
                      "A list of other task IDs that this message references for additional context.")),
          "required", List.of("text"));

  List<ToolDefinition> EXPECTED_A2A_TOOL_SPECIFICATIONS =
      List.of(
          EXPECTED_TOOL_SPECIFICATIONS_BY_NAME.get(GET_DATE_AND_TIME_TOOL_NAME),
          EXPECTED_TOOL_SPECIFICATIONS_BY_NAME.get(SUPERFLUX_PRODUCT_TOOL_NAME),
          EXPECTED_TOOL_SPECIFICATIONS_BY_NAME.get(SEARCH_THE_WEB_TOOL_NAME),
          EXPECTED_TOOL_SPECIFICATIONS_BY_NAME.get(DOWNLOAD_A_FILE_TOOL_NAME),
          ToolDefinition.builder()
              .name("A2A_Travel_Agent")
              .description(
                  """
                  This tool allows interaction with the remote A2A agent represented by the following agent card:
                  {"name":"Travel agent","description":"Helps with travel bookings","skills":[{"id":"hotel-booking","name":"Hotel Booking","description":"Book a hotel room","tags":["booking","hotel"],"examples":["Book a single room","Book a double room"],"inputModes":["text"],"outputModes":["text"]}],"kind":"agentCard"}\
                  """)
              .inputSchema(A2A_INPUT_SCHEMA)
              .build(),
          ToolDefinition.builder()
              .name("A2A_Weather_Agent")
              .description(
                  """
                  This tool allows interaction with the remote A2A agent represented by the following agent card:
                  {"name":"Weather agent","description":"Helps with weather information","skills":[{"id":"weather-forecast","name":"Weather Forecast","description":"Get weather forecast information","tags":["forecast","weather"],"examples":["What's the weather like today?","Will it rain tomorrow?"],"inputModes":["text"],"outputModes":["text"]}],"kind":"agentCard"}\
                  """)
              .inputSchema(A2A_INPUT_SCHEMA)
              .build(),
          ToolDefinition.builder()
              .name("A2A_Exchange_Rate_Agent")
              .description(
                  """
                  This tool allows interaction with the remote A2A agent represented by the following agent card:
                  {"name":"Exchange rate agent","description":"Helps with exchanging currency rates","skills":[{"id":"currency-exchange","name":"Currency Exchange","description":"Get currency exchange rates","tags":["currency","exchange"],"examples":["What's the exchange rate from USD to EUR?","Convert 100 GBP to JPY."],"inputModes":["text"],"outputModes":["text"]}],"kind":"agentCard"}\
                  """)
              .inputSchema(A2A_INPUT_SCHEMA)
              .build());
}
