/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider;

import static io.camunda.connector.agenticai.common.json.JacksonExceptionMessageExtractor.humanReadableJsonProcessingExceptionMessage;
import static io.camunda.connector.agenticai.common.json.ObjectMapperConstants.STRING_OBJECT_MAP_TYPE_REFERENCE;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import java.util.Map;

/** The arguments of a tool call that a model sends as JSON text. */
public final class ToolCallArguments {

  private static final int MAX_ECHO_CODE_POINTS = 200;

  private ToolCallArguments() {}

  /**
   * The call with the arguments parsed from {@code argumentsJson}. Blank text and the JSON value
   * {@code null} give no arguments. When the text is not a JSON object, the call has no arguments
   * and a {@link ToolCall#rejection()} that tells the model the first 200 characters of the text
   * and the parser message.
   */
  public static ToolCall toolCall(
      ObjectMapper objectMapper, String id, String name, String argumentsJson) {
    final var call = ToolCall.builder().id(id).name(name);
    if (argumentsJson.isBlank()) {
      return call.build();
    }
    try {
      final Map<String, Object> arguments =
          objectMapper.readValue(argumentsJson, STRING_OBJECT_MAP_TYPE_REFERENCE);
      return call.arguments(arguments).build();
    } catch (JsonProcessingException e) {
      return call.rejection(rejection(argumentsJson, e)).build();
    }
  }

  private static String rejection(String argumentsJson, JsonProcessingException e) {
    return ("The arguments of this call were not valid JSON and were discarded. The tool did not"
            + " run. You sent: %s (parser: %s). Call the tool again with the complete JSON object"
            + " of its arguments.")
        .formatted(echo(argumentsJson), humanReadableJsonProcessingExceptionMessage(e));
  }

  private static String echo(String text) {
    if (text.codePointCount(0, text.length()) <= MAX_ECHO_CODE_POINTS) {
      return text;
    }
    return text.substring(0, text.offsetByCodePoints(0, MAX_ECHO_CODE_POINTS));
  }
}
