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
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import io.camunda.connector.agenticai.common.annotation.AgenticAiRecord;
import io.camunda.connector.agenticai.common.json.FeelOffsetDateTimeDeserializer;
import io.camunda.connector.agenticai.common.json.FeelOffsetDateTimeSerializer;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The transient tool-return DTO: the shape a completed BPMN element hands back to the agent, with
 * an untyped {@code content} (whatever object the tool produced). Contrast with {@link
 * ToolCallResultContent}, the persisted element type this is lifted into via {@link
 * ToolCallResultContent#from(ToolCallResult)}, which carries a structured {@code List<Content>}
 * instead.
 *
 * @param id the id of the tool call this result belongs to, or {@code null}
 * @param name the name of the called tool, or {@code null}
 * @param elementId the id of the BPMN element that produced the result, or {@code null}
 * @param content the value the tool returned, or {@code null}
 * @param completedAt when the tool call completed, or {@code null}
 * @param properties further properties of the result, written to JSON as top-level fields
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
    @JsonInclude(JsonInclude.Include.NON_EMPTY) @JsonAnySetter @JsonAnyGetter
        Map<String, Object> properties)
    implements ToolCallResultBuilder.With {

  public static final String PROPERTY_INTERRUPTED = "interrupted";
  public static final String CONTENT_NO_RESULT =
      "Tool execution succeeded, but returned no result.";
  public static final String CONTENT_CANCELLED = "Tool execution was canceled.";

  /**
   * The result of a canceled tool call: the content {@link #CONTENT_CANCELLED} and the property
   * {@link #PROPERTY_INTERRUPTED} set to {@code true}.
   *
   * @param id the id of the tool call
   * @param name the name of the called tool
   * @param completedAt when the tool call was canceled
   * @return the result of the canceled tool call
   */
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

  /**
   * Returns a new builder.
   *
   * @return an empty builder
   */
  public static ToolCallResultBuilder builder() {
    return ToolCallResultBuilder.builder();
  }

  /**
   * Returns this result with the values of {@code input} that this result does not have.
   *
   * <p>The returned result has the {@code completedAt} of {@code input} when this result has none.
   * Its {@code properties} are the entries of {@code input} and then the entries of this result,
   * which win on the same key. All other values are the values of this result.
   *
   * @param input the result to take the missing values from
   * @return this result with the missing values of {@code input}
   */
  public ToolCallResult withMissingValuesFrom(ToolCallResult input) {
    final var mergedProperties = new HashMap<>(input.properties());
    mergedProperties.putAll(properties());
    return withCompletedAt(completedAt() != null ? completedAt() : input.completedAt())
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
   * and merges them into {@code properties} at build time.
   */
  @JsonPOJOBuilder(withPrefix = "")
  public static class ToolCallResultJacksonProxyBuilder extends ToolCallResultBuilder {
    private final Map<String, Object> unknownProperties = new HashMap<>();

    /** Creates an empty builder. */
    public ToolCallResultJacksonProxyBuilder() {}

    /**
     * Collects an unknown JSON field. At build time, it is added to {@code properties}, unless
     * {@code properties} has an entry with the same key.
     *
     * @param key the name of the field
     * @param value the value of the field
     */
    @JsonAnySetter
    public void set(String key, Object value) {
      unknownProperties.put(key, value);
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
}
