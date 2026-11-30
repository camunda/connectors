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
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.agenticai.aiagent.model.message.content.AgentDocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ProviderContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ReasoningContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.common.annotation.AgenticAiRecord;
import io.camunda.connector.agenticai.common.json.FeelOffsetDateTimeDeserializer;
import io.camunda.connector.agenticai.common.json.FeelOffsetDateTimeSerializer;
import io.camunda.connector.api.document.Document;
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
 *
 * @param id the id of the tool call this result belongs to, or {@code null}
 * @param name the name of the called tool, or {@code null}
 * @param content the content blocks of the result
 * @param elementId the id of the BPMN element that produced the result, or {@code null}
 * @param completedAt when the tool call completed, or {@code null}
 * @param properties further properties of the result, written to JSON as top-level fields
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
    @JsonInclude(JsonInclude.Include.NON_EMPTY) @JsonAnySetter @JsonAnyGetter
        Map<String, Object> properties)
    implements ToolCallResultContentBuilder.With {

  /**
   * Returns a new builder.
   *
   * @return an empty builder
   */
  public static ToolCallResultContentBuilder builder() {
    return ToolCallResultContentBuilder.builder();
  }

  /**
   * The tool call result of a rejected call: its rejection as text.
   *
   * @param toolCall the rejected call
   * @param completedAt when the call completed
   * @return the result with the id and the name of the call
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
        .content(contentFromObject(toolCall.rejection()))
        .completedAt(completedAt)
        .build();
  }

  /**
   * Forward normalization: lifts a live {@link ToolCallResult}'s untyped {@code content} into the
   * structured {@link Content} list, preserving every other field verbatim.
   *
   * @param result the result a tool returned
   * @return the result with its content as content blocks, see {@link #contentFromObject}
   */
  public static ToolCallResultContent from(ToolCallResult result) {
    return builder()
        .id(result.id())
        .name(result.name())
        .elementId(result.elementId())
        .completedAt(result.completedAt())
        .properties(result.properties())
        .content(contentFromObject(result.content()))
        .build();
  }

  /**
   * Lifts the value of a tool result, an already-deserialized Java object, into content blocks:
   * null and blank text give no block, text gives a {@link TextContent}, a document a {@link
   * DocumentContent}, anything else an {@link ObjectContent}. The results of process tools ({@link
   * #from(ToolCallResult)}) and of runtime tools take this path. The mirror-image lift for raw JSON
   * nodes read from legacy (Camunda 8.9) data lives in {@code
   * AgentContextSchemaMigration#liftLegacyContent}.
   *
   * @param content the value of the tool result, or {@code null}
   * @return the content blocks, empty or with one block
   */
  public static List<Content> contentFromObject(@Nullable Object content) {
    return switch (content) {
      case null -> List.of();
      case String s -> s.isBlank() ? List.of() : List.of(TextContent.textContent(s));
      case Document document -> List.of(DocumentContent.documentContent(document));
      default -> List.of(ObjectContent.objectContent(content));
    };
  }

  /**
   * The result with every document that is the whole content of the result (a top-level {@link
   * DocumentContent}) as an {@link AgentDocumentContent}, which the model sees as its handle.
   * Documents nested in an {@link ObjectContent} stay documents. A result that holds no top-level
   * document is returned as it is, so applying this twice gives the same result.
   *
   * @return the result with its top-level documents as references, or this result
   * @throws
   *     io.camunda.connector.agenticai.aiagent.model.document.UnsupportedDocumentReferenceException
   *     if the reference type of a document is not supported
   */
  public ToolCallResultContent withDocumentsAsReferences() {
    if (content.stream().noneMatch(DocumentContent.class::isInstance)) {
      return this;
    }
    return withContent(
        content.stream()
            .map(block ->
                switch (block) {
                  case DocumentContent documentContent ->
                      (Content)
                          new AgentDocumentContent(
                              AgentDocumentId.of(documentContent.document()),
                              DocumentDelivery.REFERENCE,
                              documentContent.metadata());
                  case TextContent ignored -> block;
                  case AgentDocumentContent ignored -> block;
                  case ObjectContent ignored -> block;
                  case ReasoningContent ignored -> block;
                  case ProviderContent ignored -> block;
                })
            .toList());
  }

  /**
   * Custom proxy builder mirroring {@link ToolCallResult.ToolCallResultJacksonProxyBuilder}: it
   * collects unknown top-level fields (the flattened {@code properties} of 8.9 data, e.g. {@code
   * interrupted: true}) via {@code @JsonAnySetter}, since the generated builder's immutable-copy
   * getter can't be mutated by Jackson during deserialization.
   */
  @JsonPOJOBuilder(withPrefix = "")
  public static class ToolCallResultContentJacksonProxyBuilder
      extends ToolCallResultContentBuilder {
    private final Map<String, Object> unknownProperties = new HashMap<>();

    /** Creates an empty builder. */
    public ToolCallResultContentJacksonProxyBuilder() {}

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
