/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider;

import static io.camunda.connector.agenticai.aiagent.request.v2.MistralChatModelConfiguration.MISTRAL_ID;
import static io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration.OPENAI_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.openai.core.ObjectMappers;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic.AnthropicContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic.AnthropicMessageRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.bedrock.BedrockConverseContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.bedrock.BedrockConverseRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.gemini.GeminiContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.gemini.GeminiContentRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.ChatMessageConverterImpl;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.ContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.tool.ToolCallConverterImpl;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.OpenAiContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.CompletionsRequestSpec;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsContentChunkStrategy;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsContentDialect;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.responses.OpenAiResponsesRequestConverter;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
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
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * A result flagged as a tool call error changes the request of the Anthropic provider only: its
 * {@code tool_result} block gets {@code is_error: true}. The request of every other provider is the
 * same for a flagged and an unflagged result. A result without the flag gives no {@code is_error}
 * key.
 */
class ToolCallErrorFlagRequestTest {

  private static final String CALL_ID = "call_1";
  private static final String TOOL = "lookup";
  private static final String RESULT_TEXT = "the tool failed";
  private static final String IS_ERROR = "is_error";

  private final ObjectMapper objectMapper = TestObjectMapperSupplier.INSTANCE;

  private record Request(String label, Function<ConversationSnapshot, Object> request) {}

  private List<Request> requestsWithoutAFlag() {
    return List.of(
        new Request("openai completions", snapshot -> completionsBody(OPENAI_ID, snapshot)),
        new Request("mistral", snapshot -> completionsBody(MISTRAL_ID, snapshot)),
        new Request("openai responses", this::responsesBody),
        new Request("bedrock converse", this::bedrockRequest),
        new Request("gemini", this::geminiContents),
        new Request("langchain4j bridge", this::bridgeMessages));
  }

  @Test
  void onlyTheAnthropicRequestMarksAFlaggedResultAsAnError() {
    final var unflagged = snapshot(result());
    final var flagged = snapshot(result().asToolCallError());

    assertSoftly(softly -> {
      for (final var row : requestsWithoutAFlag()) {
        softly
            .assertThat(row.request().apply(flagged))
            .as(row.label())
            .isEqualTo(row.request().apply(unflagged));
      }
    });

    final var flaggedBody = anthropicBody(flagged);
    final var unflaggedBody = anthropicBody(unflagged);
    assertThat(toolResult(flaggedBody).get(IS_ERROR)).isEqualTo(BooleanNode.TRUE);
    assertThat(toolResult(unflaggedBody).has(IS_ERROR)).isFalse();
    toolResult(flaggedBody).remove(IS_ERROR);
    assertThat(flaggedBody).isEqualTo(unflaggedBody);
  }

  @ParameterizedTest
  @MethodSource("valuesThatAreNotTheBooleanTrue")
  void anthropicSendsNoErrorForAToolCallErrorThatIsNotTrue(Object value) {
    final var result = result().withProperties(Map.of(ToolCallResult.PROPERTY_ERROR, value));

    assertThat(toolResult(anthropicBody(snapshot(result))).has(IS_ERROR)).isFalse();
  }

  static Stream<Object> valuesThatAreNotTheBooleanTrue() {
    return Stream.of("true", false, 1);
  }

  private static ToolCallResultContent result() {
    return ToolCallResultContent.builder()
        .id(CALL_ID)
        .name(TOOL)
        .content(List.of(TextContent.textContent(RESULT_TEXT)))
        .build();
  }

  private static ConversationSnapshot snapshot(ToolCallResultContent result) {
    return new ConversationSnapshot(
        List.of(
            AssistantMessage.builder()
                .toolCalls(
                    List.of(
                        ToolCall.builder()
                            .id(CALL_ID)
                            .name(TOOL)
                            .arguments(Map.of("q", "a"))
                            .build()))
                .build(),
            ToolCallResultMessage.builder().results(List.of(result)).build()),
        List.of());
  }

  private static ObjectNode toolResult(JsonNode body) {
    return (ObjectNode) body.path("messages").get(1).path("content").get(0);
  }

  private JsonNode anthropicBody(ConversationSnapshot snapshot) {
    final var converter =
        new AnthropicMessageRequestConverter(new AnthropicContentConverter(objectMapper));
    final var model =
        new AnthropicChatModelConfiguration(
            new AnthropicConnection(
                new AnthropicApiBackend(
                    new AnthropicApiBackend.AnthropicApi("sk-ant-test", null, null, null, null)),
                new AnthropicModel("claude-sonnet-4-6", null),
                null));
    return com.anthropic.core.ObjectMappers.jsonMapper()
        .valueToTree(converter.toMessageCreateParams(model, null, snapshot)._body());
  }

  private JsonNode completionsBody(String providerId, ConversationSnapshot snapshot) {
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
    return ObjectMappers.jsonMapper()
        .valueToTree(converter.toRequest(spec, null, snapshot)._body());
  }

  private JsonNode responsesBody(ConversationSnapshot snapshot) {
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
    return ObjectMappers.jsonMapper()
        .valueToTree(converter.toRequest(model, null, snapshot)._body());
  }

  private Object bedrockRequest(ConversationSnapshot snapshot) {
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
    return converter.toConverseStreamRequest(model, null, snapshot);
  }

  private Object geminiContents(ConversationSnapshot snapshot) {
    return new GeminiContentRequestConverter(new GeminiContentConverter(objectMapper))
        .toContents(snapshot).stream().map(content -> content.toJson()).toList();
  }

  private List<ToolExecutionResultMessage> bridgeMessages(ConversationSnapshot snapshot) {
    final var converter =
        new ChatMessageConverterImpl(
            mock(ContentConverter.class), new ToolCallConverterImpl(objectMapper), objectMapper);
    return converter.fromToolCallResultMessage(
        (ToolCallResultMessage) snapshot.messages().getLast());
  }
}
