/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider;

import static io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.ANTHROPIC_ID;
import static io.camunda.connector.agenticai.aiagent.request.v2.BedrockConverseChatModelConfiguration.BEDROCK_CONVERSE_ID;
import static io.camunda.connector.agenticai.aiagent.request.v2.MistralChatModelConfiguration.MISTRAL_ID;
import static io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration.OPENAI_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.anthropic.core.JsonValue;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.models.messages.RawMessageStreamEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openai.core.ObjectMappers;
import com.openai.models.chat.completions.ChatCompletion;
import com.openai.models.responses.Response;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic.AnthropicContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic.AnthropicMessageRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic.AnthropicMessageResponseConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic.AnthropicMessageStreamAssembler;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.bedrock.BedrockConverseContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.bedrock.BedrockConverseRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.bedrock.BedrockConverseResponseConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.bedrock.BedrockConverseStreamAssembler;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.gemini.GeminiContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.gemini.GeminiContentRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.ChatMessageConverterImpl;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.ContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.ToolCallMetadataCodec;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.tool.ToolCallConverterImpl;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.OpenAiContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.CompletionsRequestSpec;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsContentChunkStrategy;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsContentDialect;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsResponseConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.responses.OpenAiResponsesRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.responses.OpenAiResponsesResponseConverter;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall.InvalidJsonArguments;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicApiBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicConnection;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel;
import io.camunda.connector.agenticai.aiagent.request.v2.AwsAuthentication;
import io.camunda.connector.agenticai.aiagent.request.v2.BedrockConverseChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.BedrockConverseChatModelConfiguration.BedrockConverseConnection;
import io.camunda.connector.agenticai.aiagent.request.v2.BedrockConverseChatModelConfiguration.BedrockConverseModel;
import io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration.OpenAiApi.OpenAiResponsesApi;
import io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration.OpenAiApi.OpenAiResponsesApi.ResponsesParameters;
import io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration.OpenAiBackend.OpenAiApiBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration.OpenAiBackend.OpenAiApiBackend.OpenAiApiConnection;
import io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration.OpenAiConnection;
import io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration.OpenAiModel;
import io.camunda.connector.agenticai.aiagent.request.v2.OpenAiRequestCustomizations;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import software.amazon.awssdk.core.document.Document;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlockDelta;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlockDeltaEvent;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlockStart;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlockStartEvent;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlockStopEvent;
import software.amazon.awssdk.services.bedrockruntime.model.ConversationRole;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseStreamMetadataEvent;
import software.amazon.awssdk.services.bedrockruntime.model.MessageStartEvent;
import software.amazon.awssdk.services.bedrockruntime.model.MessageStopEvent;
import software.amazon.awssdk.services.bedrockruntime.model.StopReason;
import software.amazon.awssdk.services.bedrockruntime.model.TokenUsage;
import software.amazon.awssdk.services.bedrockruntime.model.ToolUseBlockDelta;
import software.amazon.awssdk.services.bedrockruntime.model.ToolUseBlockStart;

/**
 * Every provider converter reads the arguments of a tool call in one way: text that is not exactly
 * one JSON object (a one-element array and text after the object included) gives a marked call with
 * empty arguments and the raw text in the metadata entry of the provider, and blank text or {@code
 * null} gives empty arguments without a marker. The marker never quotes the arguments. Each request
 * converter sends the raw text only for the provider that stored it.
 */
class InvalidToolCallArgumentsTest {

  private static final Duration EXECUTION_TIME = Duration.ofMillis(42);

  private static final String CALL_ID = "call_1";
  private static final String TOOL = "lookup";
  private static final String SECRET = "ZQX_SECRET";
  private static final String BRIDGE_PROVIDER = "acme";

  private final ObjectMapper objectMapper = TestObjectMapperSupplier.INSTANCE;

  private record Source(String label, String namespace, Function<String, ToolCall> toolCall) {}

  private List<Source> sources() {
    return List.of(
        new Source("openai completions", OPENAI_ID, text -> openAiCompletions(OPENAI_ID, text)),
        new Source("mistral", MISTRAL_ID, text -> openAiCompletions(MISTRAL_ID, text)),
        new Source("openai responses", OPENAI_ID, this::openAiResponses),
        new Source("bedrock stream", BEDROCK_CONVERSE_ID, this::bedrockStream),
        new Source("anthropic stream", ANTHROPIC_ID, this::anthropicStream),
        new Source("langchain4j bridge", BRIDGE_PROVIDER, this::langChain4jBridge));
  }

