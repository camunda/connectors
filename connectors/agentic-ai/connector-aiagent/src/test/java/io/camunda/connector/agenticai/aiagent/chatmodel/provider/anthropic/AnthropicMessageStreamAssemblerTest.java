/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.anthropic.core.JsonObject;
import com.anthropic.core.JsonString;
import com.anthropic.core.ObjectMappers;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.RawMessageStreamEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The vendor SDK's {@link com.anthropic.helpers.MessageAccumulator} accumulates a full sequence of
 * raw stream events (message_start, content_block_start, content_block_delta, content_block_stop,
 * message_delta, message_stop); for this unit test's purposes a minimal sequence covering exactly
 * those event kinds is sufficient to exercise the assembler's wiring without hand-rolling every
 * event variant a real streamed call would emit. Event fixtures are deserialized from JSON using
 * the SDK's own {@link ObjectMappers#jsonMapper()}.
 */
class AnthropicMessageStreamAssemblerTest {

  private final AnthropicMessageStreamAssembler assembler =
      AnthropicMessageStreamAssembler.accumulating();

  private static RawMessageStreamEvent eventFromJson(String json) {
    try {
      return ObjectMappers.jsonMapper().readValue(json, RawMessageStreamEvent.class);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Failed to parse test fixture JSON", e);
    }
  }

  @Test
  void assemblesMessageFromStreamedEvents() {
    final RawMessageStreamEvent messageStart =
        eventFromJson(
            """
            {
              "type": "message_start",
              "message": {
                "id": "msg_123",
                "type": "message",
                "role": "assistant",
                "model": "claude-test-model",
                "content": [],
                "stop_reason": null,
                "stop_sequence": null,
                "usage": {"input_tokens": 10, "output_tokens": 0}
              }
            }
            """);
    final RawMessageStreamEvent contentBlockStart =
        eventFromJson(
            """
            {
              "type": "content_block_start",
              "index": 0,
              "content_block": {"type": "text", "text": ""}
            }
            """);
    final RawMessageStreamEvent contentBlockDelta =
        eventFromJson(
            """
            {
              "type": "content_block_delta",
              "index": 0,
              "delta": {"type": "text_delta", "text": "Hello there"}
            }
            """);
    final RawMessageStreamEvent contentBlockStop =
        eventFromJson(
            """
            {
              "type": "content_block_stop",
              "index": 0
            }
            """);
    final RawMessageStreamEvent messageDelta =
        eventFromJson(
            """
            {
              "type": "message_delta",
              "delta": {"stop_reason": "end_turn", "stop_sequence": null},
              "usage": {"output_tokens": 5}
            }
            """);
    final RawMessageStreamEvent messageStop =
        eventFromJson(
            """
            {
              "type": "message_stop"
            }
            """);

    @SuppressWarnings("unchecked")
    final StreamResponse<RawMessageStreamEvent> stream = mock(StreamResponse.class);
    when(stream.stream())
        .thenReturn(
            Stream.of(
                messageStart,
                contentBlockStart,
                contentBlockDelta,
                contentBlockStop,
                messageDelta,
                messageStop));

    final Message assembled = assembler.assemble(stream);

    assertThat(assembled.id()).isEqualTo("msg_123");
    assertThat(assembled.model().asString()).isEqualTo("claude-test-model");
    assertThat(assembled.content()).hasSize(1);
    assertThat(assembled.content().get(0).text().orElseThrow().text()).isEqualTo("Hello there");
    assertThat(assembled.stopReason().orElseThrow().asString()).isEqualTo("end_turn");
    assertThat(assembled.usage().outputTokens()).isEqualTo(5);
  }

