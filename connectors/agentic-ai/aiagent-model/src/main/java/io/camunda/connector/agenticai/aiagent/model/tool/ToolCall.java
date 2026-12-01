/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.tool;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.io.JsonEOFException;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import io.camunda.connector.agenticai.common.annotation.AgenticAiRecord;
import io.soabase.recordbuilder.core.RecordBuilder;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * A call of a tool by the model.
 *
 * <p>{@code kind} is the kind of the tool the call names, {@link ToolKind#PROCESS} when no tool has
 * the name. It is written to JSON only for a {@link ToolKind#RUNTIME} call; a missing value reads
 * as {@link ToolKind#PROCESS}.
 *
 * <p>{@code rejection} is the error text that is the tool call result of a call that must not be
 * carried out, such as the call of a tool that does not exist. It is written to JSON only when set.
 * Both are set once, when the agent admits the call.
 *
 * <p>{@code invalidJsonArguments} marks a call whose arguments the model sent as text that is not a
 * JSON object. It is never written to JSON, so it lives only for the job that received the call.
 * {@link #markedInvalid} marks a call and empties its arguments. {@link #withUnparsedArguments}
 * also keeps the text under {@link #METADATA_INVALID_ARGUMENTS} in the metadata entry of the
 * provider that sent it, and it is written with the metadata.
 */
@AgenticAiRecord
@JsonDeserialize(builder = ToolCall.ToolCallJacksonProxyBuilder.class)
public record ToolCall(
    String id,
    String name,
    Map<String, Object> arguments,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable Map<String, Object> metadata,
    @JsonInclude(value = JsonInclude.Include.CUSTOM, valueFilter = ProcessKindFilter.class)
        @RecordBuilder.Initializer("DEFAULT_KIND")
        ToolKind kind,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String rejection,
    @JsonIgnore @Nullable InvalidJsonArguments invalidJsonArguments)
    implements ToolCallBuilder.With {

  public static final ToolKind DEFAULT_KIND = ToolKind.PROCESS;

  /** The key of the raw arguments in the metadata entry of a provider. */
  public static final String METADATA_INVALID_ARGUMENTS = "invalidArguments";

  /** A call with all components except the invalid JSON marker. */
  public ToolCall(
      String id,
      String name,
      Map<String, Object> arguments,
      @Nullable Map<String, Object> metadata,
      ToolKind kind,
      @Nullable String rejection) {
    this(id, name, arguments, metadata, kind, rejection, null);
  }

  /** A call as the model sent it, before the agent admits it. */
  public ToolCall(String id, String name, Map<String, Object> arguments) {
    this(id, name, arguments, null, DEFAULT_KIND, null, null);
  }

  /** A call as the model sent it, before the agent admits it. */
  public ToolCall(
      String id,
      String name,
      Map<String, Object> arguments,
      @Nullable Map<String, Object> metadata) {
    this(id, name, arguments, metadata, DEFAULT_KIND, null, null);
  }

  /** Who produces the tool call result of a call. */
  public enum ResultSource {
    /** The process: the call activates a BPMN element. */
    PROCESS,
    /** A runtime tool, executed by the agent. */
    RUNTIME,
    /** The agent, with the rejection as the result. The call is never carried out. */
    REJECTED
  }

  /** A rejection takes precedence over the kind. */
  @JsonIgnore
  public ResultSource resultSource() {
    if (rejection != null) {
      return ResultSource.REJECTED;
    }
    return switch (kind) {
      case PROCESS -> ResultSource.PROCESS;
      case RUNTIME -> ResultSource.RUNTIME;
    };
  }

  /** Whether the agent produces the tool call result itself: the process never gets the call. */
  @JsonIgnore
  public boolean isLocal() {
    return resultSource() != ResultSource.PROCESS;
  }

  /**
   * The call with the given arguments. Keeps a {@code null} value in the arguments, which a model
   * can send explicitly and the immutable copy of the generated wither rejects. Keeps the invalid
   * JSON marker.
   */
  @Override
  public ToolCall withArguments(Map<String, Object> arguments) {
    return new ToolCall(
        id,
        name,
        Collections.unmodifiableMap(new LinkedHashMap<>(arguments)),
        metadata,
        kind,
        rejection,
        invalidJsonArguments);
  }

  /** The call as a marked call: empty arguments and the marker. Other components are kept. */
  public ToolCall markedInvalid(InvalidJsonArguments invalid) {
    return new ToolCall(id, name, Map.of(), metadata, kind, rejection, invalid);
  }

  /**
   * The call as a marked call: empty arguments, the marker, and the raw text under {@link
   * #METADATA_INVALID_ARGUMENTS} in the metadata entry of {@code provider}. Other metadata is kept.
   */
  public ToolCall withUnparsedArguments(String provider, InvalidJsonArguments invalid) {
    final var metadataCopy =
        new LinkedHashMap<String, Object>(metadata == null ? Map.of() : metadata);
    final var entry = new LinkedHashMap<String, Object>();
    if (metadataCopy.get(provider) instanceof Map<?, ?> existing) {
      existing.forEach((key, value) -> entry.put(String.valueOf(key), value));
    }
    entry.put(METADATA_INVALID_ARGUMENTS, invalid.text());
    metadataCopy.put(provider, entry);
    return withMetadata(metadataCopy).markedInvalid(invalid);
  }

  /** The raw arguments that {@code provider} stored for this call, or empty when it stored none. */
  public Optional<String> unparsedArguments(String provider) {
    if (metadata != null
        && metadata.get(provider) instanceof Map<?, ?> entry
        && entry.get(METADATA_INVALID_ARGUMENTS) instanceof String text) {
      return Optional.of(text);
    }
    return Optional.empty();
  }

  /**
   * The raw text of the arguments of a call that is not a JSON object, and why it is not.
   *
   * @param text the raw text of the arguments
   * @param parserMessage a fixed phrase and the position of the failure, never a part of the text
   */
  public record InvalidJsonArguments(String text, String parserMessage) {

    /**
     * The marker for {@code text} that failed to parse with {@code e}. The parser message is a
     * fixed phrase for the type of the exception, with the line and the column of the failure when
     * the exception has them. It does not use the message of the exception, which can quote parts
     * of the text.
     */
    public static InvalidJsonArguments of(String text, JsonProcessingException e) {
      final String reason =
          switch (e) {
            case JsonEOFException eof -> "the JSON ends before it is complete";
            case JsonParseException parse -> "unexpected character";
            case MismatchedInputException mismatch -> "the value is not a JSON object";
            default -> "the value is not valid JSON";
          };
      final JsonLocation location = e.getLocation();
      final String position =
          location == null
              ? ""
              : " at line %d, column %d".formatted(location.getLineNr(), location.getColumnNr());
      return new InvalidJsonArguments(text, reason + position);
    }
  }

  public static ToolCallBuilder builder() {
    return new ToolCallJacksonProxyBuilder();
  }

  /**
   * The builder of {@link ToolCall#builder()} and of a call that is read from JSON. Keeps a {@code
   * null} value in the arguments, which a model can send explicitly and the immutable copy of the
   * generated builder rejects. Arguments that are not set or are {@code null} build as an empty
   * map.
   */
  @JsonPOJOBuilder(withPrefix = "")
  public static class ToolCallJacksonProxyBuilder extends ToolCallBuilder {
    private @Nullable Map<String, Object> arguments;

    @Override
    public ToolCallBuilder arguments(@Nullable Map<String, Object> arguments) {
      this.arguments = arguments;
      return this;
    }

    @Override
    public Map<String, Object> arguments() {
      return arguments == null ? Map.of() : arguments;
    }

    @JsonIgnore
    @Override
    public ToolCallBuilder invalidJsonArguments(
        @Nullable InvalidJsonArguments invalidJsonArguments) {
      return super.invalidJsonArguments(invalidJsonArguments);
    }

    @Override
    public ToolCall build() {
      return super.build().withArguments(arguments());
    }
  }
}
