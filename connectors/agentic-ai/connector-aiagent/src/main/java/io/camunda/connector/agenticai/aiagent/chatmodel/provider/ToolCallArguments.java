/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider;

import static io.camunda.connector.agenticai.common.json.ObjectMapperConstants.STRING_OBJECT_MAP_TYPE_REFERENCE;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall.InvalidJsonArguments;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The one rule that turns the arguments text of a tool call into arguments or into a marked call,
 * for every provider that is not the LangChain4j bridge.
 */
public final class ToolCallArguments {

  private ToolCallArguments() {}

  /**
   * Reads the arguments text as one JSON object. Blank text and the JSON value {@code null} give
   * empty arguments. The reading is strict: a one-element array is not unwrapped, and text after
   * the first value is an error.
   *
   * @throws JsonProcessingException when the text is not a JSON object
   */
  public static Map<String, Object> read(ObjectMapper objectMapper, String text)
      throws JsonProcessingException {
    if (text.isBlank()) {
      return Map.of();
    }
    final Map<String, Object> arguments =
        objectMapper
            .readerFor(STRING_OBJECT_MAP_TYPE_REFERENCE)
            .without(DeserializationFeature.UNWRAP_SINGLE_VALUE_ARRAYS)
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .readValue(text);
    return arguments == null ? Map.of() : arguments;
  }

  /** The call for the arguments text, without metadata. See the variant with metadata. */
  public static ToolCall toolCall(
      ObjectMapper objectMapper, String provider, String id, String name, String text) {
    return toolCall(objectMapper, provider, id, name, text, null);
  }

  /**
   * The call for the arguments text. Text that {@link #read} rejects gives a call that {@link
   * ToolCall#withUnparsedArguments} marks, with {@code provider} as the namespace of the raw text.
   *
   * @param metadata the metadata of the call, or {@code null} for none
   */
  public static ToolCall toolCall(
      ObjectMapper objectMapper,
      String provider,
      String id,
      String name,
      String text,
      @Nullable Map<String, Object> metadata) {
    final var call = ToolCall.builder().id(id).name(name).arguments(Map.of()).build();
    final var base = metadata == null ? call : call.withMetadata(metadata);
    try {
      return base.withArguments(read(objectMapper, text));
    } catch (JsonProcessingException e) {
      return base.withUnparsedArguments(provider, InvalidJsonArguments.of(text, e));
    }
  }
}