  @Test
  void assemblesToolUseBlockFromStreamedDeltas() {
    final RawMessageStreamEvent messageStart =
        eventFromJson(
            """
            {
              "type": "message_start",
              "message": {
                "id": "msg_123",
                "type": "message",
                "role": "assistant",
                "model": "claude-test-model",
                "content": [],
                "stop_reason": null,
                "stop_sequence": null,
                "usage": {"input_tokens": 10, "output_tokens": 0}
              }
            }
            """);
    final RawMessageStreamEvent contentBlockStart =
        eventFromJson(
            """
            {
              "type": "content_block_start",
              "index": 0,
              "content_block": {"type": "tool_use", "id": "toolu_1", "name": "myTool", "input": {}}
            }
            """);
    final RawMessageStreamEvent contentBlockDelta =
        eventFromJson(
            """
            {
              "type": "content_block_delta",
              "index": 0,
              "delta": {"type": "input_json_delta", "partial_json": "{\\"a\\":1}"}
            }
            """);
    final RawMessageStreamEvent contentBlockStop =
        eventFromJson(
            """
            {
              "type": "content_block_stop",
              "index": 0
            }
            """);
    final RawMessageStreamEvent messageDelta =
        eventFromJson(
            """
            {
              "type": "message_delta",
              "delta": {"stop_reason": "end_turn", "stop_sequence": null},
              "usage": {"output_tokens": 5}
            }
            """);
    final RawMessageStreamEvent messageStop =
        eventFromJson(
            """
            {
              "type": "message_stop"
            }
            """);

    @SuppressWarnings("unchecked")
    final StreamResponse<RawMessageStreamEvent> stream = mock(StreamResponse.class);
    when(stream.stream())
        .thenReturn(
            Stream.of(
                messageStart,
                contentBlockStart,
                contentBlockDelta,
                contentBlockStop,
                messageDelta,
                messageStop));

    final Message assembled = assembler.assemble(stream);

    assertThat(assembled.content()).hasSize(1);
    final var toolUse = assembled.content().get(0).toolUse().orElseThrow();
    assertThat(toolUse.name()).isEqualTo("myTool");
    final String serialized = serializeInput(toolUse._input());
    assertThat(serialized).contains("\"a\"").contains("1");
  }

  private static String serializeInput(com.anthropic.core.JsonValue input) {
    try {
      return ObjectMappers.jsonMapper().writeValueAsString(input);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Failed to serialize test assertion input", e);
    }
  }

  private static RawMessageStreamEvent inputJsonDelta(int index, String partialJson) {
    try {
      return eventFromJson(
          """
          {
            "type": "content_block_delta",
            "index": %d,
            "delta": {"type": "input_json_delta", "partial_json": %s}
          }
          """
              .formatted(index, ObjectMappers.jsonMapper().writeValueAsString(partialJson)));
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  private static RawMessageStreamEvent toolUseStart(int index, String id) {
    return eventFromJson(
        """
        {
          "type": "content_block_start",
          "index": %d,
          "content_block": {"type": "tool_use", "id": "%s", "name": "myTool", "input": {}}
        }
        """
            .formatted(index, id));
  }

  private static RawMessageStreamEvent blockStop(int index) {
    return eventFromJson(
        """
        {"type": "content_block_stop", "index": %d}
        """
            .formatted(index));
  }

  @ParameterizedTest
  @ValueSource(strings = {"{\"q\": \"a", "[1]"})
  void keepsAToolUseInputThatIsNotAJsonObjectAsItsText(String text) {
    final var first = text.substring(0, 1);
    final var rest = text.substring(1);
    @SuppressWarnings("unchecked")
    final StreamResponse<RawMessageStreamEvent> stream = mock(StreamResponse.class);
    when(stream.stream())
        .thenReturn(
            Stream.of(
                eventFromJson(
                    """
                    {
                      "type": "message_start",
                      "message": {
                        "id": "msg_123", "type": "message", "role": "assistant",
                        "model": "claude-test-model", "content": [],
                        "stop_reason": null, "stop_sequence": null,
                        "usage": {"input_tokens": 10, "output_tokens": 0}
                      }
                    }
                    """),
                toolUseStart(0, "toolu_broken"),
                toolUseStart(1, "toolu_valid"),
                inputJsonDelta(0, first),
                inputJsonDelta(1, "{\"a\":1}"),
                inputJsonDelta(0, rest),
                blockStop(0),
                blockStop(1),
                eventFromJson(
                    """
                    {
                      "type": "message_delta",
                      "delta": {"stop_reason": "tool_use", "stop_sequence": null},
                      "usage": {"output_tokens": 5}
                    }
                    """),
                eventFromJson("{\"type\": \"message_stop\"}")));

    final Message assembled = assembler.assemble(stream);

    assertThat(assembled.content()).hasSize(2);
    final var broken = assembled.content().get(0).toolUse().orElseThrow();
    assertThat(broken.id()).isEqualTo("toolu_broken");
    assertThat(broken._input()).isEqualTo(JsonString.of(text));
    final var valid = assembled.content().get(1).toolUse().orElseThrow();
    assertThat(valid.id()).isEqualTo("toolu_valid");
    assertThat(valid._input()).isInstanceOf(JsonObject.class);
    assertThat(((JsonObject) valid._input()).values()).containsOnlyKeys("a");
  }
}
