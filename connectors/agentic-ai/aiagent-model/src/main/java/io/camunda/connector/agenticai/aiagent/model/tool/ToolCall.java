/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.tool;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;
import io.camunda.connector.agenticai.common.annotation.AgenticAiRecord;
import io.soabase.recordbuilder.core.RecordBuilder;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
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
 * @param id the id of the call. The agent matches a tool call result to the call by this id.
 * @param name the name of the called tool
 * @param arguments the arguments the model passed to the tool
 * @param metadata data of the model provider stored with the call, or {@code null}
 * @param kind the kind of the tool the call names
 * @param rejection the error text that is the result of a call that must not be carried out, or
 *     {@code null}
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
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String rejection)
    implements ToolCallBuilder.With {

  public static final ToolKind DEFAULT_KIND = ToolKind.PROCESS;

  /**
   * A call as the model sent it, before the agent admits it.
   *
   * @param id the id of the call
   * @param name the name of the called tool
   * @param arguments the arguments the model passed to the tool
   */
  public ToolCall(String id, String name, Map<String, Object> arguments) {
    this(id, name, arguments, null, DEFAULT_KIND, null);
  }

  /**
   * A call as the model sent it, before the agent admits it.
   *
   * @param id the id of the call
   * @param name the name of the called tool
   * @param arguments the arguments the model passed to the tool
   * @param metadata data of the model provider stored with the call, or {@code null}
   */
  public ToolCall(
      String id,
      String name,
      Map<String, Object> arguments,
      @Nullable Map<String, Object> metadata) {
    this(id, name, arguments, metadata, DEFAULT_KIND, null);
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

  /**
   * A rejection takes precedence over the kind.
   *
   * @return {@link ResultSource#REJECTED} for a rejected call, otherwise the source that matches
   *     the kind
   */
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

  /**
   * Whether the agent produces the tool call result itself: the process never gets the call.
   *
   * @return {@code true} if the result source is not {@link ResultSource#PROCESS}
   */
  @JsonIgnore
  public boolean isLocal() {
    return resultSource() != ResultSource.PROCESS;
  }

  /**
   * The call with the given arguments. Keeps a {@code null} value in the arguments, which a model
   * can send explicitly and the immutable copy of the generated wither rejects.
   */
  @Override
  public ToolCall withArguments(Map<String, Object> arguments) {
    return new ToolCall(
        id,
        name,
        Collections.unmodifiableMap(new LinkedHashMap<>(arguments)),
        metadata,
        kind,
        rejection);
  }

  /**
   * Returns a new builder.
   *
   * @return a {@link ToolCallJacksonProxyBuilder} with the kind {@link #DEFAULT_KIND}
   */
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

    /** Creates a builder with the kind {@link ToolCall#DEFAULT_KIND}. */
    public ToolCallJacksonProxyBuilder() {}

    @Override
    public ToolCallBuilder arguments(@Nullable Map<String, Object> arguments) {
      this.arguments = arguments;
      return this;
    }

    @Override
    public Map<String, Object> arguments() {
      return arguments == null ? Map.of() : arguments;
    }

    @Override
    public ToolCall build() {
      return super.build().withArguments(arguments());
    }
  }
}
