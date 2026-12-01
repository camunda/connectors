/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.types.GenerateContentResponse;
import com.openai.models.chat.completions.ChatCompletion;
import com.openai.models.responses.Response;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolArgumentsValidator;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic.AnthropicMessageResponseConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.bedrock.BedrockConverseResponseConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.bedrock.BedrockConverseStreamAssembler;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.gemini.GeminiContentResponseConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.tool.ToolCallConverterImpl;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsContentDialect;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsResponseConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.responses.OpenAiResponsesResponseConverter;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlockDelta;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlockDeltaEvent;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlockStart;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlockStartEvent;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlockStopEvent;
import software.amazon.awssdk.services.bedrockruntime.model.ConversationRole;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseMetrics;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseOutput;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseResponse;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseStreamMetadataEvent;
import software.amazon.awssdk.services.bedrockruntime.model.MessageStartEvent;
import software.amazon.awssdk.services.bedrockruntime.model.MessageStopEvent;
import software.amazon.awssdk.services.bedrockruntime.model.StopReason;
import software.amazon.awssdk.services.bedrockruntime.model.TokenUsage;
import software.amazon.awssdk.services.bedrockruntime.model.ToolUseBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ToolUseBlockDelta;
import software.amazon.awssdk.services.bedrockruntime.model.ToolUseBlockStart;

/**
 * Every provider converter hands an integer argument of a tool call to the argument check in a
 * shape that counts as an integer, whether the wire carries {@code 5} or {@code 5.0}.
 */
class ToolCallIntegerArgumentsTest {

  private static final Duration EXECUTION_TIME = Duration.ofMillis(42);

  private static final ToolArgumentsValidator VALIDATOR =
      ToolArgumentsValidator.forSchema(
          Map.of(
              "type",
              "object",
              "properties",
              Map.of("count", Map.of("type", "integer")),
              "required",
              List.of("count")));

  private final ObjectMapper objectMapper = new ObjectMapper();

  @ParameterizedTest
  @ValueSource(strings = {"5", "5.0"})
  void anIntegerArgumentFromEachProviderPassesAnIntegerCheck(String number) throws Exception {
    final var argumentsByProvider = new LinkedHashMap<String, Map<String, Object>>();
    argumentsByProvider.put("anthropic", anthropic(number));
    argumentsByProvider.put("bedrock converse", bedrock(number));
    argumentsByProvider.put("bedrock converse stream", bedrockStream(number));
    argumentsByProvider.put("gemini", gemini(number));
    argumentsByProvider.put("openai completions", openAiCompletions(number));
    argumentsByProvider.put("openai responses", openAiResponses(number));
    argumentsByProvider.put("langchain4j", langChain4j(number));

    argumentsByProvider.forEach((provider, arguments) -> {
      assertThat(arguments).as(provider).containsOnlyKeys("count");
      assertThat(VALIDATOR.validate(arguments))
          .as("%s: %s", provider, arguments)
          .isEqualTo(new ToolArgumentsValidator.Result.Valid());
    });
  }

  private Map<String, Object> anthropic(String number) throws Exception {
    final var message =
        com.anthropic.core.ObjectMappers.jsonMapper()
            .readValue(
                """
                {
                  "id": "msg_1", "model": "claude-sonnet-4-6", "role": "assistant", "type": "message",
                  "content": [
                    {"type": "tool_use", "id": "toolu_1", "name": "count", "input": {"count": %s}}
                  ],
                  "stop_reason": "tool_use",
                  "usage": {"input_tokens": 10, "output_tokens": 20}
                }
                """
                    .formatted(number),
                com.anthropic.models.messages.Message.class);
    return arguments(
        new AnthropicMessageResponseConverter(objectMapper)
            .toResult(message, EXECUTION_TIME)
            .assistantMessage()
            .toolCalls());
  }

  private Map<String, Object> bedrock(String number) {
    final var response =
        ConverseResponse.builder()
            .output(
                ConverseOutput.fromMessage(
                    software.amazon.awssdk.services.bedrockruntime.model.Message.builder()
                        .role(ConversationRole.ASSISTANT)
                        .content(
                            List.of(
                                ContentBlock.fromToolUse(
                                    ToolUseBlock.builder()
                                        .toolUseId("tooluse_1")
                                        .name("count")
                                        .input(
                                            software.amazon.awssdk.core.document.Document
                                                .mapBuilder()
                                                .putNumber("count", new BigDecimal(number))
                                                .build())
                                        .build())))
                        .build()))
            .stopReason(StopReason.TOOL_USE)
            .usage(TokenUsage.builder().inputTokens(1).outputTokens(1).build())
            .metrics(ConverseMetrics.builder().latencyMs(1L).build())
            .build();
    return arguments(
        new BedrockConverseResponseConverter(objectMapper)
            .toResult(response, EXECUTION_TIME)
            .assistantMessage()
            .toolCalls());
  }

