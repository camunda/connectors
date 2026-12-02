/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic;

import static io.camunda.connector.agenticai.aiagent.agent.AgentErrorCodes.ERROR_CODE_FAILED_MODEL_CALL;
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
import io.camunda.connector.agenticai.aiagent.TestAgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatRequest;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatResult;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ContentFilteredException;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.AgentMetrics;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;
import io.camunda.connector.agenticai.aiagent.model.message.StopReason;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.request.ResponseFormatConfiguration.JsonResponseFormatConfiguration;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.request.AgentTaskResponseConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicApiBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicConnection;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.skyscreamer.jsonassert.JSONAssert;

class AnthropicChatModelTest {

  private static final AnthropicChatModelConfiguration CONFIGURATION =
      new AnthropicChatModelConfiguration(
          new AnthropicConnection(
              new AnthropicApiBackend(
                  new AnthropicApiBackend.AnthropicApi("sk-ant-test", null, null, null, null)),
              new AnthropicModel("claude-sonnet-4-6", null),
              null));

  private static final ChatRequest REQUEST =
      new ChatRequest(
          TestAgentExecutionContext.withConfiguration(
              new AgentConfiguration(null, null, null, null, null, null, null)),
          new ConversationSnapshot(
              List.of(
                  UserMessage.builder()
                      .content(List.of(TextContent.textContent("What is the weather in Berlin?")))
                      .build()),
              List.of()));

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

  private final AnthropicChatModel chatModel =
      new AnthropicChatModel(
          new AnthropicClientImpl(
              ClientOptions.builder()
                  .httpClient(httpClient)
                  .putHeader("x-api-key", "sk-ant-test")
                  .maxRetries(0)
                  .build()),
          CONFIGURATION,
          new AnthropicMessageRequestConverter(
              new AnthropicContentConverter(TestObjectMapperSupplier.INSTANCE)),
          new AnthropicMessageResponseConverter(TestObjectMapperSupplier.INSTANCE));

  @Test
  void sendsTheConvertedConversationAsOneStreamingRequest() throws Exception {
    httpClient.response = new FakeHttpResponse(200, "text/event-stream", TEXT_ANSWER_STREAM);
    final var request =
        new ChatRequest(
            TestAgentExecutionContext.withConfiguration(
                new AgentConfiguration(
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    new AgentTaskResponseConfiguration(
                        new JsonResponseFormatConfiguration(
                            Map.of("type", "object", "required", List.of("forecast")), null),
                        null))),
            REQUEST.snapshot());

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
  void assemblesStreamedTextAndToolUseDeltasIntoTheResult() {
    httpClient.response =
        new FakeHttpResponse(
            200,
            "text/event-stream",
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
  void keepsTheClientOpenAfterACall() {
    httpClient.response = new FakeHttpResponse(200, "text/event-stream", TEXT_ANSWER_STREAM);

    chatModel.execute(REQUEST);

    assertThat(httpClient.closed).isFalse();
  }

  @Test
  void closesTheResponseStreamWhenReadingItFails() {
    final var response =
        new FakeHttpResponse(
            200,
            "text/event-stream",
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
        new FakeHttpResponse(
            200,
            "text/event-stream",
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

  @Test
  void propagatesRejectionOfTheResponseUnwrapped() {
    httpClient.response =
        new FakeHttpResponse(
            200,
            "text/event-stream",
            """
            event: message_start
            data: {"type":"message_start","message":{"id":"msg_1","type":"message","role":"assistant","model":"claude-sonnet-4-6","content":[],"stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":10,"output_tokens":1}}}

            event: message_delta
            data: {"type":"message_delta","delta":{"stop_reason":"refusal","stop_sequence":null},"usage":{"output_tokens":1}}

            event: message_stop
            data: {"type":"message_stop"}

            """);

    assertThatThrownBy(() -> chatModel.execute(REQUEST))
        .isExactlyInstanceOf(ContentFilteredException.class)
        .hasMessage("Model response was blocked by provider content filtering.")
        .hasNoCause();
  }

  @Test
  void propagatesConnectorExceptionFromTheTransportUnwrapped() {
    final var tokenExchangeFailure =
        new ConnectorException("OAUTH_TOKEN_EXCHANGE_FAILED", "invalid_client");
    httpClient.failure = tokenExchangeFailure;

    assertThatThrownBy(() -> chatModel.execute(REQUEST)).isSameAs(tokenExchangeFailure);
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

  private static final class FakeHttpClient implements HttpClient {

    private final List<String> requestBodies = new ArrayList<>();
    private @Nullable HttpResponse response;
    private @Nullable RuntimeException failure;
    private @Nullable RuntimeException closeFailure;
    private boolean closed;

    @Override
    public HttpResponse execute(HttpRequest request, RequestOptions requestOptions) {
      final var body = new ByteArrayOutputStream();
      request.body().writeTo(body);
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
