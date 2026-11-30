/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.message.content;

import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AgentDocumentContentTest {

  @Test
  void theBlockOfADocumentHoldsItsIdAndTheDeliveryReference() {
    final var doc = TestDocuments.createDocument("{\"a\":1}", "data.json");

    assertThat(AgentDocumentContent.of(AgentDocumentId.of(doc)))
        .isEqualTo(
            new AgentDocumentContent(AgentDocumentId.of(doc), DocumentDelivery.REFERENCE, null));
  }

  @Test
  void withDeliveryReturnsACopyWithTheDeliveryAndEverythingElseUnchanged() {
    final var reference =
        new AgentDocumentContent(
            AgentDocumentId.of("doc-1"), DocumentDelivery.REFERENCE, Map.of("k", "v"));

    final var withContent = reference.withDelivery(DocumentDelivery.CONTENT);

    assertThat(withContent)
        .isEqualTo(
            new AgentDocumentContent(
                AgentDocumentId.of("doc-1"), DocumentDelivery.CONTENT, Map.of("k", "v")));
    assertThat(reference.delivery()).isEqualTo(DocumentDelivery.REFERENCE);
    assertThat(withContent.withDelivery(DocumentDelivery.REFERENCE)).isEqualTo(reference);
  }

  @Test
  void rejectsAMissingId() {
    assertThatThrownBy(
            () -> new AgentDocumentContent(castToNonNull(null), DocumentDelivery.REFERENCE, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void roundTripsThroughContentInterfaceTypeWithTypeDiscriminator() throws Exception {
    final var objectMapper = new ObjectMapper();
    final Content reference =
        new AgentDocumentContent(
            AgentDocumentId.of("doc-1"), DocumentDelivery.CONTENT, Map.of("k", "v"));

    final var serialized = objectMapper.writeValueAsString(reference);

    assertThat(serialized)
        .isEqualTo(
            "{\"type\":\"agent_document\",\"id\":\"doc-1\",\"delivery\":\"content\",\"metadata\":{\"k\":\"v\"}}");
    assertThat(objectMapper.readValue(serialized, Content.class)).isEqualTo(reference);
  }

  @Test
  void serializesWithoutAbsentAttributesAndReadsAMissingDeliveryAsReference() throws Exception {
    final var objectMapper = new ObjectMapper();
    final var reference =
        new AgentDocumentContent(AgentDocumentId.of("doc-1"), DocumentDelivery.REFERENCE, null);

    final var serialized = objectMapper.writeValueAsString(reference);

    assertThat(serialized)
        .isEqualTo("{\"type\":\"agent_document\",\"id\":\"doc-1\",\"delivery\":\"reference\"}");
    assertThat(
            objectMapper.readValue("{\"type\":\"agent_document\",\"id\":\"doc-1\"}", Content.class))
        .isEqualTo(reference);
  }

  @Test
  void ofTheIdIsDeliveredAsReference() {
    assertThat(AgentDocumentContent.of(AgentDocumentId.of("doc-1")))
        .isEqualTo(
            new AgentDocumentContent(
                AgentDocumentId.of("doc-1"), DocumentDelivery.REFERENCE, null));
  }
}
