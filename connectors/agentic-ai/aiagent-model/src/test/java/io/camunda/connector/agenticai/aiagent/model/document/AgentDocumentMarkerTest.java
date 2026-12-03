/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.document;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class AgentDocumentMarkerTest {

  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
  private static final AgentDocumentId ID = AgentDocumentId.of("doc_0123456789ab");

  @Test
  void writesAMarkerWithTheDeliveryReferenceWithoutADelivery() throws Exception {
    assertThat(
            OBJECT_MAPPER.writeValueAsString(
                new AgentDocumentMarker(ID, DocumentDelivery.REFERENCE).toMap()))
        .isEqualTo("{\"type\":\"camunda.agenticai.documentMarker\",\"id\":\"doc_0123456789ab\"}");
  }

  @Test
  void writesAMarkerWithTheDeliveryContentWithTheDeliveryLast() throws Exception {
    assertThat(
            OBJECT_MAPPER.writeValueAsString(
                new AgentDocumentMarker(ID, DocumentDelivery.CONTENT).toMap()))
        .isEqualTo(
            "{\"type\":\"camunda.agenticai.documentMarker\",\"id\":\"doc_0123456789ab\",\"delivery\":\"content\"}");
  }

  @Test
  void theContentMarkerOfADocumentHasTheDeliveryContent() {
    assertThat(AgentDocumentMarker.content(ID))
        .isEqualTo(new AgentDocumentMarker(ID, DocumentDelivery.CONTENT));
  }

  @ParameterizedTest
  @EnumSource(DocumentDelivery.class)
  void readsAMarkerBackFromItsStoredJson(DocumentDelivery delivery) throws Exception {
    final var marker = new AgentDocumentMarker(ID, delivery);
    final var stored =
        OBJECT_MAPPER.readValue(OBJECT_MAPPER.writeValueAsString(marker.toMap()), Map.class);

    assertThat(AgentDocumentMarker.from(stored)).contains(marker);
  }

  @ParameterizedTest
  @MethodSource("valuesThatAreNoMarker")
  void readsNoMarkerFromAValueThatIsNoMarker(@Nullable Object value) {
    assertThat(AgentDocumentMarker.from(value)).isEmpty();
  }

  static Stream<@Nullable Object> valuesThatAreNoMarker() {
    return Stream.of(
        "text",
        null,
        Map.of("type", "camunda.agenticai.documentHandle", "id", "doc_1"),
        Map.of("type", AgentDocumentMarker.TYPE),
        Map.of("type", AgentDocumentMarker.TYPE, "id", " "),
        Map.of("type", AgentDocumentMarker.TYPE, "id", 7));
  }
}