  private Map<String, Object> bedrockStream(String number) {
    final var assembler = new BedrockConverseStreamAssembler(objectMapper);
    assembler.visitMessageStart(
        MessageStartEvent.builder().role(ConversationRole.ASSISTANT).build());
    assembler.visitContentBlockStart(
        ContentBlockStartEvent.builder()
            .contentBlockIndex(0)
            .start(
                ContentBlockStart.fromToolUse(
                    ToolUseBlockStart.builder().toolUseId("tooluse_1").name("count").build()))
            .build());
    assembler.visitContentBlockDelta(
        ContentBlockDeltaEvent.builder()
            .contentBlockIndex(0)
            .delta(
                ContentBlockDelta.builder()
                    .toolUse(
                        ToolUseBlockDelta.builder().input("{\"count\":" + number + "}").build())
                    .build())
            .build());
    assembler.visitContentBlockStop(ContentBlockStopEvent.builder().contentBlockIndex(0).build());
    assembler.visitMessageStop(MessageStopEvent.builder().stopReason(StopReason.TOOL_USE).build());
    assembler.visitMetadata(
        ConverseStreamMetadataEvent.builder()
            .usage(TokenUsage.builder().inputTokens(1).outputTokens(1).build())
            .build());
    return arguments(
        new BedrockConverseResponseConverter(objectMapper)
            .toResult(assembler.converseResponse(), EXECUTION_TIME)
            .assistantMessage()
            .toolCalls());
  }

  private Map<String, Object> gemini(String number) {
    final var response =
        GenerateContentResponse.fromJson(
            """
            {"candidates": [{"finishReason": "STOP", "content": {"role": "model", "parts": [
              {"functionCall": {"name": "count", "args": {"count": %s}}}
            ]}}]}
            """
                .formatted(number));
    return arguments(
        new GeminiContentResponseConverter()
            .toResult(response, EXECUTION_TIME)
            .assistantMessage()
            .toolCalls());
  }

  private Map<String, Object> openAiCompletions(String number) throws Exception {
    final var completion =
        com.openai.core.ObjectMappers.jsonMapper()
            .readValue(
                """
                {
                  "id": "chatcmpl_1", "object": "chat.completion", "created": 0, "model": "gpt-4o",
                  "choices": [{
                    "index": 0, "finish_reason": "tool_calls",
                    "message": {"role": "assistant", "content": null, "tool_calls": [
                      {"id": "call_1", "type": "function",
                       "function": {"name": "count", "arguments": "{\\"count\\": %s}"}}
                    ]}
                  }],
                  "usage": null
                }
                """
                    .formatted(number),
                ChatCompletion.class);
    return arguments(
        new OpenAiCompletionsResponseConverter(
                "openai", objectMapper, OpenAiCompletionsContentDialect.none())
            .toResult(completion, EXECUTION_TIME)
            .assistantMessage()
            .toolCalls());
  }

  private Map<String, Object> openAiResponses(String number) throws Exception {
    final var response =
        com.openai.core.ObjectMappers.jsonMapper()
            .readValue(
                """
                {
                  "id": "resp_1", "object": "response", "created_at": 0, "model": "gpt-5",
                  "output": [{
                    "type": "function_call", "id": "fc_1", "call_id": "call_1", "name": "count",
                    "arguments": "{\\"count\\": %s}", "status": "completed"
                  }],
                  "parallel_tool_calls": true, "tool_choice": "auto", "tools": [], "usage": null
                }
                """
                    .formatted(number),
                Response.class);
    return arguments(
        new OpenAiResponsesResponseConverter(objectMapper)
            .toResult(response, EXECUTION_TIME)
            .assistantMessage()
            .toolCalls());
  }

  private Map<String, Object> langChain4j(String number) {
    final var request =
        ToolExecutionRequest.builder()
            .id("call_1")
            .name("count")
            .arguments("{\"count\": " + number + "}")
            .build();
    return new ToolCallConverterImpl(objectMapper).asToolCall(request).arguments();
  }

  private static Map<String, Object> arguments(List<ToolCall> toolCalls) {
    assertThat(toolCalls).hasSize(1);
    return toolCalls.getFirst().arguments();
  }
}
