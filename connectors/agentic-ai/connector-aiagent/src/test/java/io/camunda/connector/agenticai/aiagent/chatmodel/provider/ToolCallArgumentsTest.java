/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallBuilder;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ToolCallArgumentsTest {

  @Test
  void validArgumentsAreParsed() {
    final var call =
        ToolCallArguments.toolCall("c1", "tag", "{\"tags\": [\"a\", \"b\"], \"note\": null}");

    final var arguments = new LinkedHashMap<String, Object>();
    arguments.put("tags", List.of("a", "b"));
    arguments.put("note", null);
    assertThat(call)
        .isEqualTo(ToolCall.builder().id("c1").name("tag").arguments(arguments).build());
  }

  @Test
  void numbersAreReadAsIntegerLongAndDouble() {
    final var call =
        ToolCallArguments.toolCall("c1", "tag", "{\"i\":1,\"l\":12345678901,\"d\":1.5}");

    assertThat(call.arguments())
        .containsEntry("i", 1)
        .containsEntry("l", 12345678901L)
        .containsEntry("d", 1.5);
  }

  @Test
  void decimalNumbersKeepTheExactValueOfEveryNumber() {
    final var call =
        ToolCallArguments.toolCallWithDecimalNumbers(
            "c1",
            "tag",
            "{\"a\":0.12345678901234567890123,\"i\":3,\"big\":123456789012345678901234567890,"
                + "\"e\":1e3,\"nested\":{\"list\":[1,2.50,\"x\"]}}");

    assertThat(call.arguments())
        .containsEntry("a", new BigDecimal("0.12345678901234567890123"))
        .containsEntry("i", new BigDecimal("3"))
        .containsEntry("big", new BigDecimal("123456789012345678901234567890"))
        .containsEntry("e", new BigDecimal("1e3"))
        .containsEntry(
            "nested", Map.of("list", List.of(new BigDecimal("1"), new BigDecimal("2.50"), "x")));
  }

  @Test
  void decimalNumbersKeepNullValuesInObjectsAndArrays() {
    final var call =
        ToolCallArguments.toolCallWithDecimalNumbers(
            "c1", "tag", "{\"n\":null,\"nested\":{\"x\":null,\"i\":1},\"list\":[null,2]}");

    final var nested = new LinkedHashMap<String, Object>();
    nested.put("x", null);
    nested.put("i", new BigDecimal("1"));
    assertThat(call.arguments())
        .containsEntry("n", null)
        .containsEntry("nested", nested)
        .containsEntry("list", Arrays.asList(null, new BigDecimal("2")));
  }

  @Test
  void decimalNumbersStillRejectArgumentsThatAreNotOneJsonObject() {
    final var call = ToolCallArguments.toolCallWithDecimalNumbers("c1", "tag", "[1]");

    assertThat(call.arguments()).isEmpty();
    assertThat(call.rejection()).contains("You sent: [1] (parser: ");
  }

  @Test
  void decimalNumbersGiveNoArgumentsForTheJsonValueNull() {
    final var call = ToolCallArguments.toolCallWithDecimalNumbers("c1", "tag", "null");

    assertThat(call).isEqualTo(call().build());
  }

  @Test
  void theJsonValueNullIsNoArguments() {
    final var call = ToolCallArguments.toolCall("c1", "tag", "null");

    assertThat(call).isEqualTo(call().build());
  }

  @Test
  void emptyArgumentsAreRejected() {
    final var call = ToolCallArguments.toolCall("c1", "tag", "");

    assertThat(call)
        .isEqualTo(
            call()
                .rejection(
                    "The arguments of this call were not a JSON object and were discarded. The tool"
                        + " did not run. You sent:  (parser: No content to map due to end-of-input"
                        + " (line: 1)). Call the tool again with the complete JSON object of its"
                        + " arguments.")
                .build());
  }

  @Test
  void blankArgumentsAreRejected() {
    final var call = ToolCallArguments.toolCall("c1", "tag", "  ");

    assertThat(call.arguments()).isEmpty();
    assertThat(call.rejection()).contains("You sent:    (parser: ");
  }

  @Test
  void argumentsThatAreNotValidJsonAreDiscardedAndTheCallIsRejected() {
    final var call = ToolCallArguments.toolCall("c1", "tag", "{\"tags\": [\"a\"");

    assertThat(call)
        .isEqualTo(
            call()
                .rejection(
                    "The arguments of this call were not a JSON object and were discarded. The tool"
                        + " did not run. You sent: {\"tags\": [\"a\" (parser: Unexpected"
                        + " end-of-input: expected close marker for Array (start marker at [Source:"
                        + " REDACTED (`StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION` disabled);"
                        + " line: 1, column: 10]) (line: 1, column: 14)). Call the tool again with"
                        + " the complete JSON object of its arguments.")
                .build());
  }

  @Test
  void argumentsThatAreNotAJsonObjectAreRejected() {
    final var call = ToolCallArguments.toolCall("c1", "tag", "[\"a\"]");

    assertThat(call.arguments()).isEmpty();
    assertThat(call.rejection()).contains("You sent: [\"a\"] (parser: Cannot deserialize");
  }

  @Test
  void anArrayWithOneObjectIsNotUnwrapped() {
    final var call = ToolCallArguments.toolCall("c1", "tag", "[{\"a\":1}]");

    assertThat(call.arguments()).isEmpty();
    assertThat(call.rejection()).contains("You sent: [{\"a\":1}] (parser: Cannot deserialize");
  }

  @Test
  void anArrayWithOneNullIsRejected() {
    final var call = ToolCallArguments.toolCall("c1", "tag", "[null]");

    assertThat(call.arguments()).isEmpty();
    assertThat(call.rejection()).contains("You sent: [null] (parser: Cannot deserialize");
  }

  @Test
  void textAfterTheJsonObjectIsRejected() {
    final var call = ToolCallArguments.toolCall("c1", "tag", "{\"a\":1}junk");

    assertThat(call.arguments()).isEmpty();
    assertThat(call.rejection()).contains("You sent: {\"a\":1}junk (parser: ");
  }

  @Test
  void aSecondJsonObjectAfterTheFirstIsRejected() {
    final var call = ToolCallArguments.toolCall("c1", "tag", "{\"a\":1}{\"b\":2}");

    assertThat(call.arguments()).isEmpty();
    assertThat(call.rejection()).contains("You sent: {\"a\":1}{\"b\":2} (parser: ");
  }

  @Test
  void theRejectionOfALongJsonStringIsBounded() {
    final var sent = "\"" + "x".repeat(5000) + "\"";

    final var call = ToolCallArguments.toolCall("c1", "tag", sent);

    assertThat(call.arguments()).isEmpty();
    assertThat(call.rejection()).hasSizeLessThan(1000).contains("You sent: \"xxx");
  }

  @Test
  void theEchoOfALongTextWithAnEarlyErrorIsItsHead() {
    final var sent = "{\"a\": oops" + "x".repeat(300);

    final var call = ToolCallArguments.toolCall("c1", "tag", sent);

    assertThat(echoOf(call)).isEqualTo(sent.substring(0, 200) + "...");
  }

  @Test
  void theEchoOfALongTextIsTheWindowAroundTheError() {
    final var sent = "{\"a\": \"" + "x".repeat(300) + "\" \"b\"" + "y".repeat(300);

    final var call = ToolCallArguments.toolCall("c1", "tag", sent);

    final int error = sent.indexOf("\"b\"");
    assertThat(echoOf(call))
        .isEqualTo("..." + sent.substring(error - 100, error + 100) + "...")
        .contains("\"b\"");
  }

  @Test
  void theEchoOfALongTextWithAnErrorAtTheEndIsItsTail() {
    final var sent = "{\"text\": \"" + "x".repeat(300);

    final var call = ToolCallArguments.toolCall("c1", "tag", sent);

    assertThat(echoOf(call)).isEqualTo("..." + sent.substring(sent.length() - 200));
  }

  @Test
  void theEchoOfAShortTextIsTheWholeText() {
    final var sent = "{\"a\": oops}";

    final var call = ToolCallArguments.toolCall("c1", "tag", sent);

    assertThat(echoOf(call)).isEqualTo(sent);
  }

  @Test
  void theEchoNeverSplitsACharacterOutsideTheBasicPlane() {
    final var sent = "{\"a\": oops" + "😀".repeat(300);

    final var call = ToolCallArguments.toolCall("c1", "tag", sent);

    assertThat(echoOf(call))
        .isEqualTo(sent.substring(0, sent.offsetByCodePoints(0, 200)) + "...")
        .doesNotContain("\uFFFD");
  }

  @Test
  void theEchoWindowStartsAtACodePointWhenTheErrorFollowsManyEmoji() {
    final var sent = "{\"a\": \"" + "😀".repeat(300) + "\" oops" + "😀".repeat(300);

    final var call = ToolCallArguments.toolCall("c1", "tag", sent);

    final var echo = echoOf(call);
    assertThat(echo).contains("oops").startsWith("...😀").endsWith("😀...");
    assertThat(echo.codePointCount(0, echo.length())).isEqualTo(206);
  }

  private static String echoOf(ToolCall call) {
    final var rejection = call.rejection();
    assertThat(rejection).isNotNull();
    final int from = rejection.indexOf("You sent: ") + "You sent: ".length();
    return rejection.substring(from, rejection.lastIndexOf(" (parser: "));
  }

  private static ToolCallBuilder call() {
    return ToolCall.builder().id("c1").name("tag");
  }
}
