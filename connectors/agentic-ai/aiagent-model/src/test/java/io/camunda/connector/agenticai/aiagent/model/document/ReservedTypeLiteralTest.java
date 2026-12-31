/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ReservedTypeLiteralTest {

  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

  @Test
  void writesTheTypeAndTheWrappedObject() throws Exception {
    final var wrapped = Map.of("type", AgentDocumentMarker.TYPE);

    assertThat(OBJECT_MAPPER.writeValueAsString(new ReservedTypeLiteral(wrapped).toMap()))
        .isEqualTo(
            "{\"type\":\"camunda.agenticai.literal\",\"value\":{\"type\":\"camunda.agenticai.documentMarker\"}}");
  }

  @ParameterizedTest
  @MethodSource("reservedAndNotReservedObjects")
  void reservesTheTypesOfAMarkerAndOfALiteralOnly(Map<String, Object> object, boolean reserved) {
    assertThat(ReservedTypeLiteral.isReserved(object)).isEqualTo(reserved);
  }

  static Stream<Arguments> reservedAndNotReservedObjects() {
    return Stream.of(
        arguments(Map.of("type", AgentDocumentMarker.TYPE), true),
        arguments(Map.of("type", ReservedTypeLiteral.TYPE), true),
        arguments(Map.of("type", AgentDocumentHandle.TYPE), false),
        arguments(Map.of("kind", AgentDocumentMarker.TYPE), false));
  }

  @Test
  void readsALiteralBackFromItsStoredJson() throws Exception {
    final var literal = new ReservedTypeLiteral(Map.of("type", ReservedTypeLiteral.TYPE));
    final var stored =
        OBJECT_MAPPER.readValue(OBJECT_MAPPER.writeValueAsString(literal.toMap()), Map.class);

    assertThat(ReservedTypeLiteral.from(stored)).contains(literal);
    assertThat(ReservedTypeLiteral.from(Map.of("type", ReservedTypeLiteral.TYPE, "value", "x")))
        .isEmpty();
  }
}
