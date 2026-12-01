/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j;

import static io.camunda.connector.agenticai.aiagent.model.message.content.TextContent.textContent;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.ChatResponseMetadata;
import dev.langchain4j.model.output.FinishReason;
import dev.langchain4j.model.output.TokenUsage;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.tool.ToolCallConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.tool.ToolCallConverterImpl;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.MessageId;
import io.camunda.connector.agenticai.aiagent.model.message.StopReason;
import io.camunda.connector.agenticai.aiagent.model.message.SystemMessage;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.api.document.Document;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ChatMessageConverterTest {

  private static final String PROVIDER = "test-provider";
  private static final String OTHER_PROVIDER = "other-provider";

  /**
   * Echoes the thought signature of a provider through the tool call metadata, the way a custom
   * LangChain4j backed Gemini factory would.
   */
  private static final ToolCallMetadataCodec THOUGHT_SIGNATURE_CODEC =
      new ToolCallMetadataCodec(
          (toolCallId, attributes) ->
              attributes.get("thought_signature_" + toolCallId) instanceof String signature
                  ? Map.of("thoughtSignature", signature)
                  : Map.of(),
          (toolCallId, providerMetadata) ->
              providerMetadata.get("thoughtSignature") instanceof String signature
                  ? Map.of("thought_signature_" + toolCallId, signature)
                  : Map.of());

  /** Response metadata of a provider that adds fields on top of the LangChain4j base type. */
  static class ExtendedMetadata extends ChatResponseMetadata {
    private final String serviceTier;

    ExtendedMetadata(Builder builder) {
      super(builder);
      this.serviceTier = builder.serviceTier;
    }

    public String serviceTier() {
      return serviceTier;
    }

    static class Builder extends ChatResponseMetadata.Builder<Builder> {
      private String serviceTier;

      Builder serviceTier(String serviceTier) {
        this.serviceTier = serviceTier;
        return this;
      }

      @Override
      public ExtendedMetadata build() {
        return new ExtendedMetadata(this);
      }
    }
  }

  /** Token usage of a provider that adds details on top of the LangChain4j base type. */
  static class ExtendedTokenUsage extends TokenUsage {
    private final Integer cachedTokens;

    ExtendedTokenUsage(int input, int output, int cachedTokens) {
      super(input, output);
      this.cachedTokens = cachedTokens;
    }

    public Integer cachedTokens() {
      return cachedTokens;
    }
  }

  @Mock private ToolCallConverter toolCallConverter;
  @Mock private ContentConverter contentConverter;
  @Spy private ObjectMapper objectMapper = new ObjectMapper();

  @InjectMocks private ChatMessageConverterImpl chatMessageConverter;

  @Test
  void fromSystemMessage_withSingleTextContent_returnsSystemMessage() {
    SystemMessage systemMessage =
        SystemMessage.builder().content(List.of(textContent("Test system message"))).build();

    dev.langchain4j.data.message.SystemMessage result =
        chatMessageConverter.fromSystemMessage(systemMessage);

    assertThat(result.text()).isEqualTo("Test system message");
  }

  @Test
  void fromSystemMessage_withMultipleContents_throwsException() {
    SystemMessage systemMessage =
        SystemMessage.builder()
            .content(List.of(textContent("Content 1"), textContent("Content 2")))
            .build();

    assertThatThrownBy(() -> chatMessageConverter.fromSystemMessage(systemMessage))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("SystemMessage currently only supports a single TextContent block.");
  }

  @Test
  void fromUserMessage_withTextContent_returnsUserMessage() throws JsonProcessingException {
    TextContent textContent = textContent("Test user message");
    Content convertedTextContent =
        new dev.langchain4j.data.message.TextContent("Test user message");
    doReturn(convertedTextContent).when(contentConverter).convertToContent(textContent);

    UserMessage userMessage =
        UserMessage.builder().name("User").content(List.of(textContent)).build();

    dev.langchain4j.data.message.UserMessage result =
        chatMessageConverter.fromUserMessage(userMessage);

    assertThat(result.name()).isEqualTo("User");
    assertThat(result.contents()).hasSize(1).containsExactly(convertedTextContent);
  }

  @Test
  void fromUserMessage_withDocumentContent_convertsDocument() throws JsonProcessingException {
    Document document = mock(Document.class);
    DocumentContent documentContent = DocumentContent.documentContent(document);

    UserMessage userMessage =
        UserMessage.builder()
            .content(List.of(textContent("Tell me about this document"), documentContent))
            .build();

    Content convertedTextContent =
        new dev.langchain4j.data.message.TextContent("Tell me about this document");
    doReturn(convertedTextContent)
        .when(contentConverter)
        .convertToContent(textContent("Tell me about this document"));

    Content convertedDocumentContent =
        new dev.langchain4j.data.message.PdfFileContent("<base64-encoded-pdf>", "application/pdf");
    when(contentConverter.convertToContent(documentContent)).thenReturn(convertedDocumentContent);

    dev.langchain4j.data.message.UserMessage result =
        chatMessageConverter.fromUserMessage(userMessage);

    assertThat(result.contents())
        .hasSize(2)
        .containsExactly(convertedTextContent, convertedDocumentContent);
  }

  @Test
  void fromUserMessage_withEmptyContent_throwsException() {
    UserMessage userMessage = UserMessage.builder().content(Collections.emptyList()).build();

    assertThatThrownBy(() -> chatMessageConverter.fromUserMessage(userMessage))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("UserMessage content cannot be empty");
  }

  @Test
  void fromAssistantMessage_withTextContent_returnsAiMessage() {
    AssistantMessage assistantMessage =
        AssistantMessage.builder().content(List.of(textContent("Test assistant message"))).build();

    AiMessage result =
        chatMessageConverter.fromAssistantMessage(
            assistantMessage, PROVIDER, ToolCallMetadataCodec.NONE);

    assertThat(result.text()).isEqualTo("Test assistant message");
    assertThat(result.toolExecutionRequests()).isEmpty();
  }

  @Test
  void fromAssistantMessage_withoutAnyContent_returnsAiMessage() {
    AssistantMessage assistantMessage = AssistantMessage.builder().build();

    AiMessage result =
        chatMessageConverter.fromAssistantMessage(
            assistantMessage, PROVIDER, ToolCallMetadataCodec.NONE);

    assertThat(result.text()).isNull();
    assertThat(result.toolExecutionRequests()).isEmpty();
  }

  @Test
  void fromAssistantMessage_withToolCalls_includesToolExecutionRequests() {
    ToolCall toolCall = ToolCall.builder().id("toolCallId").name("toolName").build();
    AssistantMessage assistantMessage =
        AssistantMessage.builder()
            .content(List.of(textContent("Test message")))
            .toolCalls(List.of(toolCall))
            .build();

    ToolExecutionRequest toolExecutionRequest = mock(ToolExecutionRequest.class);
    when(toolCallConverter.asToolExecutionRequest(toolCall)).thenReturn(toolExecutionRequest);

    AiMessage result =
        chatMessageConverter.fromAssistantMessage(
            assistantMessage, PROVIDER, ToolCallMetadataCodec.NONE);

    assertThat(result.text()).isEqualTo("Test message");
    assertThat(result.toolExecutionRequests()).hasSize(1);
    assertThat(result.toolExecutionRequests().getFirst()).isSameAs(toolExecutionRequest);
  }

  @Test
  void fromAssistantMessage_withMultipleContents_throwsException() {
    AssistantMessage assistantMessage =
        AssistantMessage.builder()
            .content(
                List.of(
                    textContent("Content 1"),
                    textContent("Content 2"),
                    DocumentContent.documentContent(mock(Document.class))))
            .build();

    assertThatThrownBy(() ->
            chatMessageConverter.fromAssistantMessage(
                assistantMessage, PROVIDER, ToolCallMetadataCodec.NONE))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining(
            "AiMessage currently only supports a single TextContent block, 3 content blocks found instead.");
  }

  /**
   * Provider tool call metadata carries data the provider requires us to echo back verbatim on the
   * next request - most notably Gemini 3 thought signatures, without which a follow-up request
   * containing function calls is rejected with a 400. It must survive the round trip through the
   * conversation history, attached to the specific tool call it belongs to and namespaced by the
   * provider. Only the {@code thought_signature_*} entry for this tool call survives - a decoy key
   * and an unrelated tool call's signature prove the codec narrows the dump to this one tool call,
   * it does not pass everything through unfiltered.
   */
  @Test
  void assistantMessageRoundTrip_preservesToolCallThoughtSignature() {
    final var toolExecutionRequest =
        ToolExecutionRequest.builder().id("toolCallId").name("toolName").build();
    final var attributes =
        Map.<String, Object>of(
            "thought_signature_toolCallId",
            "c2lnbmF0dXJl",
            "thought_signature_someOtherToolCallId",
            "unrelated-signature",
            "raw_http_response",
            "should-be-dropped");
    final var aiMessage =
        AiMessage.builder()
            .text("AI response")
            .toolExecutionRequests(List.of(toolExecutionRequest))
            .attributes(attributes)
            .build();
    final var chatResponse =
        new ChatResponse.Builder()
            .aiMessage(aiMessage)
            .metadata(ChatResponseMetadata.builder().finishReason(FinishReason.STOP).build())
            .build();

    final var toolCall = ToolCall.builder().id("toolCallId").name("toolName").build();
    when(toolCallConverter.asToolCall(toolExecutionRequest)).thenReturn(toolCall);

    final var assistantMessage =
        chatMessageConverter.toAssistantMessage(chatResponse, PROVIDER, THOUGHT_SIGNATURE_CODEC);

    assertThat(assistantMessage.toolCalls()).hasSize(1);

    final var decoratedToolCall = assistantMessage.toolCalls().getFirst();
    assertThat(decoratedToolCall.id()).isEqualTo("toolCallId");
    assertThat(decoratedToolCall.metadata())
        .containsExactly(entry(PROVIDER, Map.of("thoughtSignature", "c2lnbmF0dXJl")));

    when(toolCallConverter.asToolExecutionRequest(decoratedToolCall))
        .thenReturn(toolExecutionRequest);

    assertThat(
            chatMessageConverter
                .fromAssistantMessage(assistantMessage, PROVIDER, THOUGHT_SIGNATURE_CODEC)
                .attributes())
        .isEqualTo(Map.of("thought_signature_toolCallId", "c2lnbmF0dXJl"));
  }

  @Test
  void toAssistantMessage_containsOnlyBasicMetadata() {
    final var aiMessage = AiMessage.builder().text("AI response").build();

    final var chatResponseMetadata =
        new ExtendedMetadata.Builder()
            .serviceTier("super-premium")
            .id("chatcmpl-123")
            .modelName("my-model")
            .finishReason(FinishReason.TOOL_EXECUTION)
            .tokenUsage(new ExtendedTokenUsage(10, 20, 1))
            .build();
    final var chatResponse =
        new ChatResponse.Builder().aiMessage(aiMessage).metadata(chatResponseMetadata).build();

    final var result =
        chatMessageConverter.toAssistantMessage(chatResponse, PROVIDER, ToolCallMetadataCodec.NONE);

    assertThat(result.metadata().get("framework"))
        .asInstanceOf(InstanceOfAssertFactories.MAP)
        .containsExactly(
            entry("id", "chatcmpl-123"),
            entry("model", "my-model"),
            entry("finishReason", "TOOL_EXECUTION"),
            entry(
                "tokenUsage",
                Map.of(
                    "inputTokenCount",
                    10,
                    "outputTokenCount",
                    20,
                    "totalTokenCount",
                    30,
                    "cachedTokens",
                    1)));
  }

  @Test
  void toAssistantMessage_toolCallWithoutMatchingThoughtSignature_hasNoMetadata() {
    final var toolExecutionRequest =
        ToolExecutionRequest.builder().id("toolCallId").name("toolName").build();
    final var aiMessage =
        AiMessage.builder()
            .text("AI response")
            .toolExecutionRequests(List.of(toolExecutionRequest))
            .build();
    final var chatResponse =
        new ChatResponse.Builder()
            .aiMessage(aiMessage)
            .metadata(ChatResponseMetadata.builder().finishReason(FinishReason.STOP).build())
            .build();

    final var toolCall = ToolCall.builder().id("toolCallId").name("toolName").build();
    when(toolCallConverter.asToolCall(toolExecutionRequest)).thenReturn(toolCall);

    final var result =
        chatMessageConverter.toAssistantMessage(chatResponse, PROVIDER, THOUGHT_SIGNATURE_CODEC);

    assertThat(result.toolCalls()).hasSize(1);
    assertThat(result.toolCalls().getFirst().metadata()).isNullOrEmpty();
  }

  @Test
  void toAssistantMessage_withCodecWithoutData_neverAddsToolCallMetadata() {
    final var toolExecutionRequest =
        ToolExecutionRequest.builder().id("toolCallId").name("toolName").build();
    final var attributes =
        Map.<String, Object>of(
            "thought_signature_toolCallId", "c2lnbmF0dXJl", "raw_http_response", "leak-risk");
    final var aiMessage =
        AiMessage.builder()
            .text("AI response")
            .toolExecutionRequests(List.of(toolExecutionRequest))
            .attributes(attributes)
            .build();
    final var chatResponse =
        new ChatResponse.Builder()
            .aiMessage(aiMessage)
            .metadata(ChatResponseMetadata.builder().finishReason(FinishReason.STOP).build())
            .build();

    final var toolCall = ToolCall.builder().id("toolCallId").name("toolName").build();
    when(toolCallConverter.asToolCall(toolExecutionRequest)).thenReturn(toolCall);

    final var assistantMessage =
        chatMessageConverter.toAssistantMessage(chatResponse, PROVIDER, ToolCallMetadataCodec.NONE);

    assertThat(assistantMessage.toolCalls()).hasSize(1);
    assertThat(assistantMessage.toolCalls().getFirst().metadata()).isNullOrEmpty();
  }

  @Test
  void toAssistantMessage_withEmptyWriterResult_storesNoToolCallMetadata() {
    final var writerCalls = new ArrayList<Map.Entry<String, Map<String, Object>>>();
    final var codec =
        new ToolCallMetadataCodec(
            (toolCallId, attributes) -> {
              writerCalls.add(entry(toolCallId, attributes));
              return Map.of();
            },
            (toolCallId, providerMetadata) -> Map.of());

    final var toolExecutionRequest =
        ToolExecutionRequest.builder().id("toolCallId").name("toolName").build();
    final var attributes = Map.<String, Object>of("raw_http_response", "irrelevant");
    final var aiMessage =
        AiMessage.builder()
            .text("AI response")
            .toolExecutionRequests(List.of(toolExecutionRequest))
            .attributes(attributes)
            .build();
    final var chatResponse = ChatResponse.builder().aiMessage(aiMessage).build();

    final var toolCall = ToolCall.builder().id("toolCallId").name("toolName").build();
    when(toolCallConverter.asToolCall(toolExecutionRequest)).thenReturn(toolCall);

    final var assistantMessage =
        chatMessageConverter.toAssistantMessage(chatResponse, PROVIDER, codec);

    assertThat(writerCalls).containsExactly(entry("toolCallId", attributes));
    assertThat(assistantMessage.toolCalls()).hasSize(1);
    assertThat(assistantMessage.toolCalls().getFirst().metadata()).isNullOrEmpty();
  }

  @Test
  void fromAssistantMessage_withCodecWithoutData_neverRestoresAttributes() {
    final var toolCall =
        ToolCall.builder()
            .id("toolCallId")
            .name("toolName")
            .metadata(Map.of(PROVIDER, Map.of("thoughtSignature", "c2lnbmF0dXJl")))
            .build();
    final var assistantMessage =
        AssistantMessage.builder()
            .content(List.of(textContent("Test message")))
            .toolCalls(List.of(toolCall))
            .build();

    when(toolCallConverter.asToolExecutionRequest(toolCall))
        .thenReturn(mock(ToolExecutionRequest.class));

    assertThat(
            chatMessageConverter
                .fromAssistantMessage(assistantMessage, PROVIDER, ToolCallMetadataCodec.NONE)
                .attributes())
        .isEmpty();
  }

  @Test
  void fromAssistantMessage_withMetadataOfOtherProviderOnly_neverCallsReaderAndRestoresNothing() {
    final var toolCall =
        ToolCall.builder()
            .id("toolCallId")
            .name("toolName")
            .metadata(Map.of(OTHER_PROVIDER, Map.of("thoughtSignature", "c2lnbmF0dXJl")))
            .build();
    final var assistantMessage =
        AssistantMessage.builder()
            .content(List.of(textContent("Test message")))
            .toolCalls(List.of(toolCall))
            .build();

    final var readerCalls = new ArrayList<Map.Entry<String, Map<?, ?>>>();
    final var codec =
        new ToolCallMetadataCodec(
            (toolCallId, attributes) -> Map.of(),
            (toolCallId, providerMetadata) -> {
              readerCalls.add(entry(toolCallId, providerMetadata));
              return Map.of("thought_signature_" + toolCallId, "must-not-be-restored");
            });

    when(toolCallConverter.asToolExecutionRequest(toolCall))
        .thenReturn(mock(ToolExecutionRequest.class));

    assertThat(
            chatMessageConverter
                .fromAssistantMessage(assistantMessage, PROVIDER, codec)
                .attributes())
        .isEmpty();
    assertThat(readerCalls).isEmpty();
  }

  @Test
  void fromAssistantMessage_withMetadataOfSeveralProviders_passesOnlyOwnEntryToReader() {
    final var toolCall =
        ToolCall.builder()
            .id("toolCallId")
            .name("toolName")
            .metadata(
                Map.of(
                    PROVIDER,
                    Map.of("thoughtSignature", "own-signature"),
                    OTHER_PROVIDER,
                    Map.of("thoughtSignature", "foreign-signature")))
            .build();
    final var assistantMessage =
        AssistantMessage.builder()
            .content(List.of(textContent("Test message")))
            .toolCalls(List.of(toolCall))
            .build();

    final var readerCalls = new ArrayList<Map.Entry<String, Map<?, ?>>>();
    final var codec =
        new ToolCallMetadataCodec(
            (toolCallId, attributes) -> Map.of(),
            (toolCallId, providerMetadata) -> {
              readerCalls.add(entry(toolCallId, providerMetadata));
              return THOUGHT_SIGNATURE_CODEC.reader().read(toolCallId, providerMetadata);
            });

    when(toolCallConverter.asToolExecutionRequest(toolCall))
        .thenReturn(mock(ToolExecutionRequest.class));

    assertThat(
            chatMessageConverter
                .fromAssistantMessage(assistantMessage, PROVIDER, codec)
                .attributes())
        .isEqualTo(Map.of("thought_signature_toolCallId", "own-signature"));
    assertThat(readerCalls)
        .containsExactly(entry("toolCallId", Map.of("thoughtSignature", "own-signature")));
  }

  private static final ToolCall.InvalidJsonArguments INVALID_ARGUMENTS =
      new ToolCall.InvalidJsonArguments("{\"q\": \"a", "the JSON ends");

  private static ToolCall markedCall() {
    return new ToolCall(
        "toolCallId", "toolName", Map.of(), null, ToolCall.DEFAULT_KIND, null, INVALID_ARGUMENTS);
  }

  @Test
  void toAssistantMessage_withCodecThatWritesData_mergesTheRawArgumentsIntoTheProviderEntry() {
    final var toolExecutionRequest =
        ToolExecutionRequest.builder().id("toolCallId").name("toolName").build();
    final var aiMessage =
        AiMessage.builder()
            .toolExecutionRequests(List.of(toolExecutionRequest))
            .attributes(Map.of("anything", "x"))
            .build();
    final var codec =
        new ToolCallMetadataCodec(
            (toolCallId, attributes) ->
                Map.of(
                    "thoughtSignature",
                    "c2lnbmF0dXJl",
                    ToolCall.METADATA_INVALID_ARGUMENTS,
                    "codec-value"),
            (toolCallId, providerMetadata) -> Map.of());
    when(toolCallConverter.asToolCall(toolExecutionRequest)).thenReturn(markedCall());

    final var toolCall =
        chatMessageConverter
            .toAssistantMessage(
                ChatResponse.builder().aiMessage(aiMessage).build(), PROVIDER, codec)
            .toolCalls()
            .getFirst();

    assertThat(toolCall)
        .isEqualTo(
            markedCall()
                .withMetadata(
                    Map.of(
                        PROVIDER,
                        Map.of(
                            "thoughtSignature",
                            "c2lnbmF0dXJl",
                            ToolCall.METADATA_INVALID_ARGUMENTS,
                            "{\"q\": \"a"))));
  }

  @Test
  void fromAssistantMessage_neverPassesTheRawArgumentsToTheReader() {
    final var withData =
        ToolCall.builder()
            .id("toolCallId")
            .name("toolName")
            .metadata(
                Map.of(
                    PROVIDER,
                    Map.of(
                        "thoughtSignature",
                        "own-signature",
                        ToolCall.METADATA_INVALID_ARGUMENTS,
                        "{\"q\": \"a")))
            .build();
    final var onlyRaw =
        ToolCall.builder()
            .id("otherCallId")
            .name("toolName")
            .metadata(Map.of(PROVIDER, Map.of(ToolCall.METADATA_INVALID_ARGUMENTS, "{\"q\": \"a")))
            .build();
    final var assistantMessage =
        AssistantMessage.builder().toolCalls(List.of(withData, onlyRaw)).build();
    final var readerCalls = new ArrayList<Map.Entry<String, Map<?, ?>>>();
    final var codec =
        new ToolCallMetadataCodec(
            (toolCallId, attributes) -> Map.of(),
            (toolCallId, providerMetadata) -> {
              readerCalls.add(entry(toolCallId, providerMetadata));
              return THOUGHT_SIGNATURE_CODEC.reader().read(toolCallId, providerMetadata);
            });
    when(toolCallConverter.asToolExecutionRequest(withData))
        .thenReturn(mock(ToolExecutionRequest.class));
    when(toolCallConverter.asToolExecutionRequest(onlyRaw))
        .thenReturn(mock(ToolExecutionRequest.class));

    final var attributes =
        chatMessageConverter.fromAssistantMessage(assistantMessage, PROVIDER, codec).attributes();

    assertThat(attributes).isEqualTo(Map.of("thought_signature_toolCallId", "own-signature"));
    assertThat(readerCalls)
        .containsExactly(entry("toolCallId", Map.of("thoughtSignature", "own-signature")));
  }

  @ParameterizedTest
  @ValueSource(strings = {PROVIDER, OTHER_PROVIDER})
  void
      fromAssistantMessage_withInvalidRawArguments_replaysEmptyArgumentsForTheOwnAndForAnotherProvider(
          String provider) {
    final var converter =
        new ChatMessageConverterImpl(
            contentConverter, new ToolCallConverterImpl(objectMapper), objectMapper);
    final var stored =
        markedCall()
            .withUnparsedArguments(PROVIDER, INVALID_ARGUMENTS)
            .withInvalidJsonArguments(null);

    final var aiMessage =
        converter.fromAssistantMessage(
            AssistantMessage.builder().toolCalls(List.of(stored)).build(),
            provider,
            ToolCallMetadataCodec.NONE);

    assertThat(aiMessage.toolExecutionRequests())
        .singleElement()
        .extracting(ToolExecutionRequest::arguments)
        .isEqualTo("{}");
  }

  @Test
  void toAssistantMessage_convertsFromChatResponse() {
    final var aiMessage = AiMessage.builder().text("AI response").build();

    final var chatResponseMetadata =
        ChatResponseMetadata.builder()
            .id("chatcmpl-123")
            .modelName("my-model")
            .finishReason(FinishReason.STOP)
            .tokenUsage(new TokenUsage(10, 20))
            .build();

    final var chatResponse =
        new ChatResponse.Builder().aiMessage(aiMessage).metadata(chatResponseMetadata).build();

    final var result =
        chatMessageConverter.toAssistantMessage(chatResponse, PROVIDER, ToolCallMetadataCodec.NONE);

    assertThat(result.content())
        .hasSize(1)
        .satisfiesExactly(content -> {
          assertThat(content).isInstanceOf(TextContent.class);
          assertThat(((TextContent) content).text()).isEqualTo("AI response");
        });

    assertThat(result.modelId()).isEqualTo("my-model");
    assertThat(result.messageId()).isEqualTo("chatcmpl-123");

    assertThat(result.metadata()).containsKey("timestamp");
    assertThat((ZonedDateTime) result.metadata().get("timestamp"))
        .isCloseTo(ZonedDateTime.now(), within(1, ChronoUnit.SECONDS));
    assertThat(result.metadata()).containsKey("framework");
    assertThat(result.metadata().get("framework"))
        .asInstanceOf(InstanceOfAssertFactories.MAP)
        .containsExactly(
            entry("id", "chatcmpl-123"),
            entry("model", "my-model"),
            entry("finishReason", "STOP"),
            entry(
                "tokenUsage",
                Map.of("inputTokenCount", 10, "outputTokenCount", 20, "totalTokenCount", 30)));
  }

  @Test
  void toAssistantMessage_omitsModelFromFrameworkMetadata_whenNotSet() {
    final var aiMessage = AiMessage.builder().text("AI response").build();

    final var chatResponseMetadata =
        ChatResponseMetadata.builder()
            .id("chatcmpl-123")
            .finishReason(FinishReason.STOP)
            .tokenUsage(new TokenUsage(10, 20))
            .build();

    final var chatResponse =
        new ChatResponse.Builder().aiMessage(aiMessage).metadata(chatResponseMetadata).build();

    final var result =
        chatMessageConverter.toAssistantMessage(chatResponse, PROVIDER, ToolCallMetadataCodec.NONE);

    assertThat(result.metadata().get("framework"))
        .asInstanceOf(InstanceOfAssertFactories.MAP)
        .containsExactly(
            entry("id", "chatcmpl-123"),
            entry("finishReason", "STOP"),
            entry(
                "tokenUsage",
                Map.of("inputTokenCount", 10, "outputTokenCount", 20, "totalTokenCount", 30)));
  }

  @Test
  void toAssistantMessage_convertsFromChatResponse_withoutContentText() {
    final var aiMessage = AiMessage.builder().build();

    final var chatResponseMetadata =
        ChatResponseMetadata.builder()
            .id("chatcmpl-123")
            .modelName("my-model")
            .finishReason(FinishReason.CONTENT_FILTER)
            .tokenUsage(new TokenUsage(10, 0))
            .build();

    final var chatResponse =
        new ChatResponse.Builder().aiMessage(aiMessage).metadata(chatResponseMetadata).build();

    final var result =
        chatMessageConverter.toAssistantMessage(chatResponse, PROVIDER, ToolCallMetadataCodec.NONE);

    assertThat(result.content()).isEmpty();

    assertThat(result.metadata()).containsKey("framework");
    assertThat(result.metadata().get("framework"))
        .asInstanceOf(InstanceOfAssertFactories.MAP)
        .containsExactly(
            entry("id", "chatcmpl-123"),
            entry("model", "my-model"),
            entry("finishReason", "CONTENT_FILTER"),
            entry(
                "tokenUsage",
                Map.of("inputTokenCount", 10, "outputTokenCount", 0, "totalTokenCount", 10)));
  }

  @Test
  void toAssistantMessage_ignoresBlankText() {
    final var aiMessage = AiMessage.builder().text("   ").build();

    final var chatResponse = new ChatResponse.Builder().aiMessage(aiMessage).build();

    final var result =
        chatMessageConverter.toAssistantMessage(chatResponse, PROVIDER, ToolCallMetadataCodec.NONE);

    assertThat(result.content()).isEmpty();
  }

  @Test
  void toAssistantMessage_convertsFromChatResponse_withoutMetadata() {
    final var chatResponse =
        new ChatResponse.Builder().aiMessage(AiMessage.builder().build()).build();

    final var result =
        chatMessageConverter.toAssistantMessage(chatResponse, PROVIDER, ToolCallMetadataCodec.NONE);

    assertThat(result.metadata()).containsKey("framework");
    assertThat(result.metadata().get("framework"))
        .isNotNull()
        .asInstanceOf(InstanceOfAssertFactories.MAP)
        .isEmpty();
  }

  @ParameterizedTest
  @MethodSource("finishReasonToStopReasonMappings")
  void toAssistantMessage_mapsFinishReasonToStopReason(
      FinishReason finishReason, StopReason expectedStopReason) {
    final var aiMessage = AiMessage.builder().text("AI response").build();

    final var chatResponseMetadata =
        ChatResponseMetadata.builder()
            .id("chatcmpl-123")
            .modelName("my-model")
            .finishReason(finishReason)
            .tokenUsage(new TokenUsage(10, 20))
            .build();

    final var chatResponse =
        new ChatResponse.Builder().aiMessage(aiMessage).metadata(chatResponseMetadata).build();

    final var result =
        chatMessageConverter.toAssistantMessage(chatResponse, PROVIDER, ToolCallMetadataCodec.NONE);

    assertThat(result.stopReason()).isEqualTo(expectedStopReason);
  }

  private static Stream<Arguments> finishReasonToStopReasonMappings() {
    return Stream.of(
        Arguments.of(FinishReason.STOP, StopReason.STOP),
        Arguments.of(FinishReason.LENGTH, StopReason.LENGTH),
        Arguments.of(FinishReason.TOOL_EXECUTION, StopReason.TOOL_USE),
        Arguments.of(
            FinishReason.CONTENT_FILTER, new StopReason.UnknownStopReason("CONTENT_FILTER")),
        Arguments.of(FinishReason.OTHER, new StopReason.UnknownStopReason("OTHER")));
  }

  @Test
  void toAssistantMessage_toleratesMissingModelIdAndMessageIdInResponseMetadata() {
    final var aiMessage = AiMessage.builder().text("AI response").build();

    // no id()/modelName() set — only finish reason and token usage present
    final var chatResponseMetadata =
        ChatResponseMetadata.builder()
            .finishReason(FinishReason.STOP)
            .tokenUsage(new TokenUsage(10, 20))
            .build();

    final var chatResponse =
        new ChatResponse.Builder().aiMessage(aiMessage).metadata(chatResponseMetadata).build();

    final var result =
        chatMessageConverter.toAssistantMessage(chatResponse, PROVIDER, ToolCallMetadataCodec.NONE);

    assertThat(result.modelId()).isNull();
    assertThat(result.messageId()).isNull();
  }

  @Test
  void toAssistantMessage_withToolExecutionRequests_convertsToolCalls() {
    final var toolExecutionRequest =
        ToolExecutionRequest.builder().id("toolCallId").name("toolName").build();

    final var aiMessage =
        AiMessage.builder()
            .text("AI response")
            .toolExecutionRequests(List.of(toolExecutionRequest))
            .build();

    final var chatResponse = ChatResponse.builder().aiMessage(aiMessage).build();

    ToolCall toolCall = ToolCall.builder().id("toolCallId").name("toolName").build();
    when(toolCallConverter.asToolCall(toolExecutionRequest)).thenReturn(toolCall);

    AssistantMessage result =
        chatMessageConverter.toAssistantMessage(chatResponse, PROVIDER, ToolCallMetadataCodec.NONE);

    assertThat(result.toolCalls()).hasSize(1).containsExactly(toolCall);
  }

  @Test
  void fromToolCallResultMessage_convertsToolCallResults() {
    ToolCallResultContent toolCallResultContent =
        ToolCallResultContent.builder()
            .id("toolCallId")
            .name("toolName")
            .content(List.of(TextContent.textContent("Hello, world!")))
            .build();
    ToolCallResultMessage toolCallResultMessage =
        ToolCallResultMessage.builder().results(List.of(toolCallResultContent)).build();

    ToolExecutionResultMessage toolExecutionResultMessage =
        new ToolExecutionResultMessage("toolCallId", "toolName", "Hello, world!");
    when(toolCallConverter.asToolExecutionResultMessage(toolCallResultContent))
        .thenReturn(toolExecutionResultMessage);

    List<ToolExecutionResultMessage> result =
        chatMessageConverter.fromToolCallResultMessage(toolCallResultMessage);

    assertThat(result).hasSize(1).containsExactly(toolExecutionResultMessage);
  }

  @Test
  void map_withSystemMessage_returnsListWithSystemMessage() {
    SystemMessage systemMessage =
        SystemMessage.builder().content(List.of(textContent("Test system message"))).build();

    List<ChatMessage> result =
        chatMessageConverter.map(systemMessage, PROVIDER, ToolCallMetadataCodec.NONE);

    assertThat(result)
        .hasSize(1)
        .satisfiesExactly(chatMessage -> {
          assertThat(chatMessage).isInstanceOf(dev.langchain4j.data.message.SystemMessage.class);
          assertThat(((dev.langchain4j.data.message.SystemMessage) chatMessage).text())
              .isEqualTo("Test system message");
        });
  }

  @Test
  void map_withListOfMessages_returnsListOfChatMessages() {
    SystemMessage systemMessage =
        SystemMessage.builder().content(List.of(textContent("System message"))).build();

    UserMessage userMessage =
        UserMessage.builder().content(List.of(textContent("User message"))).build();

    List<ChatMessage> result =
        chatMessageConverter.map(
            List.of(systemMessage, userMessage), PROVIDER, ToolCallMetadataCodec.NONE);

    assertThat(result).hasSize(2);
    assertThat(result.get(0)).isInstanceOf(dev.langchain4j.data.message.SystemMessage.class);
    assertThat(result.get(1)).isInstanceOf(dev.langchain4j.data.message.UserMessage.class);
  }

  @Test
  void map_withUnknownMessageType_throwsException() {
    Message unknownMessage =
        new Message() {
          @Override
          public MessageId id() {
            return MessageId.of(UUID.randomUUID());
          }

          @Override
          public Map<String, Object> metadata() {
            return Collections.emptyMap();
          }
        };

    assertThatThrownBy(
            () -> chatMessageConverter.map(unknownMessage, PROVIDER, ToolCallMetadataCodec.NONE))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Unknown message type");
  }
}
