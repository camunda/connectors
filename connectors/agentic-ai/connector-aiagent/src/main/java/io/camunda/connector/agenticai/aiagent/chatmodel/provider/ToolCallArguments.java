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
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;

/** The arguments of a tool call that a model sends as JSON text. */
public final class ToolCallArguments {

  private static final int MAX_ECHO_CODE_POINTS = 200;

  private static final ObjectReader ARGUMENTS_READER =
      new ObjectMapper()
          .readerFor(STRING_OBJECT_MAP_TYPE_REFERENCE)
          .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

  private static final ObjectReader DECIMAL_ARGUMENTS_READER =
      ARGUMENTS_READER.with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

  private ToolCallArguments() {}

  /**
   * The call with the arguments parsed from {@code argumentsJson}. The text must be one JSON
   * object. The JSON value {@code null} gives no arguments. For any other text, such as blank text,
   * an array, a scalar or text after the object, the call has no arguments and a {@link
   * ToolCall#rejection()} that tells the model at most 200 code points of the text, the ones around
   * the position of the error, and the parser message, cut to 200 code points. Numbers are {@link
   * Integer}, {@link Long}, {@link java.math.BigInteger} or {@link Double}.
   */
  public static ToolCall toolCall(String id, String name, String argumentsJson) {
    return toolCall(id, name, argumentsJson, ARGUMENTS_READER, UnaryOperator.identity());
  }

  /**
   * Like {@link #toolCall}, but every number is a {@link BigDecimal} with the exact value of the
   * JSON text.
   */
  public static ToolCall toolCallWithDecimalNumbers(String id, String name, String argumentsJson) {
    return toolCall(
        id, name, argumentsJson, DECIMAL_ARGUMENTS_READER, ToolCallArguments::decimalArguments);
  }

  private static ToolCall toolCall(
      String id,
      String name,
      String argumentsJson,
      ObjectReader reader,
      UnaryOperator<@Nullable Map<String, Object>> argumentsMapper) {
    final var call = ToolCall.builder().id(id).name(name);
    try {
      final @Nullable Map<String, Object> arguments = reader.readValue(argumentsJson);
      return call.arguments(argumentsMapper.apply(arguments)).build();
    } catch (JsonProcessingException e) {
      return call.rejection(rejection(argumentsJson, e)).build();
    }
  }

  private static @Nullable Map<String, Object> decimalArguments(
      @Nullable Map<String, Object> arguments) {
    return arguments == null ? null : withDecimalNumbersIn(arguments);
  }

  private static <K> Map<K, Object> withDecimalNumbersIn(Map<K, ?> map) {
    final Map<K, Object> result = new LinkedHashMap<>();
    map.forEach((key, value) -> result.put(key, withDecimalNumbers(value)));
    return result;
  }

  private static @Nullable Object withDecimalNumbers(@Nullable Object value) {
    return switch (value) {
      case BigDecimal decimal -> decimal;
      case Number number -> new BigDecimal(number.toString());
      case Map<?, ?> map -> withDecimalNumbersIn(map);
      case List<?> list -> list.stream().map(ToolCallArguments::withDecimalNumbers).toList();
      case null, default -> value;
    };
  }

  private static String rejection(String argumentsJson, JsonProcessingException e) {
    return ("The arguments of this call were not a JSON object and were discarded. The tool did not"
            + " run. You sent: %s (parser: %s). Call the tool again with the complete JSON object"
            + " of its arguments.")
        .formatted(echo(argumentsJson, e), parserMessage(e));
  }

  /** The parser message, cut to {@value #MAX_ECHO_CODE_POINTS} code points. */
  private static String parserMessage(JsonProcessingException e) {
    final var message = humanReadableJsonProcessingExceptionMessage(e);
    return message.codePointCount(0, message.length()) <= MAX_ECHO_CODE_POINTS
        ? message
        : message.substring(0, message.offsetByCodePoints(0, MAX_ECHO_CODE_POINTS)) + "...";
  }

  /**
   * At most {@value #MAX_ECHO_CODE_POINTS} code points of the text, the window that holds the
   * position of the error, with an ellipsis for each cut end.
   */
  private static String echo(String text, JsonProcessingException e) {
    final int total = text.codePointCount(0, text.length());
    if (total <= MAX_ECHO_CODE_POINTS) {
      return text;
    }
    final var location = e.getLocation();
    final long offset = location == null ? 0 : location.getCharOffset();
    final int errorChar = (int) Math.max(0, Math.min(offset, text.length()));
    final int errorCodePoint = text.codePointCount(0, errorChar);
    final int start =
        Math.max(
            0, Math.min(errorCodePoint - MAX_ECHO_CODE_POINTS / 2, total - MAX_ECHO_CODE_POINTS));
    final int end = start + MAX_ECHO_CODE_POINTS;
    return (start > 0 ? "..." : "")
        + text.substring(text.offsetByCodePoints(0, start), text.offsetByCodePoints(0, end))
        + (end < total ? "..." : "");
  }
}
