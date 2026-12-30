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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * A tool call result with its content as a structured {@link Content} list. {@link ToolCallResult}
 * holds the same fields with an untyped {@code content}, and {@link #from(ToolCallResult)} converts
 * it.
 *
 * <p>{@code error} marks a result as a tool call error. It is written to JSON as {@code
 * toolCallError}, only when it is true. A {@code toolCallError} value, read from JSON or set as an
 * entry of {@code properties}, flags the result when it reads as true (see {@link
 * ToolCallResult#asToolCallErrorFlag}). The result never keeps it in {@code properties}: a value
 * that does not read as a flag is dropped and logged at debug level.
 *
 * <p>In JSON, {@code content} is a list of {@link Content} blocks, and the entries of {@code
 * properties} are top-level fields.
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
        Map<String, @Nullable Object> properties)
    implements ToolCallResultContentBuilder.With {

  public ToolCallResultContent {
    final var state = ToolCallResult.ErrorState.of(id, name, error, properties);
    error = state.error();
    properties = state.properties();
  }

  public static ToolCallResultContentBuilder builder() {
    return new ToolCallResultContentJacksonProxyBuilder();
  }

  /**
   * A builder with the values of this result. It keeps a {@code null} value in the properties,
   * which the immutable copy of the generated builder rejects.
   */
  @Override
  public ToolCallResultContentBuilder with() {
    return builder()
        .id(id)
        .name(name)
        .content(content)
        .elementId(elementId)
        .completedAt(completedAt)
        .error(error)
        .properties(properties);
  }

  /**
   * The result with the given properties. Keeps a {@code null} value in the properties, which the
   * immutable copy of the generated wither rejects.
   */
  @Override
  public ToolCallResultContent withProperties(
      @JsonInclude(JsonInclude.Include.NON_EMPTY) @JsonAnySetter
          Map<String, @Nullable Object> properties) {
    return new ToolCallResultContent(id, name, content, elementId, completedAt, error, properties);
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
   * Lifts the untyped {@code content} of a {@link ToolCallResult} into the structured {@link
   * Content} list ({@link Content#blocksOf}) and keeps every other value unchanged.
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
   * The builder of {@link ToolCallResultContent#builder()} and of a result that is read from JSON.
   * It collects the unknown top-level fields of the JSON, for example {@code interrupted: true},
   * into {@code properties} with {@code @JsonAnySetter}, together with the properties that the
   * caller sets. The generated builder cannot do this: Jackson cannot add to the immutable copy
   * that its {@code properties} getter returns.
   *
   * <p>The properties keep a {@code null} value, which the immutable copy of the generated builder
   * rejects. A non-null {@code toolCallError} value is passed on as an entry of {@code properties},
   * which the result reads as a flag or drops. A JSON {@code null} for {@code toolCallError} leaves
   * the result unflagged and is not kept.
   *
   * <p>This builder has the same logic as {@link ToolCallResult.ToolCallResultJacksonProxyBuilder}.
   * Keep the two aligned.
   */
  @JsonPOJOBuilder(withPrefix = "")
  public static class ToolCallResultContentJacksonProxyBuilder
      extends ToolCallResultContentBuilder {
    private final Map<String, @Nullable Object> unknownProperties = new LinkedHashMap<>();
    private @Nullable Map<String, @Nullable Object> explicitProperties;

    @JsonAnySetter
    public void set(String key, @Nullable Object value) {
      unknownProperties.put(key, value);
    }

    @JsonProperty(ToolCallResult.PROPERTY_TOOL_CALL_ERROR)
    private void toolCallError(@Nullable Object value) {
      if (value != null) {
        unknownProperties.put(ToolCallResult.PROPERTY_TOOL_CALL_ERROR, value);
      }
    }

    @Override
    public ToolCallResultContentBuilder properties(
        @JsonInclude(JsonInclude.Include.NON_EMPTY) @JsonAnySetter
            @Nullable Map<String, @Nullable Object> properties) {
      explicitProperties = properties == null ? null : new LinkedHashMap<>(properties);
      return this;
    }

    @Override
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    @JsonAnySetter
    @JsonAnyGetter
    public Map<String, @Nullable Object> properties() {
      final var merged = new LinkedHashMap<>(unknownProperties);
      if (explicitProperties != null) {
        merged.putAll(explicitProperties);
      }
      return Collections.unmodifiableMap(merged);
    }

    @Override
    public ToolCallResultContent build() {
      return super.build().withProperties(properties());
    }
  }
}
