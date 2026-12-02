/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic;

import static io.camunda.connector.agenticai.aiagent.agent.AgentErrorCodes.ERROR_CODE_FAILED_MODEL_CALL;
import static io.camunda.connector.agenticai.aiagent.agent.AgentErrorCodes.ERROR_CODE_UNSUPPORTED_MODEL_CONFIGURATION;
import static io.camunda.connector.agenticai.aiagent.chatmodel.LogEventsTestSupport.logsOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import ch.qos.logback.classic.Level;
import com.anthropic.client.AnthropicClientImpl;
import com.anthropic.core.ClientOptions;
import com.anthropic.core.RequestOptions;
import com.anthropic.core.http.Headers;
import com.anthropic.core.http.HttpClient;
import com.anthropic.core.http.HttpRequest;
import com.anthropic.core.http.HttpResponse;
import com.anthropic.errors.AnthropicInvalidDataException;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.camunda.connector.agenticai.aiagent.TestAgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatModelRejectedException;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatModelRejectedException.PartialResult;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatRequest;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatResult;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ContentFilteredException;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ContextWindowExceededException;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.AgentMetrics;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.StopReason;
import io.camunda.connector.agenticai.aiagent.model.message.StopReason.UnknownStopReason;
import io.camunda.connector.agenticai.aiagent.model.message.SystemMessage;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.AgentDocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ProviderContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ReasoningContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.request.ResponseConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.ResponseFormatConfiguration.JsonResponseFormatConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.ResponseFormatConfiguration.TextResponseFormatConfiguration;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.request.AgentTaskResponseConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicApiBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicCustomBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicConnection;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel.AnthropicEffort;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel.AnthropicModelParameters;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel.AnthropicPromptCaching;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel.AnthropicThinking;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel.ThinkingDisplay;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel.ThinkingMode;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicCustomEndpointAuthentication.NoAuthentication;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.error.ConnectorException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.skyscreamer.jsonassert.JSONAssert;

class AnthropicChatModelTest {

  private static final Content UNEXPANDED_DOCUMENT =
      new AgentDocumentContent(AgentDocumentId.of("doc-1"), DocumentDelivery.CONTENT, null);

  private static final ChatRequest REQUEST =
      request(
          UserMessage.builder()
              .content(List.of(TextContent.textContent("What is the weather in Berlin?")))
              .build());

  private static final String TEXT_ANSWER_STREAM =
      """
      event: message_start
      data: {"type":"message_start","message":{"id":"msg_1","type":"message","role":"assistant","model":"claude-sonnet-4-6","content":[],"stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":10,"output_tokens":1}}}

      event: content_block_start
      data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}

      event: content_block_delta
      data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"It is sunny."}}

      event: content_block_stop
      data: {"type":"content_block_stop","index":0}

      event: message_delta
      data: {"type":"message_delta","delta":{"stop_reason":"end_turn","stop_sequence":null},"usage":{"output_tokens":5}}

      event: message_stop
      data: {"type":"message_stop"}

      """;

  private final FakeHttpClient httpClient = new FakeHttpClient();

  private final AnthropicChatModel chatModel = chatModel(configuration(null));

  @Nested
  class Messages {

    @Test
    void sendsTheConvertedConversationAsOneStreamingRequest() throws Exception {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);
      final var request =
          request(
              REQUEST.snapshot(),
              new AgentTaskResponseConfiguration(
                  new JsonResponseFormatConfiguration(
                      Map.of("type", "object", "required", List.of("forecast")), null),
                  null));

      chatModel.execute(request);

      assertThat(httpClient.requestBodies).hasSize(1);
      JSONAssert.assertEquals(
          """
          {
            "model": "claude-sonnet-4-6",
            "max_tokens": 4096,
            "messages": [
              {
                "role": "user",
                "content": [{"type": "text", "text": "What is the weather in Berlin?"}]
              }
            ],
            "output_config": {
              "format": {
                "type": "json_schema",
                "schema": {"type": "object", "required": ["forecast"]}
              }
            },
            "stream": true
          }
          """,
          httpClient.requestBodies.getFirst(),
          true);
    }

    @Test
    void sendsTheSystemMessageAsTopLevelSystemPrompt() throws Exception {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);

      chatModel.execute(
          request(
              SystemMessage.builder().content(List.of(TextContent.textContent("sys"))).build(),
              UserMessage.builder().content(List.of(TextContent.textContent("hi"))).build()));

