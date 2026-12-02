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
import java.util.LinkedHashMap;
import java.util.List;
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
                    "The arguments of this call were not valid JSON and were discarded. The tool"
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
                    "The arguments of this call were not valid JSON and were discarded. The tool"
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
  void theEchoOfTheSentTextHasAtMost200Characters() {
    final var sent = "{\"text\": \"" + "x".repeat(300);

    final var call = ToolCallArguments.toolCall("c1", "tag", sent);

    assertThat(call.rejection())
        .contains("You sent: " + sent.substring(0, 200) + " (parser: ")
        .doesNotContain(sent.substring(0, 201));
  }

  @Test
  void theEchoKeepsACharacterOutsideTheBasicPlaneWhole() {
    final var sent = "x".repeat(199) + "😀" + "x";

    final var call = ToolCallArguments.toolCall("c1", "tag", sent);

    assertThat(call.rejection()).contains("You sent: " + "x".repeat(199) + "😀 (parser: ");
  }

  private static ToolCallBuilder call() {
    return ToolCall.builder().id("c1").name("tag");
  }
}
