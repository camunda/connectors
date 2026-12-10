/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.tool;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.common.annotation.AgenticAiRecord;
import io.camunda.connector.agenticai.common.json.FeelOffsetDateTimeDeserializer;
import io.camunda.connector.agenticai.common.json.FeelOffsetDateTimeSerializer;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The persisted tool-call-result element type (as opposed to {@link ToolCallResult}, the transient
 * tool-return DTO which keeps its untyped {@code Object content}). Unlike {@link ToolCallResult},
 * this type carries a structured {@link Content} list so later stages (capability-aware routing,
 * provider-specific chat model implementations) can inspect the shape of a tool result without
 * stringifying it.
 *
 * <p>{@code error} marks a result as a tool call error. It is written to JSON as {@code
 * toolCallError}, only when it is true. A {@code toolCallError} value that does not read as a flag
 * (see {@link ToolCallResult#asToolCallErrorFlag}) stays in {@code properties} and is written back
 * as it was. A JSON null leaves the result unflagged and stores nothing. A {@code toolCallError}
 * value that reads as a flag is removed from {@code properties} and flags the result only when it
 * reads as true. A flagged result has no {@code toolCallError} entry in its {@code properties}. A
 * provider with an error field for tool results may send the flag in it.
 *
 * <p><b>Backward compatibility (Camunda 8.9):</b> before this type existed, a persisted tool call
 * result was a flat JSON object matching {@link ToolCallResult} — {@code content} was a raw
 * scalar/object/array and any additional (framework-internal) properties were flattened as
 * top-level fields. This type's {@code content} field only deserializes the current structured
 * shape; legacy state is migrated on read by an explicit persisted schema version at each
 * conversation root plus a shared upcaster (see {@code AgentContextSchemaMigration}), not by
 * inspecting the shape of {@code content} — that heuristic was ambiguous with gateway tool results
 * persisted as a list of provider content blocks sharing the same type discriminators. The write
 * path always re-persists this type in its structured shape — a conversation touched again after
 * upgrading is rewritten into the new format on its next write, even if it was originally read from
 * 8.9 data.
 */
@AgenticAiRecord
@JsonDeserialize(builder = ToolCallResultContent.ToolCallResultContentJacksonProxyBuilder.class)
public record ToolCallResultContent(
    @Nullable String id,
    @Nullable String name,
    List<Content> content,
    @Nullable String elementId,
    @Nullable
        @JsonSerialize(using = FeelOffsetDateTimeSerializer.class)
        @JsonDeserialize(using = FeelOffsetDateTimeDeserializer.class)
        OffsetDateTime completedAt,
    @JsonProperty("toolCallError") @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean error,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) @JsonAnySetter @JsonAnyGetter
        Map<String, Object> properties)
    implements ToolCallResultContentBuilder.With {

  public ToolCallResultContent {
    final var state = ToolCallResult.ErrorState.of(error, properties);
    error = state.error();
    properties = state.properties();
  }

  public static ToolCallResultContentBuilder builder() {
    return ToolCallResultContentBuilder.builder();
  }

  /**
   * The tool call result of a rejected call: its rejection as text, flagged as a tool call error.
   *
   * @throws IllegalArgumentException if the call is not rejected
   */
  public static ToolCallResultContent forRejectedToolCall(
      ToolCall toolCall, OffsetDateTime completedAt) {
    if (toolCall.rejection() == null) {
      throw new IllegalArgumentException(
          "The tool call '%s' is not rejected".formatted(toolCall.id()));
    }
    return builder()
        .id(toolCall.id())
        .name(toolCall.name())
        .content(Content.blocksOf(toolCall.rejection()))
        .completedAt(completedAt)
        .error(true)
        .build();
  }

  /**
   * Forward normalization: lifts a live {@link ToolCallResult}'s untyped {@code content} into the
   * structured {@link Content} list ({@link Content#blocksOf}), preserving every other field
   * verbatim.
   */
  public static ToolCallResultContent from(ToolCallResult result) {
    return builder()
        .id(result.id())
        .name(result.name())
        .elementId(result.elementId())
        .completedAt(result.completedAt())
        .error(result.error())
        .properties(result.properties())
        .content(Content.blocksOf(result.content()))
        .build();
  }

  /**
   * Custom proxy builder mirroring {@link ToolCallResult.ToolCallResultJacksonProxyBuilder}: it
   * collects unknown top-level fields (the flattened {@code properties} of 8.9 data, e.g. {@code
   * interrupted: true}) via {@code @JsonAnySetter}, since the generated builder's immutable-copy
   * getter can't be mutated by Jackson during deserialization. It reads {@code toolCallError} as a
   * flag when the value reads as one and keeps any other value in {@code properties}. A JSON null
   * leaves the result unflagged and stores nothing.
   */
  @JsonPOJOBuilder(withPrefix = "")
  public static class ToolCallResultContentJacksonProxyBuilder
      extends ToolCallResultContentBuilder {
    private final Map<String, Object> unknownProperties = new HashMap<>();

    @JsonAnySetter
    public void set(String key, Object value) {
      unknownProperties.put(key, value);
    }

    @JsonProperty(ToolCallResult.PROPERTY_TOOL_CALL_ERROR)
    private void toolCallError(@Nullable Object value) {
      if (value == null) {
        return;
      }
      ToolCallResult.asToolCallErrorFlag(value)
          .ifPresentOrElse(
              this::error,
              () -> unknownProperties.put(ToolCallResult.PROPERTY_TOOL_CALL_ERROR, value));
    }

    @Override
    public ToolCallResultContent build() {
      if (!unknownProperties.isEmpty()) {
        Map<String, Object> merged = new HashMap<>(unknownProperties);
        Map<String, Object> explicit = super.properties();
        if (explicit != null && !explicit.isEmpty()) {
          merged.putAll(explicit);
        }
        super.properties(merged);
      }
      return super.build();
    }
  }
}