      JSONAssert.assertEquals(
          """
          {
            "model": "claude-sonnet-4-6",
            "max_tokens": 4096,
            "system": "sys",
            "messages": [{"role": "user", "content": [{"type": "text", "text": "hi"}]}],
            "stream": true
          }
          """,
          httpClient.requestBodies.getFirst(),
          true);
    }

    @Test
    void sendsToolDefinitionsAsTools() throws Exception {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);
      final var snapshot =
          new ConversationSnapshot(
              List.of(
                  UserMessage.builder().content(List.of(TextContent.textContent("hi"))).build()),
              List.of(
                  ToolDefinition.builder()
                      .name("SuperfluxProduct")
                      .description("desc")
                      .inputSchema(
                          Map.of(
                              "type",
                              "object",
                              "properties",
                              Map.of("quantity", Map.of("type", "integer")),
                              "required",
                              List.of("quantity")))
                      .build()));

      chatModel.execute(request(snapshot, null));

      JSONAssert.assertEquals(
          """
          {
            "model": "claude-sonnet-4-6",
            "max_tokens": 4096,
            "messages": [{"role": "user", "content": [{"type": "text", "text": "hi"}]}],
            "tools": [
              {
                "name": "SuperfluxProduct",
                "description": "desc",
                "input_schema": {
                  "type": "object",
                  "properties": {"quantity": {"type": "integer"}},
                  "required": ["quantity"]
                }
              }
            ],
            "stream": true
          }
          """,
          httpClient.requestBodies.getFirst(),
          true);
    }

    @Test
    void sendsToolCallsAndTheirResults() throws Exception {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);

      chatModel.execute(
          request(
              UserMessage.builder()
                  .content(List.of(TextContent.textContent("please call the tool")))
                  .build(),
              AssistantMessage.builder()
                  .toolCalls(List.of(new ToolCall("toolu_1", "get_weather", Map.of("a", 5))))
                  .build(),
              ToolCallResultMessage.builder()
                  .results(
                      List.of(
                          ToolCallResultContent.builder()
                              .id("toolu_1")
                              .name("get_weather")
                              .content(List.of(TextContent.textContent("result")))
                              .build()))
                  .build()));

      JSONAssert.assertEquals(
          """
          {
            "model": "claude-sonnet-4-6",
            "max_tokens": 4096,
            "messages": [
              {"role": "user", "content": [{"type": "text", "text": "please call the tool"}]},
              {
                "role": "assistant",
                "content": [{"type": "tool_use", "id": "toolu_1", "name": "get_weather", "input": {"a": 5}}]
              },
              {
                "role": "user",
                "content": [
                  {"type": "tool_result", "tool_use_id": "toolu_1", "content": [{"type": "text", "text": "result"}]}
                ]
              }
            ],
            "stream": true
          }
          """,
          httpClient.requestBodies.getFirst(),
          true);
    }

    @Test
    void replaysServerToolBlocksInOrder() throws Exception {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);

      chatModel.execute(
          request(
              AssistantMessage.builder()
                  .content(
                      List.of(
                          TextContent.textContent("working"),
                          new ProviderContent(
                              "anthropic",
                              Map.of(
                                  "id",
                                  "srvtoolu_01",
                                  "name",
                                  "code_execution",
                                  "type",
                                  "server_tool_use",
                                  "input",
                                  Map.of("code", "print(1)")),
                              null),
                          new ProviderContent(
                              "anthropic",
                              Map.of(
                                  "tool_use_id",
                                  "srvtoolu_01",
                                  "type",
                                  "code_execution_tool_result",
                                  "content",
                                  Map.of(
                                      "type",
                                      "code_execution_result",
                                      "stdout",
                                      "1\n",
                                      "stderr",
                                      "",
                                      "return_code",
                                      0L)),
                              null),
                          TextContent.textContent("done")))
                  .build()));

      JSONAssert.assertEquals(
          """
          {
            "model": "claude-sonnet-4-6",
            "max_tokens": 4096,
            "messages": [
              {
                "role": "assistant",
                "content": [
                  {"type": "text", "text": "working"},
                  {"type": "server_tool_use", "id": "srvtoolu_01", "name": "code_execution", "input": {"code": "print(1)"}},
                  {
                    "type": "code_execution_tool_result",
                    "tool_use_id": "srvtoolu_01",
                    "content": {"type": "code_execution_result", "stdout": "1\\n", "stderr": "", "return_code": 0}
                  },
                  {"type": "text", "text": "done"}
                ]
              }
            ],
            "stream": true
          }
          """,
          httpClient.requestBodies.getFirst(),
          true);
    }

    @ParameterizedTest
    @MethodSource("contentBeforeToolCalls")
    void appendsToolCallsAfterTheContentBlocks(Content content, String expectedBody)
        throws Exception {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);

      chatModel.execute(
          request(
              AssistantMessage.builder()
                  .content(List.of(content))
                  .toolCalls(
                      List.of(new ToolCall("toolu_1", "get_weather", Map.of("city", "Berlin"))))
                  .build()));

      JSONAssert.assertEquals(expectedBody, httpClient.requestBodies.getFirst(), true);
    }

    static Stream<Arguments> contentBeforeToolCalls() {
      return Stream.of(
          arguments(
              new ReasoningContent(
                  "anthropic",
                  Map.of(
                      "type", "thinking",
                      "thinking", "Let me think it through",
                      "signature", "sig-123"),
                  null,
                  null),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "messages": [
                  {
                    "role": "assistant",
                    "content": [
                      {"type": "thinking", "thinking": "Let me think it through", "signature": "sig-123"},
                      {"type": "tool_use", "id": "toolu_1", "name": "get_weather", "input": {"city": "Berlin"}}
                    ]
                  }
                ],
                "stream": true
              }
              """),
          arguments(
              new ProviderContent(
                  "anthropic",
                  Map.of(
                      "id", "srvtoolu_01",
                      "name", "code_execution",
                      "type", "server_tool_use",
                      "input", Map.of("code", "print(1)")),
                  null),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "messages": [
                  {
                    "role": "assistant",
                    "content": [
                      {"type": "server_tool_use", "id": "srvtoolu_01", "name": "code_execution", "input": {"code": "print(1)"}},
                      {"type": "tool_use", "id": "toolu_1", "name": "get_weather", "input": {"city": "Berlin"}}
                    ]
                  }
                ],
                "stream": true
              }
              """));
    }

    @ParameterizedTest
    @MethodSource("userContent")
    void mapsUserContentToBlocks(Content content, String expectedBody) throws Exception {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);

      chatModel.execute(request(UserMessage.builder().content(List.of(content)).build()));

      JSONAssert.assertEquals(expectedBody, httpClient.requestBodies.getFirst(), true);
    }

    static Stream<Arguments> userContent() {
      return Stream.of(
          arguments(
              new DocumentContent(document("image-png", "image/png", "ABC"), null),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "messages": [
                  {
                    "role": "user",
                    "content": [{"type": "image", "source": {"type": "base64", "media_type": "image/png", "data": "QUJD"}}]
                  }
                ],
                "stream": true
              }
              """),
          arguments(
              new DocumentContent(
                  document("image-png-charset", "image/png; charset=UTF-8", "ABC"), null),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "messages": [
                  {
                    "role": "user",
                    "content": [{"type": "image", "source": {"type": "base64", "media_type": "image/png", "data": "QUJD"}}]
                  }
                ],
                "stream": true
              }
              """),
          arguments(
              new DocumentContent(document("pdf", "application/pdf", "PDFCONTENT"), null),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "messages": [
                  {
                    "role": "user",
                    "content": [
                      {"type": "document", "source": {"type": "base64", "media_type": "application/pdf", "data": "UERGQ09OVEVOVA=="}}
                    ]
                  }
                ],
                "stream": true
              }
              """),
          arguments(
              new DocumentContent(document("text", "text/plain", "plain text content"), null),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "messages": [
                  {
                    "role": "user",
                    "content": [
                      {"type": "document", "source": {"type": "text", "media_type": "text/plain", "data": "plain text content"}}
                    ]
                  }
                ],
                "stream": true
              }
              """),
          arguments(
              new ObjectContent(Map.of("key", "value"), null),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "messages": [{"role": "user", "content": [{"type": "text", "text": "{\\"key\\":\\"value\\"}"}]}],
                "stream": true
              }
              """));
    }

    @ParameterizedTest
    @MethodSource("anthropicReasoning")
    void replaysAnthropicReasoningAsNativeBlock(ReasoningContent reasoning, String expectedBody)
        throws Exception {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);

      chatModel.execute(request(AssistantMessage.builder().content(List.of(reasoning)).build()));

      JSONAssert.assertEquals(expectedBody, httpClient.requestBodies.getFirst(), true);
    }

    static Stream<Arguments> anthropicReasoning() {
      return Stream.of(
          arguments(
              new ReasoningContent(
                  "anthropic",
                  Map.of("type", "thinking", "signature", "sig-123"),
                  "Let me think it through",
                  null),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "messages": [
                  {
                    "role": "assistant",
                    "content": [{"type": "thinking", "thinking": "Let me think it through", "signature": "sig-123"}]
                  }
                ],
                "stream": true
              }
              """),
          arguments(
              new ReasoningContent(
                  "anthropic",
                  Map.of(
                      "type",
                      "thinking",
                      "thinking",
                      "Let me think it through",
                      "signature",
                      "sig-123"),
                  null,
                  null),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "messages": [
                  {
                    "role": "assistant",
                    "content": [{"type": "thinking", "thinking": "Let me think it through", "signature": "sig-123"}]
                  }
                ],
                "stream": true
              }
              """),
          arguments(
              new ReasoningContent(
                  "anthropic",
                  Map.of("type", "redacted_thinking", "data", "encrypted-blob"),
                  null,
                  null),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "messages": [
                  {"role": "assistant", "content": [{"type": "redacted_thinking", "data": "encrypted-blob"}]}
                ],
                "stream": true
              }
              """));
    }

    @ParameterizedTest
    @MethodSource("contentOfAnotherProvider")
    void dropsContentOfAnotherProvider(Content content) throws Exception {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);

      chatModel.execute(request(AssistantMessage.builder().content(List.of(content)).build()));

      JSONAssert.assertEquals(
          """
          {
            "model": "claude-sonnet-4-6",
            "max_tokens": 4096,
            "messages": [{"role": "assistant", "content": []}],
            "stream": true
          }
          """,
          httpClient.requestBodies.getFirst(),
          true);
    }

    static Stream<Arguments> contentOfAnotherProvider() {
      return Stream.of(
          arguments(
              new ReasoningContent(
                  "openai", Map.of("type", "reasoning", "id", "rs_1"), null, null)),
          arguments(
              new ProviderContent(
                  "openai", Map.of("type", "web_search_call", "id", "ws_1"), null)));
    }

    @ParameterizedTest
    @MethodSource("toolResultContent")
    void mapsToolResultContentToTextBlocks(Content content, String expectedBody) throws Exception {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);

      chatModel.execute(
          request(
              ToolCallResultMessage.builder()
                  .results(
                      List.of(
                          ToolCallResultContent.builder()
                              .id("toolu_1")
                              .name("get_weather")
                              .content(List.of(content))
                              .build()))
                  .build()));

      JSONAssert.assertEquals(expectedBody, httpClient.requestBodies.getFirst(), true);
    }

    static Stream<Arguments> toolResultContent() {
      return Stream.of(
          arguments(
              new DocumentContent(document("tool-result-image", "image/jpeg", "ABC"), null),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "messages": [
                  {
                    "role": "user",
                    "content": [
                      {
                        "type": "tool_result",
                        "tool_use_id": "toolu_1",
                        "content": [
                          {"type": "text", "text": "{\\"storeId\\":\\"in-memory\\",\\"documentId\\":\\"tool-result-image\\",\\"contentHash\\":\\"3\\",\\"metadata\\":{\\"contentType\\":\\"image/jpeg\\"},\\"camunda.document.type\\":\\"camunda\\"}"}
                        ]
                      }
                    ]
                  }
                ],
                "stream": true
              }
              """),
          arguments(
              new ObjectContent(Map.of("a", 1), null),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "messages": [
                  {
                    "role": "user",
                    "content": [
                      {"type": "tool_result", "tool_use_id": "toolu_1", "content": [{"type": "text", "text": "{\\"a\\":1}"}]}
                    ]
                  }
                ],
                "stream": true
              }
              """),
          arguments(
              new ReasoningContent("anthropic", Map.of("thinking", "some reasoning"), null, null),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "messages": [
                  {
                    "role": "user",
                    "content": [
                      {
                        "type": "tool_result",
                        "tool_use_id": "toolu_1",
                        "content": [
                          {"type": "text", "text": "{\\"type\\":\\"reasoning\\",\\"provider\\":\\"anthropic\\",\\"payload\\":{\\"thinking\\":\\"some reasoning\\"}}"}
                        ]
                      }
                    ]
                  }
                ],
                "stream": true
              }
              """));
    }
  }

  @Nested
  class Parameters {

    @ParameterizedTest
    @MethodSource("samplingParameters")
    void sendsSamplingParameters(@Nullable AnthropicModelParameters parameters, String expectedBody)
        throws Exception {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);

      chatModel(configuration(parameters)).execute(request());

      JSONAssert.assertEquals(expectedBody, httpClient.requestBodies.getFirst(), true);
    }

    static Stream<Arguments> samplingParameters() {
      return Stream.of(
          arguments(
              null,
              """
              {"model": "claude-sonnet-4-6", "max_tokens": 4096, "messages": [], "stream": true}
              """),
          arguments(
              new AnthropicModelParameters(null, null, null, 2048, 0.5, 0.9, 40),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 2048,
                "temperature": 0.5,
                "top_p": 0.9,
                "top_k": 40,
                "messages": [],
                "stream": true
              }
              """));
    }

    @ParameterizedTest
    @MethodSource("thinking")
    void mapsThinking(AnthropicThinking thinking, String expectedBody) throws Exception {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);

      chatModel(
              configuration(
                  new AnthropicModelParameters(null, thinking, null, null, null, null, null)))
          .execute(request());

      JSONAssert.assertEquals(expectedBody, httpClient.requestBodies.getFirst(), true);
    }

    static Stream<Arguments> thinking() {
      return Stream.of(
          arguments(
              new AnthropicThinking(ThinkingMode.ENABLED, 2048, null),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "thinking": {"type": "enabled", "budget_tokens": 2048},
                "messages": [],
                "stream": true
              }
              """),
          arguments(
              new AnthropicThinking(ThinkingMode.ADAPTIVE, null, ThinkingDisplay.SUMMARIZED),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "thinking": {"type": "adaptive", "display": "summarized"},
                "messages": [],
                "stream": true
              }
              """),
          arguments(
              new AnthropicThinking(ThinkingMode.ADAPTIVE, null, ThinkingDisplay.OMITTED),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "thinking": {"type": "adaptive", "display": "omitted"},
                "messages": [],
                "stream": true
              }
              """),
          arguments(
              new AnthropicThinking(ThinkingMode.ADAPTIVE, null, null),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "thinking": {"type": "adaptive"},
                "messages": [],
                "stream": true
              }
              """),
          arguments(
              new AnthropicThinking(ThinkingMode.DISABLED, null, null),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "thinking": {"type": "disabled"},
                "messages": [],
                "stream": true
              }
              """),
          arguments(
              new AnthropicThinking(null, null, null),
              """
              {"model": "claude-sonnet-4-6", "max_tokens": 4096, "messages": [], "stream": true}
              """),
          arguments(
              new AnthropicThinking(ThinkingMode.MODEL_DEFAULT, null, null),
              """
              {"model": "claude-sonnet-4-6", "max_tokens": 4096, "messages": [], "stream": true}
              """),
          arguments(
              new AnthropicThinking(null, 4096, null),
              """
              {"model": "claude-sonnet-4-6", "max_tokens": 4096, "messages": [], "stream": true}
              """));
    }

    @ParameterizedTest
    @MethodSource("effort")
    void mapsEffort(AnthropicEffort effort, String expectedBody) throws Exception {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);

      chatModel(
              configuration(
                  new AnthropicModelParameters(effort, null, null, null, null, null, null)))
          .execute(request());

      JSONAssert.assertEquals(expectedBody, httpClient.requestBodies.getFirst(), true);
    }

    static Stream<Arguments> effort() {
      return Stream.of(
          arguments(
              AnthropicEffort.LOW,
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "output_config": {"effort": "low"},
                "messages": [],
                "stream": true
              }
              """),
          arguments(
              AnthropicEffort.MEDIUM,
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "output_config": {"effort": "medium"},
                "messages": [],
                "stream": true
              }
              """),
          arguments(
              AnthropicEffort.HIGH,
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "output_config": {"effort": "high"},
                "messages": [],
                "stream": true
              }
              """),
          arguments(
              AnthropicEffort.XHIGH,
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "output_config": {"effort": "xhigh"},
                "messages": [],
                "stream": true
              }
              """),
          arguments(
              AnthropicEffort.MAX,
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "output_config": {"effort": "max"},
                "messages": [],
                "stream": true
              }
              """),
          arguments(
              AnthropicEffort.MODEL_DEFAULT,
              """
              {"model": "claude-sonnet-4-6", "max_tokens": 4096, "messages": [], "stream": true}
              """));
    }

    @ParameterizedTest
    @MethodSource("responseFormats")
    void mapsResponseFormatToOutputConfig(ResponseConfiguration response, String expectedBody)
        throws Exception {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);

      chatModel.execute(request(new ConversationSnapshot(List.of(), List.of()), response));

      JSONAssert.assertEquals(expectedBody, httpClient.requestBodies.getFirst(), true);
    }

    static Stream<Arguments> responseFormats() {
      return Stream.of(
          arguments(
              new AgentTaskResponseConfiguration(
                  new JsonResponseFormatConfiguration(
                      Map.of(
                          "type",
                          "object",
                          "properties",
                          Map.of("answer", Map.of("type", "string"))),
                      "Answer"),
                  null),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "output_config": {
                  "format": {
                    "type": "json_schema",
                    "schema": {"type": "object", "properties": {"answer": {"type": "string"}}}
                  }
                },
                "messages": [],
                "stream": true
              }
              """),
          arguments(
              new AgentTaskResponseConfiguration(
                  new JsonResponseFormatConfiguration(Map.of(), null), null),
              """
              {"model": "claude-sonnet-4-6", "max_tokens": 4096, "messages": [], "stream": true}
              """),
          arguments(
              new AgentTaskResponseConfiguration(new TextResponseFormatConfiguration(true), null),
              """
              {"model": "claude-sonnet-4-6", "max_tokens": 4096, "messages": [], "stream": true}
              """));
    }

    @Test
    void sendsEffortAndJsonSchemaInOneOutputConfig() throws Exception {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);
      final var request =
          request(
              new ConversationSnapshot(List.of(), List.of()),
              new AgentTaskResponseConfiguration(
                  new JsonResponseFormatConfiguration(
                      Map.of(
                          "type",
                          "object",
                          "properties",
                          Map.of("answer", Map.of("type", "string"))),
                      "Answer"),
                  null));

      chatModel(
              configuration(
                  new AnthropicModelParameters(
                      AnthropicEffort.HIGH, null, null, null, null, null, null)))
          .execute(request);

      JSONAssert.assertEquals(
          """
          {
            "model": "claude-sonnet-4-6",
            "max_tokens": 4096,
            "output_config": {
              "effort": "high",
              "format": {
                "type": "json_schema",
                "schema": {"type": "object", "properties": {"answer": {"type": "string"}}}
              }
            },
            "messages": [],
            "stream": true
          }
          """,
          httpClient.requestBodies.getFirst(),
          true);
    }

    @ParameterizedTest
    @MethodSource("promptCaching")
    void mapsPromptCaching(@Nullable AnthropicPromptCaching promptCaching, String expectedBody)
        throws Exception {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);

      chatModel(
              configuration(
                  new AnthropicModelParameters(null, null, promptCaching, null, null, null, null)))
          .execute(request());

      JSONAssert.assertEquals(expectedBody, httpClient.requestBodies.getFirst(), true);
    }

    static Stream<Arguments> promptCaching() {
      return Stream.of(
          arguments(
              new AnthropicPromptCaching(true),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "cache_control": {"type": "ephemeral"},
                "messages": [],
                "stream": true
              }
              """),
          arguments(
              new AnthropicPromptCaching(false),
              """
              {"model": "claude-sonnet-4-6", "max_tokens": 4096, "messages": [], "stream": true}
              """),
          arguments(
              null,
              """
              {"model": "claude-sonnet-4-6", "max_tokens": 4096, "messages": [], "stream": true}
              """));
    }

    @Test
    void resendsTheEarlierPrefixUnchangedOnTheNextTurn() throws Exception {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);
      final var cachingChatModel =
          chatModel(
              configuration(
                  new AnthropicModelParameters(
                      null, null, new AnthropicPromptCaching(true), null, null, null, null)));
      final var tools =
          List.of(
              ToolDefinition.builder()
                  .name("getWeather")
                  .description("desc")
                  .inputSchema(Map.of("type", "object"))
                  .build());
      final var system =
          SystemMessage.builder().content(List.of(TextContent.textContent("sys"))).build();
      final var question =
          UserMessage.builder().content(List.of(TextContent.textContent("q1"))).build();
      final var answer =
          AssistantMessage.builder().content(List.of(TextContent.textContent("a1"))).build();
      final var nextQuestion =
          UserMessage.builder().content(List.of(TextContent.textContent("q2"))).build();

      cachingChatModel.execute(
          request(new ConversationSnapshot(List.of(system, question, answer), tools), null));
      cachingChatModel.execute(
          request(
              new ConversationSnapshot(List.of(system, question, answer, nextQuestion), tools),
              null));

      JSONAssert.assertEquals(
          """
          {
            "model": "claude-sonnet-4-6",
            "max_tokens": 4096,
            "system": "sys",
            "messages": [
              {"role": "user", "content": [{"type": "text", "text": "q1"}]},
              {"role": "assistant", "content": [{"type": "text", "text": "a1"}]}
            ],
            "tools": [{"name": "getWeather", "description": "desc", "input_schema": {"type": "object"}}],
            "cache_control": {"type": "ephemeral"},
            "stream": true
          }
          """,
          httpClient.requestBodies.get(0),
          true);
      JSONAssert.assertEquals(
          """
          {
            "model": "claude-sonnet-4-6",
            "max_tokens": 4096,
            "system": "sys",
            "messages": [
              {"role": "user", "content": [{"type": "text", "text": "q1"}]},
              {"role": "assistant", "content": [{"type": "text", "text": "a1"}]},
              {"role": "user", "content": [{"type": "text", "text": "q2"}]}
            ],
            "tools": [{"name": "getWeather", "description": "desc", "input_schema": {"type": "object"}}],
            "cache_control": {"type": "ephemeral"},
            "stream": true
          }
          """,
          httpClient.requestBodies.get(1),
          true);
    }
  }

  @Nested
  class Customizations {

    @ParameterizedTest
    @MethodSource("backendsWithHeader")
    void sendsBackendHeaders(AnthropicChatModelConfiguration configuration) {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);

      chatModel(configuration).execute(request());

      assertThat(httpClient.requests.getFirst().headers().values("X-Custom-Header"))
          .containsExactly("custom-value");
    }

    static Stream<Arguments> backendsWithHeader() {
      return Stream.of(
          arguments(apiConfiguration(Map.of("X-Custom-Header", "custom-value"), null, null)),
          arguments(customConfiguration(Map.of("X-Custom-Header", "custom-value"), null, null)));
    }

    @ParameterizedTest
    @MethodSource("backendsWithQueryParameter")
    void sendsBackendQueryParameters(AnthropicChatModelConfiguration configuration) {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);

      chatModel(configuration).execute(request());

      final var queryParams = httpClient.requests.getFirst().queryParams();
      assertThat(queryParams.keys()).containsExactly("api-version");
      assertThat(queryParams.values("api-version")).containsExactly("2026-01-01");
    }

    static Stream<Arguments> backendsWithQueryParameter() {
      return Stream.of(
          arguments(apiConfiguration(null, Map.of("api-version", "2026-01-01"), null)),
          arguments(customConfiguration(null, Map.of("api-version", "2026-01-01"), null)));
    }

    @ParameterizedTest
    @MethodSource("backendsWithBodyProperties")
    void sendsBackendBodyProperties(
        AnthropicChatModelConfiguration configuration, String expectedBody) throws Exception {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);

      chatModel(configuration).execute(request());

      JSONAssert.assertEquals(expectedBody, httpClient.requestBodies.getFirst(), true);
    }

    static Stream<Arguments> backendsWithBodyProperties() {
      return Stream.of(
          arguments(
              apiConfiguration(null, null, Map.of("hidden_field", "hidden_value")),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "messages": [],
                "hidden_field": "hidden_value",
                "stream": true
              }
              """),
          arguments(
              customConfiguration(null, null, Map.of("custom_field", "custom_value")),
              """
              {
                "model": "claude-sonnet-4-6",
                "max_tokens": 4096,
                "messages": [],
                "custom_field": "custom_value",
                "stream": true
              }
              """),
          arguments(
              apiConfiguration(null, null, null),
              """
              {"model": "claude-sonnet-4-6", "max_tokens": 4096, "messages": [], "stream": true}
              """),
          arguments(
              customConfiguration(null, null, null),
              """
              {"model": "claude-sonnet-4-6", "max_tokens": 4096, "messages": [], "stream": true}
              """));
    }
  }

  @Nested
  class Response {

    @Test
    void assemblesStreamedTextAndToolUseDeltasIntoTheResult() {
      httpClient.response =
          eventStream(
              """
              event: message_start
              data: {"type":"message_start","message":{"id":"msg_1","type":"message","role":"assistant","model":"claude-sonnet-4-6","content":[],"stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":10,"output_tokens":1}}}

              event: content_block_start
              data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}

              event: content_block_delta
              data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Let me check "}}

              event: content_block_delta
              data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"the weather."}}

              event: content_block_stop
              data: {"type":"content_block_stop","index":0}

              event: content_block_start
              data: {"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"toolu_1","name":"get_weather","input":{}}}

              event: content_block_delta
              data: {"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{\\"city\\":"}}

              event: content_block_delta
              data: {"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"\\"Berlin\\"}"}}

              event: content_block_stop
              data: {"type":"content_block_stop","index":1}

              event: message_delta
              data: {"type":"message_delta","delta":{"stop_reason":"tool_use","stop_sequence":null},"usage":{"output_tokens":25}}

              event: message_stop
              data: {"type":"message_stop"}

              """);

      final var result = chatModel.execute(REQUEST);

      assertThat(result)
          .usingRecursiveComparison()
          .withStrictTypeChecking()
          .ignoringFields(
              "assistantMessage.id", "assistantMessage.metadata.timestamp", "metrics.executionTime")
          .isEqualTo(
              new ChatResult.Completed(
                  AssistantMessage.builder()
                      .content(List.of(TextContent.textContent("Let me check the weather.")))
                      .toolCalls(
                          List.of(new ToolCall("toolu_1", "get_weather", Map.of("city", "Berlin"))))
                      .modelId("claude-sonnet-4-6")
                      .messageId("msg_1")
                      .stopReason(StopReason.TOOL_USE)
                      .metadata(Map.of("anthropic", Map.of("stopReason", "tool_use")))
                      .build(),
                  new AgentMetrics(1, new AgentMetrics.TokenUsage(10, 25), 1, null)));
    }

    @Test
    void dropsBlankText() {
      httpClient.response =
          eventStream(
              events(
                  """
                  {
                    "id": "msg_1", "type": "message", "role": "assistant", "model": "claude-sonnet-4-6",
                    "content": [
                      {"type": "text", "text": "\\n\\n"},
                      {"type": "tool_use", "id": "toolu_1", "name": "get_weather", "input": {"city": "Berlin"}}
                    ],
                    "stop_reason": "tool_use",
                    "usage": {"input_tokens": 10, "output_tokens": 20}
                  }
                  """));

      final var result = chatModel.execute(REQUEST);

      assertThat(result)
          .usingRecursiveComparison()
          .withStrictTypeChecking()
          .ignoringFields(
              "assistantMessage.id", "assistantMessage.metadata.timestamp", "metrics.executionTime")
          .isEqualTo(
              new ChatResult.Completed(
                  AssistantMessage.builder()
                      .content(List.of())
                      .toolCalls(
                          List.of(new ToolCall("toolu_1", "get_weather", Map.of("city", "Berlin"))))
                      .modelId("claude-sonnet-4-6")
                      .messageId("msg_1")
                      .stopReason(StopReason.TOOL_USE)
                      .metadata(Map.of("anthropic", Map.of("stopReason", "tool_use")))
                      .build(),
                  new AgentMetrics(1, new AgentMetrics.TokenUsage(10, 20), 1, null)));
    }

    @ParameterizedTest
    @MethodSource("stopReasons")
    void mapsStopReason(String message, ChatResult expectedResult) {
      httpClient.response = eventStream(events(message));

      final var result = chatModel.execute(REQUEST);

      assertThat(result)
          .usingRecursiveComparison()
          .withStrictTypeChecking()
          .ignoringFields(
              "assistantMessage.id", "assistantMessage.metadata.timestamp", "metrics.executionTime")
          .isEqualTo(expectedResult);
    }

    static Stream<Arguments> stopReasons() {
      return Stream.of(
          arguments(
              """
              {
                "id": "msg_1", "type": "message", "role": "assistant", "model": "claude-sonnet-4-6",
                "content": [{"type": "text", "text": "done"}],
                "stop_reason": "end_turn",
                "usage": {"input_tokens": 1, "output_tokens": 1}
              }
              """,
              new ChatResult.Completed(
                  AssistantMessage.builder()
                      .content(List.of(TextContent.textContent("done")))
                      .modelId("claude-sonnet-4-6")
                      .messageId("msg_1")
                      .stopReason(StopReason.STOP)
                      .metadata(Map.of("anthropic", Map.of("stopReason", "end_turn")))
                      .build(),
                  new AgentMetrics(1, new AgentMetrics.TokenUsage(1, 1), 0, null))),
          arguments(
              """
              {
                "id": "msg_1", "type": "message", "role": "assistant", "model": "claude-sonnet-4-6",
                "content": [{"type": "text", "text": "cut off"}],
                "stop_reason": "max_tokens",
                "usage": {"input_tokens": 1, "output_tokens": 1}
              }
              """,
              new ChatResult.Completed(
                  AssistantMessage.builder()
                      .content(List.of(TextContent.textContent("cut off")))
                      .modelId("claude-sonnet-4-6")
                      .messageId("msg_1")
                      .stopReason(StopReason.LENGTH)
                      .metadata(Map.of("anthropic", Map.of("stopReason", "max_tokens")))
                      .build(),
                  new AgentMetrics(1, new AgentMetrics.TokenUsage(1, 1), 0, null))),
          arguments(
              """
              {
                "id": "msg_1", "type": "message", "role": "assistant", "model": "claude-sonnet-4-6",
                "content": [{"type": "text", "text": "??"}],
                "stop_reason": "some_new_vendor_stop_reason",
                "usage": {"input_tokens": 1, "output_tokens": 1}
              }
              """,
              new ChatResult.Completed(
                  AssistantMessage.builder()
                      .content(List.of(TextContent.textContent("??")))
                      .modelId("claude-sonnet-4-6")
                      .messageId("msg_1")
                      .stopReason(new UnknownStopReason("some_new_vendor_stop_reason"))
                      .metadata(
                          Map.of("anthropic", Map.of("stopReason", "some_new_vendor_stop_reason")))
                      .build(),
                  new AgentMetrics(1, new AgentMetrics.TokenUsage(1, 1), 0, null))),
          arguments(
              """
              {
                "id": "msg_1", "type": "message", "role": "assistant", "model": "claude-sonnet-4-6",
                "content": [{"type": "text", "text": "partial answer"}],
                "stop_reason": "pause_turn",
                "usage": {"input_tokens": 5, "output_tokens": 5}
              }
              """,
              new ChatResult.Continuation(
                  AssistantMessage.builder()
                      .content(List.of(TextContent.textContent("partial answer")))
                      .modelId("claude-sonnet-4-6")
                      .messageId("msg_1")
                      .stopReason(new UnknownStopReason("pause_turn"))
                      .metadata(Map.of("anthropic", Map.of("stopReason", "pause_turn")))
                      .build(),
                  new AgentMetrics(1, new AgentMetrics.TokenUsage(5, 5), 0, null))),
          arguments(
              """
              {
                "id": "msg_1", "type": "message", "role": "assistant", "model": "claude-sonnet-4-6",
                "content": [{"type": "text", "text": "partial answer"}],
                "stop_reason": null,
                "usage": {"input_tokens": 5, "output_tokens": 5}
              }
              """,
              new ChatResult.Completed(
                  AssistantMessage.builder()
                      .content(List.of(TextContent.textContent("partial answer")))
                      .modelId("claude-sonnet-4-6")
                      .messageId("msg_1")
                      .metadata(Map.of())
                      .build(),
                  new AgentMetrics(1, new AgentMetrics.TokenUsage(5, 5), 0, null))));
    }

    @ParameterizedTest
    @MethodSource("reasoningBlocks")
    void mapsReasoningBlocks(String message, ReasoningContent expectedReasoning) {
      httpClient.response = eventStream(events(message));

      final var result = chatModel.execute(REQUEST);

      assertThat(result)
          .usingRecursiveComparison()
          .withStrictTypeChecking()
          .ignoringFields(
              "assistantMessage.id", "assistantMessage.metadata.timestamp", "metrics.executionTime")
          .isEqualTo(
              new ChatResult.Completed(
                  AssistantMessage.builder()
                      .content(List.of(expectedReasoning, TextContent.textContent("the answer")))
                      .modelId("claude-sonnet-4-6")
                      .messageId("msg_1")
                      .stopReason(StopReason.STOP)
                      .metadata(Map.of("anthropic", Map.of("stopReason", "end_turn")))
                      .build(),
                  new AgentMetrics(1, new AgentMetrics.TokenUsage(1, 1), 0, null)));
    }

    static Stream<Arguments> reasoningBlocks() {
      return Stream.of(
          arguments(
              """
              {
                "id": "msg_1", "type": "message", "role": "assistant", "model": "claude-sonnet-4-6",
                "content": [
                  {"type": "thinking", "thinking": "Let me think it through", "signature": "sig-123"},
                  {"type": "text", "text": "the answer"}
                ],
                "stop_reason": "end_turn",
                "usage": {"input_tokens": 1, "output_tokens": 1}
              }
              """,
              new ReasoningContent(
                  "anthropic",
                  Map.of("type", "thinking", "signature", "sig-123"),
                  "Let me think it through",
                  null)),
          arguments(
              """
              {
                "id": "msg_1", "type": "message", "role": "assistant", "model": "claude-sonnet-4-6",
                "content": [
                  {"type": "thinking", "thinking": "", "signature": "sig-123"},
                  {"type": "text", "text": "the answer"}
                ],
                "stop_reason": "end_turn",
                "usage": {"input_tokens": 1, "output_tokens": 1}
              }
              """,
              new ReasoningContent(
                  "anthropic",
                  Map.of("type", "thinking", "thinking", "", "signature", "sig-123"),
                  null,
                  null)),
          arguments(
              """
              {
                "id": "msg_1", "type": "message", "role": "assistant", "model": "claude-sonnet-4-6",
                "content": [
                  {"type": "thinking", "thinking": "   ", "signature": "sig-123"},
                  {"type": "text", "text": "the answer"}
                ],
                "stop_reason": "end_turn",
                "usage": {"input_tokens": 1, "output_tokens": 1}
              }
              """,
              new ReasoningContent(
                  "anthropic",
                  Map.of("type", "thinking", "thinking", "   ", "signature", "sig-123"),
                  null,
                  null)),
          arguments(
              """
              {
                "id": "msg_1", "type": "message", "role": "assistant", "model": "claude-sonnet-4-6",
                "content": [
                  {"type": "redacted_thinking", "data": "encrypted-blob"},
                  {"type": "text", "text": "the answer"}
                ],
                "stop_reason": "end_turn",
                "usage": {"input_tokens": 1, "output_tokens": 1}
              }
              """,
              new ReasoningContent(
                  "anthropic",
                  Map.of("type", "redacted_thinking", "data", "encrypted-blob"),
                  null,
                  null)));
    }

    @Test
    void keepsServerToolBlocksAsProviderContentInOrder() {
      httpClient.response =
          eventStream(
              events(
                  """
                  {
                    "id": "msg_1", "type": "message", "role": "assistant", "model": "claude-sonnet-4-6",
                    "content": [
                      {"type": "text", "text": "working"},
                      {"type": "server_tool_use", "id": "srvtoolu_01", "name": "code_execution", "input": {"code": "print(1)"}},
                      {
                        "type": "code_execution_tool_result",
                        "tool_use_id": "srvtoolu_01",
                        "content": {"type": "code_execution_result", "stdout": "1\\n", "stderr": "", "return_code": 0}
                      },
                      {"type": "text", "text": "done"}
                    ],
                    "stop_reason": "end_turn",
                    "usage": {"input_tokens": 1, "output_tokens": 1}
                  }
                  """));

      final var result = chatModel.execute(REQUEST);

      assertThat(result)
          .usingRecursiveComparison()
          .withStrictTypeChecking()
          .ignoringFields(
              "assistantMessage.id", "assistantMessage.metadata.timestamp", "metrics.executionTime")
          .isEqualTo(
              new ChatResult.Completed(
                  AssistantMessage.builder()
                      .content(
                          List.of(
                              TextContent.textContent("working"),
                              new ProviderContent(
                                  "anthropic",
                                  Map.of(
                                      "id",
                                      "srvtoolu_01",
                                      "name",
                                      "code_execution",
                                      "type",
                                      "server_tool_use",
                                      "input",
                                      Map.of("code", "print(1)")),
                                  null),
                              new ProviderContent(
                                  "anthropic",
                                  Map.of(
                                      "tool_use_id",
                                      "srvtoolu_01",
                                      "type",
                                      "code_execution_tool_result",
                                      "content",
                                      Map.of(
                                          "type",
                                          "code_execution_result",
                                          "stdout",
                                          "1\n",
                                          "stderr",
                                          "",
                                          "return_code",
                                          0L)),
                                  null),
                              TextContent.textContent("done")))
                      .modelId("claude-sonnet-4-6")
                      .messageId("msg_1")
                      .stopReason(StopReason.STOP)
                      .metadata(Map.of("anthropic", Map.of("stopReason", "end_turn")))
                      .build(),
                  new AgentMetrics(1, new AgentMetrics.TokenUsage(1, 1), 0, null)));
    }

    @Test
    void mapsClientToolUseNextToServerToolUse() {
      httpClient.response =
          eventStream(
              events(
                  """
                  {
                    "id": "msg_1", "type": "message", "role": "assistant", "model": "claude-sonnet-4-6",
                    "content": [
                      {"type": "server_tool_use", "id": "srvtoolu_01", "name": "code_execution", "input": {"code": "print(1)"}},
                      {"type": "tool_use", "id": "toolu_1", "name": "get_weather", "input": {"city": "Berlin"}}
                    ],
                    "stop_reason": "tool_use",
                    "usage": {"input_tokens": 1, "output_tokens": 1}
                  }
                  """));

      final var result = chatModel.execute(REQUEST);

      assertThat(result)
          .usingRecursiveComparison()
          .withStrictTypeChecking()
          .ignoringFields(
              "assistantMessage.id", "assistantMessage.metadata.timestamp", "metrics.executionTime")
          .isEqualTo(
              new ChatResult.Completed(
                  AssistantMessage.builder()
                      .content(
                          List.of(
                              new ProviderContent(
                                  "anthropic",
                                  Map.of(
                                      "id",
                                      "srvtoolu_01",
                                      "name",
                                      "code_execution",
                                      "type",
                                      "server_tool_use",
                                      "input",
                                      Map.of("code", "print(1)")),
                                  null)))
                      .toolCalls(
                          List.of(new ToolCall("toolu_1", "get_weather", Map.of("city", "Berlin"))))
                      .modelId("claude-sonnet-4-6")
                      .messageId("msg_1")
                      .stopReason(StopReason.TOOL_USE)
                      .metadata(Map.of("anthropic", Map.of("stopReason", "tool_use")))
                      .build(),
                  new AgentMetrics(1, new AgentMetrics.TokenUsage(1, 1), 1, null)));
    }

    @Test
    void mapsTokenUsage() {
      httpClient.response =
          eventStream(
              events(
                  """
                  {
                    "id": "msg_1", "type": "message", "role": "assistant", "model": "claude-sonnet-4-6",
                    "content": [{"type": "text", "text": "ok"}],
                    "stop_reason": "end_turn",
                    "usage": {
                      "input_tokens": 100,
                      "output_tokens": 50,
                      "cache_read_input_tokens": 3,
                      "cache_creation_input_tokens": 4,
                      "output_tokens_details": {"thinking_tokens": 5}
                    }
                  }
                  """));

      final var result = chatModel.execute(REQUEST);

      assertThat(result)
          .usingRecursiveComparison()
          .withStrictTypeChecking()
          .ignoringFields(
              "assistantMessage.id", "assistantMessage.metadata.timestamp", "metrics.executionTime")
          .isEqualTo(
              new ChatResult.Completed(
                  AssistantMessage.builder()
                      .content(List.of(TextContent.textContent("ok")))
                      .modelId("claude-sonnet-4-6")
                      .messageId("msg_1")
                      .stopReason(StopReason.STOP)
                      .metadata(Map.of("anthropic", Map.of("stopReason", "end_turn")))
                      .build(),
                  new AgentMetrics(
                      1,
                      AgentMetrics.TokenUsage.builder()
                          .inputTokenCount(100)
                          .outputTokenCount(50)
                          .cacheReadTokenCount(3)
                          .cacheCreationTokenCount(4)
                          .reasoningTokenCount(5)
                          .build(),
                      0,
                      null)));
    }

    @ParameterizedTest
    @MethodSource("noArgumentToolCalls")
    void mapsNoArgumentToolCallToEmptyArguments(String events) {
      httpClient.response = eventStream(events);

      final var result = chatModel.execute(REQUEST);

      assertThat(result)
          .usingRecursiveComparison()
          .withStrictTypeChecking()
          .ignoringFields(
              "assistantMessage.id", "assistantMessage.metadata.timestamp", "metrics.executionTime")
          .isEqualTo(
              new ChatResult.Completed(
                  AssistantMessage.builder()
                      .content(List.of())
                      .toolCalls(List.of(new ToolCall("toolu_1", "now", Map.of())))
                      .modelId("claude-sonnet-4-6")
                      .messageId("msg_1")
                      .stopReason(StopReason.TOOL_USE)
                      .metadata(Map.of("anthropic", Map.of("stopReason", "tool_use")))
                      .build(),
                  new AgentMetrics(1, new AgentMetrics.TokenUsage(1, 1), 1, null)));
    }

    static Stream<Arguments> noArgumentToolCalls() {
      return Stream.of(
          arguments(
              """
              event: message_start
              data: {"type":"message_start","message":{"id":"msg_1","type":"message","role":"assistant","model":"claude-sonnet-4-6","content":[],"stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":1,"output_tokens":0}}}

              event: content_block_start
              data: {"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"toolu_1","name":"now","input":{}}}

              event: content_block_delta
              data: {"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":""}}

              event: content_block_stop
              data: {"type":"content_block_stop","index":0}

              event: message_delta
              data: {"type":"message_delta","delta":{"stop_reason":"tool_use","stop_sequence":null},"usage":{"output_tokens":1}}

              event: message_stop
              data: {"type":"message_stop"}

              """),
          arguments(
              """
              event: message_start
              data: {"type":"message_start","message":{"id":"msg_1","type":"message","role":"assistant","model":"claude-sonnet-4-6","content":[],"stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":1,"output_tokens":0}}}

              event: content_block_start
              data: {"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"toolu_1","name":"now"}}

              event: message_delta
              data: {"type":"message_delta","delta":{"stop_reason":"tool_use","stop_sequence":null},"usage":{"output_tokens":1}}

              event: message_stop
              data: {"type":"message_stop"}

              """));
    }
  }

  @Nested
  class Errors {

    @ParameterizedTest
    @MethodSource("serviceErrors")
    void wrapsServiceErrorWithStatusAndErrorType(
        int statusCode, String contentType, String body, String expectedMessage) {
      httpClient.response = new FakeHttpResponse(statusCode, contentType, body);

      final var exception =
          catchThrowableOfType(ConnectorException.class, () -> chatModel.execute(REQUEST));

      assertThat(exception.getErrorCode()).isEqualTo(ERROR_CODE_FAILED_MODEL_CALL);
      assertThat(exception).hasMessage(expectedMessage);
      assertThat(exception.getCause()).isInstanceOf(AnthropicServiceException.class);
    }

    static Stream<Arguments> serviceErrors() {
      return Stream.of(
          arguments(
              429,
              "application/json",
              """
              {"type":"error","error":{"type":"rate_limit_error","message":"slow down"}}\
              """,
              """
              Model call failed with HTTP 429 (rate_limit_error): \
              429: {"type":"error","error":{"type":"rate_limit_error","message":"slow down"}}\
              """),
          arguments(
              529,
              "application/json",
              """
              {"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}\
              """,
              """
              Model call failed with HTTP 529 (overloaded_error): \
              529: {"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}\
              """),
          arguments(
              502,
              "text/plain",
              "Bad Gateway",
              """
              Model call failed with HTTP 502 (InternalServerException): 502: "Bad Gateway"\
              """),
          arguments(
              200,
              "text/event-stream",
              """
              event: error
              data: {"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}

              """,
              """
              Model call failed with HTTP 200 (overloaded_error): \
              200: {"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}\
              """));
    }

    @ParameterizedTest
    @MethodSource("transportFailures")
    void wrapsTransportFailureWithTheMessageOfItsCause(IOException cause, String expectedMessage) {
      final var transportFailure = new AnthropicIoException("Request failed", cause);
      httpClient.failure = transportFailure;

      final var exception =
          catchThrowableOfType(ConnectorException.class, () -> chatModel.execute(REQUEST));

      assertThat(exception.getErrorCode()).isEqualTo(ERROR_CODE_FAILED_MODEL_CALL);
      assertThat(exception).hasMessage(expectedMessage);
      assertThat(exception.getCause()).isSameAs(transportFailure);
    }

    static Stream<Arguments> transportFailures() {
      return Stream.of(
          arguments(
              new SocketTimeoutException("Read timed out"), "Model call failed: Read timed out"),
          arguments(new EOFException(), "Model call failed: EOFException"));
    }

    @Test
    void keepsTheMessageOfAFailureThatIsNotTheGenericSdkWrapper() {
      httpClient.response =
          eventStream(
              """
              event: message_start
              data: not json

              """);

      final var exception =
          catchThrowableOfType(ConnectorException.class, () -> chatModel.execute(REQUEST));

      assertThat(exception.getErrorCode()).isEqualTo(ERROR_CODE_FAILED_MODEL_CALL);
      assertThat(exception).hasMessage("Model call failed: Error reading response");
      assertThat(exception.getCause()).isInstanceOf(AnthropicInvalidDataException.class);
    }

    @ParameterizedTest
    @MethodSource("rejections")
    void propagatesRejectionOfTheResponseUnwrapped(
        String message,
        Class<? extends ChatModelRejectedException> expectedType,
        String expectedMessage,
        PartialResult expectedPartialResult) {
      httpClient.response = eventStream(events(message));

      final var exception =
          catchThrowableOfType(ChatModelRejectedException.class, () -> chatModel.execute(REQUEST));

      assertThat(exception)
          .isExactlyInstanceOf(expectedType)
          .hasMessage(expectedMessage)
          .hasNoCause();
      assertThat(exception.partialResult())
          .usingRecursiveComparison()
          .withStrictTypeChecking()
          .ignoringFields(
              "assistantMessage.id", "assistantMessage.metadata.timestamp", "metrics.executionTime")
          .isEqualTo(expectedPartialResult);
    }

    static Stream<Arguments> rejections() {
      return Stream.of(
          arguments(
              """
              {
                "id": "msg_1", "type": "message", "role": "assistant", "model": "claude-sonnet-4-6",
                "content": [{"type": "text", "text": "I can't help with that"}],
                "stop_reason": "refusal",
                "usage": {"input_tokens": 1, "output_tokens": 1}
              }
              """,
              ContentFilteredException.class,
              "Model response was blocked by provider content filtering.",
              new PartialResult(
                  AssistantMessage.builder()
                      .content(List.of(TextContent.textContent("I can't help with that")))
                      .modelId("claude-sonnet-4-6")
                      .messageId("msg_1")
                      .stopReason(new UnknownStopReason("refusal"))
                      .metadata(Map.of("anthropic", Map.of("stopReason", "refusal")))
                      .build(),
                  new AgentMetrics(1, new AgentMetrics.TokenUsage(1, 1), 0, null))),
          arguments(
              """
              {
                "id": "msg_1", "type": "message", "role": "assistant", "model": "claude-sonnet-4-6",
                "content": [{"type": "text", "text": "partial answer"}],
                "stop_reason": "model_context_window_exceeded",
                "usage": {"input_tokens": 1, "output_tokens": 1}
              }
              """,
              ContextWindowExceededException.class,
              "Model's context window was exceeded before it could finish generating a response.",
              new PartialResult(
                  AssistantMessage.builder()
                      .content(List.of(TextContent.textContent("partial answer")))
                      .modelId("claude-sonnet-4-6")
                      .messageId("msg_1")
                      .stopReason(new UnknownStopReason("model_context_window_exceeded"))
                      .metadata(
                          Map.of(
                              "anthropic", Map.of("stopReason", "model_context_window_exceeded")))
                      .build(),
                  new AgentMetrics(1, new AgentMetrics.TokenUsage(1, 1), 0, null))));
    }

    @Test
    void propagatesConnectorExceptionFromTheTransportUnwrapped() {
      final var tokenExchangeFailure =
          new ConnectorException("OAUTH_TOKEN_EXCHANGE_FAILED", "invalid_client");
      httpClient.failure = tokenExchangeFailure;

      assertThatThrownBy(() -> chatModel.execute(REQUEST)).isSameAs(tokenExchangeFailure);
    }

    @Test
    void rejectsEnabledThinkingWithoutBudgetTokensBeforeTheCall() {
      final var misconfiguredChatModel =
          chatModel(
              configuration(
                  new AnthropicModelParameters(
                      null,
                      new AnthropicThinking(ThinkingMode.ENABLED, null, null),
                      null,
                      null,
                      null,
                      null,
                      null)));

      final var exception =
          catchThrowableOfType(
              ConnectorException.class, () -> misconfiguredChatModel.execute(REQUEST));

      assertThat(exception.getErrorCode()).isEqualTo(ERROR_CODE_UNSUPPORTED_MODEL_CONFIGURATION);
      assertThat(exception)
          .hasMessage(
              "Thinking mode ENABLED requires a budget tokens value for model 'claude-sonnet-4-6'");
      assertThat(httpClient.requests).isEmpty();
    }

    @Test
    void rejectsUnexpandedDocumentReferenceInUserMessage() {
      final var request =
          request(UserMessage.builder().content(List.of(UNEXPANDED_DOCUMENT)).build());

      assertThatThrownBy(() -> chatModel.execute(request))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("AgentDocumentContent")
          .hasMessageContaining("expanded");
      assertThat(httpClient.requests).isEmpty();
    }

    @Test
    void rejectsUnexpandedDocumentReferenceInToolResult() {
      final var request =
          request(
              ToolCallResultMessage.builder()
                  .results(
                      List.of(
                          ToolCallResultContent.builder()
                              .id("toolu_1")
                              .name("get_weather")
                              .content(List.of(UNEXPANDED_DOCUMENT))
                              .build()))
                  .build());

      assertThatThrownBy(() -> chatModel.execute(request))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("AgentDocumentContent")
          .hasMessageContaining("expanded");
      assertThat(httpClient.requests).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("documentsWithoutSupportedContentType")
    void rejectsDocumentWithoutSupportedContentTypeBeforeTheCall(
        Document document, String expectedMessage) {
      final var request =
          request(
              UserMessage.builder().content(List.of(new DocumentContent(document, null))).build());

      final var exception =
          catchThrowableOfType(ConnectorException.class, () -> chatModel.execute(request));

      assertThat(exception.getErrorCode()).isEqualTo(ERROR_CODE_FAILED_MODEL_CALL);
      assertThat(exception).hasMessage(expectedMessage);
      assertThat(httpClient.requests).isEmpty();
    }

    static Stream<Arguments> documentsWithoutSupportedContentType() {
      return Stream.of(
          arguments(
              document("zip", "application/zip", "PK"),
              """
              Unsupported content type 'application/zip' for document with reference \
              'CamundaDocumentReferenceImpl[storeId=in-memory, documentId=zip, contentHash=2, \
              metadata=DocumentMetadataImpl{contentType='application/zip', expiresAt=null, size=null, \
              fileName='null', processDefinitionId='null', processInstanceKey=null, customProperties=null}]'\
              """),
          arguments(
              document("untyped", null, "PK"),
              """
              Content type is unset for document with reference \
              'CamundaDocumentReferenceImpl[storeId=in-memory, documentId=untyped, contentHash=2, \
              metadata=DocumentMetadataImpl{contentType='null', expiresAt=null, size=null, \
              fileName='null', processDefinitionId='null', processInstanceKey=null, customProperties=null}]'\
              """));
    }
  }

  @Nested
  class Close {

    @Test
    void keepsTheClientOpenAfterACall() {
      httpClient.response = eventStream(TEXT_ANSWER_STREAM);

      chatModel.execute(REQUEST);

      assertThat(httpClient.closed).isFalse();
    }

    @Test
    void closesTheResponseStreamWhenReadingItFails() {
      final var response =
          eventStream(
              """
              event: message_start
              data: {"type":"message_start","message":{"id":"msg_1","type":"message","role":"assistant","model":"claude-sonnet-4-6","content":[],"stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":10,"output_tokens":1}}}

              event: error
              data: {"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}

              """);
      httpClient.response = response;

      assertThatThrownBy(() -> chatModel.execute(REQUEST)).isInstanceOf(ConnectorException.class);

      assertThat(response.closed).isTrue();
    }

    @Test
    void closesTheClient() {
      chatModel.close();

      assertThat(httpClient.closed).isTrue();
    }

    @Test
    void logsErrorInsteadOfThrowingWhenClosingTheClientFails() {
      httpClient.closeFailure = new IllegalStateException("connection pool already shut down");

      final var events = logsOf(AnthropicChatModel.class, chatModel::close);

      assertThat(events)
          .singleElement()
          .satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getFormattedMessage()).isEqualTo("Failed to close AnthropicClient");
            assertThat(event.getThrowableProxy().getMessage())
                .isEqualTo("connection pool already shut down");
          });
    }
  }

  private AnthropicChatModel chatModel(AnthropicChatModelConfiguration configuration) {
    return new AnthropicChatModel(
        new AnthropicClientImpl(
            ClientOptions.builder()
                .httpClient(httpClient)
                .putHeader("x-api-key", "sk-ant-test")
                .maxRetries(0)
                .build()),
        configuration,
        TestObjectMapperSupplier.INSTANCE);
  }

  private static AnthropicChatModelConfiguration configuration(
      @Nullable AnthropicModelParameters parameters) {
    return new AnthropicChatModelConfiguration(
        new AnthropicConnection(
            new AnthropicApiBackend(
                new AnthropicApiBackend.AnthropicApi("sk-ant-test", null, null, null, null)),
            new AnthropicModel("claude-sonnet-4-6", parameters),
            null));
  }

  private static AnthropicChatModelConfiguration apiConfiguration(
      @Nullable Map<String, String> headers,
      @Nullable Map<String, String> queryParameters,
      @Nullable Map<String, Object> bodyProperties) {
    return new AnthropicChatModelConfiguration(
        new AnthropicConnection(
            new AnthropicApiBackend(
                new AnthropicApiBackend.AnthropicApi(
                    "sk-ant-test", null, headers, queryParameters, bodyProperties)),
            new AnthropicModel("claude-sonnet-4-6", null),
            null));
  }

  private static AnthropicChatModelConfiguration customConfiguration(
      @Nullable Map<String, String> headers,
      @Nullable Map<String, String> queryParameters,
      @Nullable Map<String, Object> bodyProperties) {
    return new AnthropicChatModelConfiguration(
        new AnthropicConnection(
            new AnthropicCustomBackend(
                new AnthropicCustomBackend.CustomBackend(
                    "https://example.com",
                    headers,
                    queryParameters,
                    bodyProperties,
                    new NoAuthentication())),
            new AnthropicModel("claude-sonnet-4-6", null),
            null));
  }

  private static ChatRequest request(Message... messages) {
    return request(new ConversationSnapshot(List.of(messages), List.of()), null);
  }

  private static ChatRequest request(
      ConversationSnapshot snapshot, @Nullable ResponseConfiguration response) {
    return new ChatRequest(
        TestAgentExecutionContext.withConfiguration(
            new AgentConfiguration(null, null, null, null, null, null, response)),
        snapshot);
  }

  private static Document document(
      String documentId, @Nullable String contentType, String content) {
    return TestDocuments.documentFactory()
        .create(
            DocumentCreationRequest.from(content.getBytes(StandardCharsets.UTF_8))
                .documentId(documentId)
                .contentType(contentType)
                .build());
  }

  private static FakeHttpResponse eventStream(String events) {
    return new FakeHttpResponse(200, "text/event-stream", events);
  }

  /**
   * Splits a complete Messages API response into the SSE events of the streaming endpoint. Each
   * content block is sent whole in its start event, except the {@code input} of a tool use block,
   * which the stream only delivers as an input JSON delta.
   */
  private static String events(String message) {
    final var messageStart = (ObjectNode) readTree(message);
    final var content = messageStart.remove("content");
    final var stopReason = messageStart.remove("stop_reason");
    messageStart.putArray("content");
    messageStart.putNull("stop_reason");

    final var events = new StringBuilder();
    appendEvent(events, event("message_start").set("message", messageStart));
    for (int index = 0; index < content.size(); index++) {
      final var block = (ObjectNode) content.get(index).deepCopy();
      final var input = block.remove("input");
      if (input != null) {
        block.putObject("input");
      }
      appendEvent(
          events, event("content_block_start").put("index", index).set("content_block", block));
      if (input != null) {
        final var delta = event("content_block_delta").put("index", index);
        delta
            .putObject("delta")
            .put("type", "input_json_delta")
            .put("partial_json", input.toString());
        appendEvent(events, delta);
      }
      appendEvent(events, event("content_block_stop").put("index", index));
    }
    final var messageDelta = event("message_delta");
    messageDelta.putObject("delta").set("stop_reason", stopReason);
    messageDelta.set("usage", messageStart.get("usage"));
    appendEvent(events, messageDelta);
    appendEvent(events, event("message_stop"));
    return events.toString();
  }

  private static ObjectNode event(String type) {
    return TestObjectMapperSupplier.INSTANCE.createObjectNode().put("type", type);
  }

  private static void appendEvent(StringBuilder events, ObjectNode event) {
    events
        .append("event: ")
        .append(event.get("type").asText())
        .append("\ndata: ")
        .append(event)
        .append("\n\n");
  }

  private static JsonNode readTree(String json) {
    try {
      return TestObjectMapperSupplier.INSTANCE.readTree(json);
    } catch (JsonProcessingException e) {
      throw new IllegalArgumentException(e);
    }
  }

  private static final class FakeHttpClient implements HttpClient {

    private final List<HttpRequest> requests = new ArrayList<>();
    private final List<String> requestBodies = new ArrayList<>();
    private @Nullable HttpResponse response;
    private @Nullable RuntimeException failure;
    private @Nullable RuntimeException closeFailure;
    private boolean closed;

    @Override
    public HttpResponse execute(HttpRequest request, RequestOptions requestOptions) {
      final var body = new ByteArrayOutputStream();
      request.body().writeTo(body);
      requests.add(request);
      requestBodies.add(body.toString(StandardCharsets.UTF_8));
      if (failure != null) {
        throw failure;
      }
      return response;
    }

    @Override
    public CompletableFuture<HttpResponse> executeAsync(
        HttpRequest request, RequestOptions requestOptions) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void close() {
      closed = true;
      if (closeFailure != null) {
        throw closeFailure;
      }
    }
  }

  private static final class FakeHttpResponse implements HttpResponse {

    private final int statusCode;
    private final String contentType;
    private final String body;
    private boolean closed;

    private FakeHttpResponse(int statusCode, String contentType, String body) {
      this.statusCode = statusCode;
      this.contentType = contentType;
      this.body = body;
    }

    @Override
    public int statusCode() {
      return statusCode;
    }

    @Override
    public Headers headers() {
      return Headers.builder().put("content-type", contentType).build();
    }

    @Override
    public InputStream body() {
      return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public void close() {
      closed = true;
    }
  }
}
