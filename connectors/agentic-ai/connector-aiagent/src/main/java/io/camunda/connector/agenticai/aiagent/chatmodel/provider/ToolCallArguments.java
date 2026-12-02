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
   * ToolCall#rejection()} that tells the model the first 200 characters of the text and the parser
   * message. Numbers are {@link Integer}, {@link Long}, {@link java.math.BigInteger} or {@link
   * Double}.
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
        id, name, argumentsJson, DECIMAL_ARGUMENTS_READER, ToolCallArguments::withDecimalNumbers);
  }

  private static ToolCall toolCall(
      String id,
      String name,
      String argumentsJson,
      ObjectReader reader,
      UnaryOperator<@Nullable Map<String, Object>> numbers) {
    final var call = ToolCall.builder().id(id).name(name);
    try {
      final @Nullable Map<String, Object> arguments = reader.readValue(argumentsJson);
      return call.arguments(numbers.apply(arguments)).build();
    } catch (JsonProcessingException e) {
      return call.rejection(rejection(argumentsJson, e)).build();
    }
  }

  @SuppressWarnings("unchecked")
  private static @Nullable Map<String, Object> withDecimalNumbers(
      @Nullable Map<String, Object> arguments) {
    return (Map<String, Object>) withDecimalNumbers((Object) arguments);
  }

  private static @Nullable Object withDecimalNumbers(@Nullable Object value) {
    return switch (value) {
      case BigDecimal decimal -> decimal;
      case Number number -> new BigDecimal(number.toString());
      case Map<?, ?> map -> {
        final Map<Object, Object> result = new LinkedHashMap<>();
        map.forEach((key, nested) -> result.put(key, withDecimalNumbers(nested)));
        yield result;
      }
      case List<?> list -> list.stream().map(ToolCallArguments::withDecimalNumbers).toList();
      case null, default -> value;
    };
  }

  private static String rejection(String argumentsJson, JsonProcessingException e) {
    return ("The arguments of this call were not a JSON object and were discarded. The tool did not"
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