  static Stream<Arguments> invalidTexts() {
    return Stream.of(
        Arguments.of("{\"q\": \"a", "the JSON ends before it is complete at line 1, column 9"),
        Arguments.of("[1]", "the value is not a JSON object at line 1, column 1"),
        Arguments.of("[{\"q\":\"a\"}]", "the value is not a JSON object at line 1, column 1"),
        Arguments.of("{\"q\":\"a\"} x", "unexpected character at line 1, column 11"),
        Arguments.of("{\"a\":1}{\"a\":2}", "the value is not a JSON object at line 1, column 8"));
  }

  @ParameterizedTest
  @MethodSource("invalidTexts")
  void eachConverterMarksArgumentsThatAreNotAJsonObject(String text, String parserMessage) {
    assertSoftly(softly -> {
      for (final var source : sources()) {
        final var expected =
            ToolCall.builder()
                .id(CALL_ID)
                .name(TOOL)
                .arguments(Map.of())
                .build()
                .withUnparsedArguments(
                    source.namespace(), new InvalidJsonArguments(text, parserMessage));

        softly.assertThat(source.toolCall().apply(text)).as(source.label()).isEqualTo(expected);
      }
    });
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "  ", "null"})
  void eachConverterReadsBlankArgumentsAndJsonNullAsAnEmptyObjectWithoutAMarker(String text) {
    final var expected = ToolCall.builder().id(CALL_ID).name(TOOL).arguments(Map.of()).build();

    for (final var source : sources()) {
      final var call = source.toolCall().apply(text);
      final var withMetadata = call.metadata() == null ? call.withMetadata(Map.of()) : call;
      assertThat(withMetadata).as(source.label()).isEqualTo(expected);
    }
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{\"" + SECRET + "\": 1",
        "{\"a\": \"" + SECRET + "\" 1}",
        "{\"a\": " + SECRET + "}",
        "{\"a\": \"" + SECRET
      })
  void theParserMessageNeverQuotesTheArguments(String text) {
    for (final var source : sources()) {
      final var marker = source.toolCall().apply(text).invalidJsonArguments();

      assertThat(marker).as(source.label()).isNotNull();
      assertThat(marker.parserMessage()).as(source.label()).doesNotContain(SECRET);
    }
  }

  @Test
  void eachRequestConverterReplaysTheRawTextOnlyForItsOwnProvider() {
    final var stored =
        new ToolCall(
            CALL_ID,
            TOOL,
            Map.of(),
            Map.of(
                OPENAI_ID, Map.of(ToolCall.METADATA_INVALID_ARGUMENTS, "RAW_OPENAI"),
                MISTRAL_ID, Map.of(ToolCall.METADATA_INVALID_ARGUMENTS, "RAW_MISTRAL"),
                BEDROCK_CONVERSE_ID, Map.of(ToolCall.METADATA_INVALID_ARGUMENTS, "RAW_BEDROCK"),
                ANTHROPIC_ID, Map.of(ToolCall.METADATA_INVALID_ARGUMENTS, "RAW_ANTHROPIC"),
                BRIDGE_PROVIDER, Map.of(ToolCall.METADATA_INVALID_ARGUMENTS, "RAW_BRIDGE")));
    final var snapshot =
        new ConversationSnapshot(
            List.of(AssistantMessage.builder().toolCalls(List.of(stored)).build()), List.of());

    assertThat(completionsArguments(OPENAI_ID, snapshot)).isEqualTo("RAW_OPENAI");
    assertThat(completionsArguments(MISTRAL_ID, snapshot)).isEqualTo("RAW_MISTRAL");
    assertThat(responsesArguments(snapshot)).isEqualTo("RAW_OPENAI");
    assertThat(geminiArguments(snapshot)).isEqualTo(Map.of());
    assertThat(bedrockInput(snapshot)).isEmpty();
    assertThat(anthropicInput(snapshot)).isEmpty();
    assertThat(bridgeArguments(snapshot, BRIDGE_PROVIDER)).isEqualTo("{}");
    assertThat(bridgeArguments(snapshot, OPENAI_ID)).isEqualTo("{}");
  }

  private ToolCall openAiCompletions(String namespace, String arguments) {
    try {
      final var completion =
          ObjectMappers.jsonMapper()
              .readValue(
                  """
                  {
                    "id": "chatcmpl_1", "object": "chat.completion", "created": 0, "model": "gpt-4o",
                    "choices": [{
                      "index": 0, "finish_reason": "tool_calls",
                      "message": {"role": "assistant", "content": null, "tool_calls": [
                        {"id": "call_1", "type": "function",
                         "function": {"name": "lookup", "arguments": %s}}
                      ]}
                    }],
                    "usage": null
                  }
                  """
                      .formatted(objectMapper.writeValueAsString(arguments)),
                  ChatCompletion.class);
      return single(
          new OpenAiCompletionsResponseConverter(
                  namespace, objectMapper, OpenAiCompletionsContentDialect.none())
              .toResult(completion, EXECUTION_TIME)
              .assistantMessage()
              .toolCalls());
    } catch (Exception e) {
      throw new AssertionError(e);
    }
  }

  private ToolCall openAiResponses(String arguments) {
    try {
      final var response =
          ObjectMappers.jsonMapper()
              .readValue(
                  """
                  {
                    "id": "resp_1", "object": "response", "created_at": 0, "model": "gpt-5",
                    "output": [{
                      "type": "function_call", "id": "fc_1", "call_id": "call_1", "name": "lookup",
                      "arguments": %s, "status": "completed"
                    }],
                    "parallel_tool_calls": true, "tool_choice": "auto", "tools": [], "usage": null
                  }
                  """
                      .formatted(objectMapper.writeValueAsString(arguments)),
                  Response.class);
      return single(
          new OpenAiResponsesResponseConverter(objectMapper)
              .toResult(response, EXECUTION_TIME)
              .assistantMessage()
              .toolCalls());
    } catch (Exception e) {
      throw new AssertionError(e);
    }
  }

  private ToolCall langChain4jBridge(String arguments) {
    final var aiMessage =
        AiMessage.builder()
            .toolExecutionRequests(
                List.of(
                    ToolExecutionRequest.builder()
                        .id(CALL_ID)
                        .name(TOOL)
                        .arguments(arguments)
                        .build()))
            .build();
    return single(
        bridge()
            .toAssistantMessage(
                ChatResponse.builder().aiMessage(aiMessage).build(),
                BRIDGE_PROVIDER,
                ToolCallMetadataCodec.NONE)
            .toolCalls());
  }

  private String bridgeArguments(ConversationSnapshot snapshot, String provider) {
    final var assistant = (AssistantMessage) snapshot.messages().getFirst();
    return bridge()
        .fromAssistantMessage(assistant, provider, ToolCallMetadataCodec.NONE)
        .toolExecutionRequests()
        .getFirst()
        .arguments();
  }

  private ChatMessageConverterImpl bridge() {
    return new ChatMessageConverterImpl(
        mock(ContentConverter.class), new ToolCallConverterImpl(objectMapper), objectMapper);
  }

  private ToolCall anthropicStream(String arguments) {
    final var events =
        Stream.of(
                """
                {
                  "type": "message_start",
                  "message": {
                    "id": "msg_1", "type": "message", "role": "assistant",
                    "model": "claude-sonnet-4-6", "content": [],
                    "stop_reason": null, "stop_sequence": null,
                    "usage": {"input_tokens": 10, "output_tokens": 0}
                  }
                }
                """,
                """
                {
                  "type": "content_block_start", "index": 0,
                  "content_block": {"type": "tool_use", "id": "call_1", "name": "lookup", "input": {}}
                }
                """,
                """
                {
                  "type": "content_block_delta", "index": 0,
                  "delta": {"type": "input_json_delta", "partial_json": %s}
                }
                """
                    .formatted(json(arguments)),
                """
                {"type": "content_block_stop", "index": 0}
                """,
                """
                {
                  "type": "message_delta",
                  "delta": {"stop_reason": "tool_use", "stop_sequence": null},
                  "usage": {"output_tokens": 5}
                }
                """,
                """
                {"type": "message_stop"}
                """)
            .map(this::anthropicEvent);
    @SuppressWarnings("unchecked")
    final StreamResponse<RawMessageStreamEvent> stream = mock(StreamResponse.class);
    when(stream.stream()).thenReturn(events);
    return single(
        new AnthropicMessageResponseConverter(objectMapper)
            .toResult(
                AnthropicMessageStreamAssembler.accumulating().assemble(stream), EXECUTION_TIME)
            .assistantMessage()
            .toolCalls());
  }

  private RawMessageStreamEvent anthropicEvent(String json) {
    try {
      return com.anthropic.core.ObjectMappers.jsonMapper()
          .readValue(json, RawMessageStreamEvent.class);
    } catch (Exception e) {
      throw new AssertionError(e);
    }
  }

  private String json(String text) {
    try {
      return objectMapper.writeValueAsString(text);
    } catch (Exception e) {
      throw new AssertionError(e);
    }
  }

  private ToolCall bedrockStream(String arguments) {
    final var assembler = new BedrockConverseStreamAssembler(objectMapper);
    assembler.visitMessageStart(
        MessageStartEvent.builder().role(ConversationRole.ASSISTANT).build());
    assembler.visitContentBlockStart(
        ContentBlockStartEvent.builder()
            .contentBlockIndex(0)
            .start(
                ContentBlockStart.fromToolUse(
                    ToolUseBlockStart.builder().toolUseId(CALL_ID).name(TOOL).build()))
            .build());
    assembler.visitContentBlockDelta(
        ContentBlockDeltaEvent.builder()
            .contentBlockIndex(0)
            .delta(
                ContentBlockDelta.builder()
                    .toolUse(ToolUseBlockDelta.builder().input(arguments).build())
                    .build())
            .build());
    assembler.visitContentBlockStop(ContentBlockStopEvent.builder().contentBlockIndex(0).build());
    assembler.visitMessageStop(MessageStopEvent.builder().stopReason(StopReason.TOOL_USE).build());
    assembler.visitMetadata(
        ConverseStreamMetadataEvent.builder()
            .usage(TokenUsage.builder().inputTokens(1).outputTokens(1).build())
            .build());
    return single(
        new BedrockConverseResponseConverter(objectMapper)
            .toResult(assembler.converseResponse(), EXECUTION_TIME)
            .assistantMessage()
            .toolCalls());
  }

  private String completionsArguments(String providerId, ConversationSnapshot snapshot) {
    final var converter =
        new OpenAiCompletionsRequestConverter(
            providerId,
            new OpenAiContentConverter(objectMapper),
            OpenAiCompletionsContentChunkStrategy.openAi(objectMapper),
            objectMapper,
            OpenAiCompletionsContentDialect.none());
    final var spec =
        new CompletionsRequestSpec(
            "gpt-4o",
            null,
            null,
            null,
            null,
            null,
            new OpenAiRequestCustomizations(null, null, null));
    final JsonNode body =
        ObjectMappers.jsonMapper().valueToTree(converter.toRequest(spec, null, snapshot)._body());
    return body.path("messages")
        .get(0)
        .path("tool_calls")
        .get(0)
        .path("function")
        .path("arguments")
        .asText();
  }

  private String responsesArguments(ConversationSnapshot snapshot) {
    final var converter =
        new OpenAiResponsesRequestConverter(new OpenAiContentConverter(objectMapper), objectMapper);
    final var model =
        new OpenAiChatModelConfiguration(
            new OpenAiConnection(
                new OpenAiResponsesApi(new ResponsesParameters(null, null, null, null)),
                new OpenAiApiBackend(
                    new OpenAiApiConnection("sk-test", null, null, null, null, null, null)),
                new OpenAiModel("gpt-5"),
                null));
    final JsonNode body =
        ObjectMappers.jsonMapper().valueToTree(converter.toRequest(model, null, snapshot)._body());
    for (final var item : body.path("input")) {
      if ("function_call".equals(item.path("type").asText())) {
        return item.path("arguments").asText();
      }
    }
    throw new AssertionError("no function_call item in " + body);
  }

  private Map<String, Document> bedrockInput(ConversationSnapshot snapshot) {
    final var converter =
        new BedrockConverseRequestConverter(
            new BedrockConverseContentConverter(objectMapper), objectMapper);
    final var model =
        new BedrockConverseChatModelConfiguration(
            new BedrockConverseConnection(
                "eu-central-1",
                null,
                new AwsAuthentication.AwsDefaultCredentialsChainAuthentication(),
                null,
                null,
                null,
                null,
                new BedrockConverseModel("us.amazon.nova-2-lite-v1:0", null)));
    return converter
        .toConverseStreamRequest(model, null, snapshot)
        .messages()
        .getFirst()
        .content()
        .getFirst()
        .toolUse()
        .input()
        .asMap();
  }

  private Map<String, JsonValue> anthropicInput(ConversationSnapshot snapshot) {
    final var converter =
        new AnthropicMessageRequestConverter(new AnthropicContentConverter(objectMapper));
    final var model =
        new AnthropicChatModelConfiguration(
            new AnthropicConnection(
                new AnthropicApiBackend(
                    new AnthropicApiBackend.AnthropicApi("sk-ant-test", null, null, null, null)),
                new AnthropicModel("claude-sonnet-4-6", null),
                null));
    return converter
        .toMessageCreateParams(model, null, snapshot)
        .messages()
        .getFirst()
        .content()
        .asBlockParams()
        .getFirst()
        .toolUse()
        .orElseThrow()
        .input()
        ._additionalProperties();
  }

  private Map<String, Object> geminiArguments(ConversationSnapshot snapshot) {
    final var converter =
        new GeminiContentRequestConverter(new GeminiContentConverter(objectMapper));
    return converter
        .toContents(snapshot)
        .getFirst()
        .parts()
        .orElseThrow()
        .getFirst()
        .functionCall()
        .orElseThrow()
        .args()
        .orElseThrow();
  }

  private static ToolCall single(List<ToolCall> toolCalls) {
    assertThat(toolCalls).hasSize(1);
    return toolCalls.getFirst();
  }
}
