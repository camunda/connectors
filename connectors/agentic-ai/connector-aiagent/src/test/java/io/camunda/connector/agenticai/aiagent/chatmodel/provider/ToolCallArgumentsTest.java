/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ToolCallArgumentsTest {

  private final ObjectMapper objectMapper = TestObjectMapperSupplier.INSTANCE;

  @ParameterizedTest
  @ValueSource(strings = {"", "  ", "null"})
  void blankTextAndJsonNullGiveEmptyArgumentsWithoutAMarker(String text) {
    final var call = ToolCallArguments.toolCall(objectMapper, "acme", "id_1", "lookup", text);

    assertThat(call.arguments()).isEmpty();
    assertThat(call.invalidJsonArguments()).isNull();
  }

  @Test
  void aJsonObjectGivesTheArgumentsAndKeepsNullValues() {
    final var call =
        ToolCallArguments.toolCall(
            objectMapper, "acme", "id_1", "lookup", "{\"q\": \"a\", \"n\": null}");

    final var expected = new LinkedHashMap<String, Object>();
    expected.put("q", "a");
    expected.put("n", null);
    assertThat(call.arguments()).isEqualTo(expected);
    assertThat(call.invalidJsonArguments()).isNull();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"{\"q\": \"a", "[1]", "[{\"q\":\"a\"}]", "{\"q\":\"a\"} x", "{\"a\":1}{\"a\":2}"})
  void anyOtherTextGivesAMarkedCallWithTheRawTextUnderTheProvider(String text) {
    final var call = ToolCallArguments.toolCall(objectMapper, "acme", "id_1", "lookup", text);

    assertThat(call.arguments()).isEmpty();
    assertThat(call.invalidJsonArguments()).isNotNull().extracting("text").isEqualTo(text);
    assertThat(call.unparsedArguments("acme")).contains(text);
    assertThat(call.unparsedArguments("other")).isEmpty();
  }

  @Test
  void theGivenMetadataIsKeptOnObjectAndOnMarkedCalls() {
    final Map<String, Object> metadata = Map.of("acme", Map.of("type", "server"));

    final var valid =
        ToolCallArguments.toolCall(objectMapper, "acme", "id_1", "lookup", "{}", metadata);
    final var invalid =
        ToolCallArguments.toolCall(objectMapper, "acme", "id_1", "lookup", "[1]", metadata);

    assertThat(valid.metadata()).isEqualTo(metadata);
    assertThat(invalid.metadata())
        .isEqualTo(
            Map.of("acme", Map.of("type", "server", ToolCall.METADATA_INVALID_ARGUMENTS, "[1]")));
  }
}
