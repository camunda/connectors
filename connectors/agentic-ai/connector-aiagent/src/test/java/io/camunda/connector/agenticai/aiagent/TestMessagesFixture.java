/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent;

import static io.camunda.connector.agenticai.aiagent.model.message.MessageUtil.singleTextContent;
import static io.camunda.connector.agenticai.aiagent.model.message.content.TextContent.textContent;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.model.chatmodel.ChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.SystemMessage;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.request.PromptConfiguration.SystemPromptConfiguration;
import io.camunda.connector.agenticai.aiagent.model.tool.AdHocToolElement;
import io.camunda.connector.agenticai.aiagent.model.tool.AdHocToolElementParameter;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolKind;
import io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration.OpenAiApi.OpenAiCompletionsApi;
import io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration.OpenAiBackend.OpenAiApiBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration.OpenAiBackend.OpenAiApiBackend.OpenAiApiConnection;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

public abstract class TestMessagesFixture {

  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

  /** A minimal valid {@link ChatModelConfiguration} for tests that don't care about its details. */
  public static final ChatModelConfiguration TEST_CHAT_MODEL =
      new OpenAiChatModelConfiguration(
          new OpenAiChatModelConfiguration.OpenAiConnection(
              new OpenAiCompletionsApi(null),
              new OpenAiApiBackend(
                  new OpenAiApiConnection("test-key", null, null, null, null, null, null)),
              new OpenAiChatModelConfiguration.OpenAiModel("test-model"),
              null));

  /** A minimal valid system prompt configuration for tests that don't care about its details. */
  public static final SystemPromptConfiguration TEST_SYSTEM_PROMPT =
      new SystemPromptConfiguration("You are a helpful assistant.");

  public static final List<AdHocToolElement> AD_HOC_TOOL_ELEMENTS =
      List.of(
          AdHocToolElement.builder()
              .elementId("getWeather")
              .elementName("Get Weather")
              .documentation("Returns the current weather")
              .parameters(
                  List.of(
                      AdHocToolElementParameter.builder().name("location").type("string").build()))
              .build(),
          AdHocToolElement.builder()
              .elementId("getDateTime")
              .elementName("Get DateTime")
              .documentation("Returns the current time")
              .build());

  public static final List<ToolDefinition> TOOL_DEFINITIONS =
      List.of(
          ToolDefinition.builder()
              .name("getWeather")
              .description("Returns the current weather")
              .inputSchema(
                  Map.ofEntries(
                      Map.entry("type", "object"),
                      Map.entry("properties", Map.of("location", Map.of("type", "string"))),
                      Map.entry("required", List.of("location"))))
              .build(),
          ToolDefinition.builder()
              .name("getDateTime")
              .description("Returns the current time")
              .build());

  public static final List<ToolCall> TOOL_CALLS =
      List.of(
          ToolCall.builder()
              .id("abcdef")
              .name("getWeather")
              .arguments(Map.of("location", "MUC"))
              .build(),
          ToolCall.builder().id("fedcba").name("getDateTime").build());

  public static final String RUNTIME_CALL_ID = "runtime-call";
  public static final String PROCESS_CALL_ID = "process-call";

  /**
   * A runtime tool call followed by a process tool call, both with non-empty metadata so that a
   * persisted copy equals the original.
   */
  public static final List<ToolCall> MIXED_KIND_TOOL_CALLS =
      List.of(
          ToolCall.builder()
              .id(RUNTIME_CALL_ID)
              .name("acme__lookup")
              .arguments(Map.of("customer", "42"))
              .metadata(Map.of("provider", "value"))
              .kind(ToolKind.RUNTIME)
              .build(),
          ToolCall.builder()
              .id(PROCESS_CALL_ID)
              .name("getWeather")
              .arguments(Map.of("location", "MUC"))
              .metadata(Map.of("provider", "value"))
              .build());

  public static final List<ToolCallResult> TOOL_CALL_RESULTS =
      List.of(
          ToolCallResult.builder().id("abcdef").name("getWeather").content("Sunny, 22°C").build(),
          ToolCallResult.builder()
              .id("fedcba")
              .name("getDateTime")
              .content(
                  Map.of("date", "2025-04-14", "time", "15:56:50", "iso", "2025-04-14T15:56:50"))
              .build());

  public static final List<ToolCallResult> EVENT_TOOL_CALL_RESULTS =
      List.of(
          ToolCallResult.builder().content("Event data").build(),
          ToolCallResult.builder().content(Map.of("another", "event data")).build());

  public static List<Message> testMessages() {
    return List.of(
        systemMessage("You are a helpful assistant. Be nice."),
        userMessage(
                List.of(
                    textContent("What is the weather in Munich?"),
                    textContent("Is it typical for this time of the year?")))
            .withName("user1"),
        assistantMessage(
            "To give an answer, I need to first look up the weather in Munich. Considering available tools, I should call the getWeather tool. In addition I will call the getDateTime tool to know the current date and time.",
            TOOL_CALLS),
        toolCallResultMessage(TOOL_CALL_RESULTS),
        assistantMessage(
                "The weather in Munich is sunny with a temperature of 22°C. This is typical for April.")
            .withMetadata(Map.of("some", "value")),
        userMessage("Thank you!").withName("user1"));
  }

  public static List<Message> testMessagesFromFile() throws IOException {
    return OBJECT_MAPPER.readValue(
        TestMessagesFixture.class.getClassLoader().getResourceAsStream("test-messages.json"),
        new TypeReference<>() {});
  }

  public static SystemMessage systemMessage(String text) {
    return SystemMessage.builder().content(singleTextContent(text)).build();
  }

  public static UserMessage userMessage(String text) {
    return UserMessage.builder().content(singleTextContent(text)).build();
  }

  public static UserMessage userMessage(List<Content> content) {
    return UserMessage.builder().content(content).build();
  }

  public static AssistantMessage assistantMessage(String text) {
    return AssistantMessage.builder().content(singleTextContent(text)).build();
  }

  public static AssistantMessage assistantMessage(String text, List<ToolCall> toolCalls) {
    return AssistantMessage.builder().content(singleTextContent(text)).toolCalls(toolCalls).build();
  }

  public static AssistantMessage assistantMessageWithMixedToolKinds() {
    return assistantMessage("Looking up the customer and the weather", MIXED_KIND_TOOL_CALLS);
  }

  public static AssistantMessage assistantMessage(List<Content> content) {
    return AssistantMessage.builder().content(content).build();
  }

  public static ToolCallResultMessage toolCallResultMessageWithAndWithoutTheErrorFlag() {
    final var rejectedCall =
        new ToolCall("call-1", "unknownTool", Map.of())
            .withRejection("The tool 'unknownTool' does not exist.");
    return ToolCallResultMessage.builder()
        .results(
            List.of(
                ToolCallResultContent.forRejectedToolCall(
                    rejectedCall, OffsetDateTime.parse("2026-10-05T10:00:00Z")),
                ToolCallResultContent.builder()
                    .id("call-2")
                    .name("search")
                    .content(List.of(textContent("Found 3 items")))
                    .build(),
                ToolCallResultContent.builder()
                    .id("call-3")
                    .name("search")
                    .content(List.of(textContent("Found 1 item")))
                    .properties(Map.of("error", "boom", "toolCallError", "true"))
                    .build()))
        .build();
  }

  public static ToolCallResultMessage toolCallResultMessage(List<ToolCallResult> results) {
    return ToolCallResultMessage.builder()
        .results(results.stream().map(ToolCallResultContent::from).toList())
        .build();
  }
}
