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
import io.camunda.connector.agenticai.common.annotation.AgenticAiRecord;
import io.camunda.connector.agenticai.common.json.FeelOffsetDateTimeDeserializer;
import io.camunda.connector.agenticai.common.json.FeelOffsetDateTimeSerializer;
import java.math.BigInteger;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The transient tool-return DTO: the shape a completed BPMN element hands back to the agent, with
 * an untyped {@code content} (whatever object the tool produced). Contrast with {@link
 * ToolCallResultContent}, the persisted element type this is lifted into via {@link
 * ToolCallResultContent#from(ToolCallResult)}, which carries a structured {@code List<Content>}
 * instead.
 *
 * <p>{@code error} marks a result as a tool call error. It is written to JSON as {@code
 * toolCallError}, only when it is true. A {@code toolCallError} value, read from JSON or set as an
 * entry of {@code properties}, flags the result when it reads as true (see {@link
 * #asToolCallErrorFlag}). The result never keeps it in {@code properties}: a value that does not
 * read as a flag is dropped and logged at debug level. The property {@link #PROPERTY_INTERRUPTED}
 * marks a result as interrupted. A result lifted with {@link
 * ToolCallResultContent#from(ToolCallResult)} keeps both.
 */
@AgenticAiRecord
@JsonDeserialize(builder = ToolCallResult.ToolCallResultJacksonProxyBuilder.class)
public record ToolCallResult(
    @Nullable String id,
    @Nullable String name,
    @Nullable String elementId,
    @Nullable Object content,
    // engine-sourced completion timestamp (AHSP outputElement's completedAt: now()); absent for
    // results not produced by an AHSP tool element on a v11+ template, resolved by ingestion
    // normalization (see ADR 008)
    @Nullable
        @JsonSerialize(using = FeelOffsetDateTimeSerializer.class)
        @JsonDeserialize(using = FeelOffsetDateTimeDeserializer.class)
        OffsetDateTime completedAt,
    @JsonProperty("toolCallError") @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean error,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) @JsonAnySetter @JsonAnyGetter
        Map<String, Object> properties)
    implements ToolCallResultBuilder.With {

  private static final Logger LOGGER = LoggerFactory.getLogger(ToolCallResult.class);

  public static final String PROPERTY_INTERRUPTED = "interrupted";
  static final String PROPERTY_TOOL_CALL_ERROR = "toolCallError";
  public static final String CONTENT_NO_RESULT =
      "Tool execution succeeded, but returned no result.";
  public static final String CONTENT_CANCELLED = "Tool execution was canceled.";

  public ToolCallResult {
    final var state = ErrorState.of(id, name, error, properties);
    error = state.error();
    properties = state.properties();
  }

  public static ToolCallResult forCancelledToolCall(
      String id, String name, OffsetDateTime completedAt) {
    return ToolCallResult.builder()
        .id(id)
        .name(name)
        .content(CONTENT_CANCELLED)
        .completedAt(completedAt)
        .properties(Map.of(PROPERTY_INTERRUPTED, true))
        .build();
  }

  public static ToolCallResultBuilder builder() {
    return ToolCallResultBuilder.builder();
  }

  /**
   * Reads a {@code toolCallError} value as a flag. A JSON boolean is the flag, an integer is true
   * when it is not zero, and a string is true or false when it is {@code true} or {@code false}
   * (any of {@code true}, {@code True}, {@code TRUE}, and the same for false) after trimming. Any
   * other value is empty.
   */
  static Optional<Boolean> asToolCallErrorFlag(@Nullable Object value) {
    if (value instanceof Boolean flag) {
      return Optional.of(flag);
    }
    if (value instanceof Byte
        || value instanceof Short
        || value instanceof Integer
        || value instanceof Long) {
      return Optional.of(((Number) value).longValue() != 0);
    }
    if (value instanceof BigInteger integer) {
      return Optional.of(integer.signum() != 0);
    }
    if (value instanceof String text) {
      return switch (text.trim()) {
        case "true", "True", "TRUE" -> Optional.of(true);
        case "false", "False", "FALSE" -> Optional.of(false);
        default -> Optional.empty();
      };
    }
    return Optional.empty();
  }

  /**
   * Returns this result with the values of {@code input} that this result does not have.
   *
   * <p>The returned result has the {@code completedAt} of {@code input} when this result has none.
   * It is flagged as a tool call error when this result or {@code input} is flagged. Its {@code
   * properties} are the entries of {@code input} and then the entries of this result, which win on
   * the same key. All other values are the values of this result.
   */
  public ToolCallResult withMissingValuesFrom(ToolCallResult input) {
    final var mergedProperties = new HashMap<>(input.properties());
    mergedProperties.putAll(properties());
    return withCompletedAt(completedAt() != null ? completedAt() : input.completedAt())
        .withError(error() || input.error())
        .withProperties(mergedProperties);
  }

  /**
   * Custom proxy builder that fixes round-tripping of the {@code properties} map.
   *
   * <p>The generated {@link ToolCallResultBuilder} inherits {@code @JsonAnyGetter} on the {@code
   * properties()} getter, which flattens map entries as top-level JSON fields during serialization.
   * However, the same getter returns an immutable {@code Map.copyOf()}, so Jackson cannot add
   * unknown fields back into it during deserialization. Combined with
   * {@code @JsonIgnoreProperties(ignoreUnknown = true)} from {@link AgenticAiRecord}, unknown
   * fields are silently dropped instead of being collected into {@code properties}.
   *
   * <p>This builder provides a proper {@code @JsonAnySetter} method that collects unknown fields
   * and merges them into {@code properties} at build time. It passes a {@code toolCallError} value
   * on as an entry of {@code properties}, which the result reads as a flag or drops. A JSON null
   * leaves the result unflagged.
   */
  @JsonPOJOBuilder(withPrefix = "")
  public static class ToolCallResultJacksonProxyBuilder extends ToolCallResultBuilder {
    private final Map<String, Object> unknownProperties = new HashMap<>();

    @JsonAnySetter
    public void set(String key, Object value) {
      unknownProperties.put(key, value);
    }

    @JsonProperty(PROPERTY_TOOL_CALL_ERROR)
    private void toolCallError(@Nullable Object value) {
      if (value != null) {
        unknownProperties.put(PROPERTY_TOOL_CALL_ERROR, value);
      }
    }

    @Override
    public ToolCallResult build() {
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

  /**
   * The error flag and properties of a result after the {@code toolCallError} entry is read. The
   * entry is removed, and flags the result when it reads as true. An entry that does not read as a
   * flag is logged as dropped, with the id and the name of the result but not the value.
   */
  record ErrorState(boolean error, Map<String, Object> properties) {

    static ErrorState of(
        @Nullable String id, @Nullable String name, boolean error, Map<String, Object> properties) {
      if (!properties.containsKey(PROPERTY_TOOL_CALL_ERROR)) {
        return new ErrorState(error, properties);
      }
      final var flag = asToolCallErrorFlag(properties.get(PROPERTY_TOOL_CALL_ERROR));
      if (flag.isEmpty()) {
        LOGGER.debug(
            "Dropped the toolCallError value of the tool call result '{}' of tool '{}' because it does not read as a flag",
            id,
            name);
      }
      final var kept = new HashMap<>(properties);
      kept.remove(PROPERTY_TOOL_CALL_ERROR);
      return new ErrorState(error || flag.orElse(false), Map.copyOf(kept));
    }
  }
}
