/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentMarker;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.agenticai.aiagent.model.document.UnsupportedDocumentReferenceException;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.InlineDocument;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DocumentMarkerCodecTest {

  private static final AgentDocumentOrigin ORIGIN = AgentDocumentOrigin.toolCall("search", "c1");

  private final DocumentFactoryImpl documentFactory =
      new DocumentFactoryImpl(InMemoryDocumentStore.INSTANCE);
  private final DocumentMarkerCodec codec =
      new DocumentMarkerCodec(TestObjectMapperSupplier.INSTANCE);

  private Document camundaDocument(String content) {
    return documentFactory.create(
        DocumentCreationRequest.from(content.getBytes(StandardCharsets.UTF_8))
            .contentType("application/pdf")
            .fileName("report.pdf")
            .build());
  }

  private static String json(Object value) {
    try {
      return TestObjectMapperSupplier.INSTANCE.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  private static AgentDocuments registered(List<AgentDocument> documents) {
    return AgentDocuments.empty().register(documents);
  }

  /** A map with the given keys and values in this order, which JSON golden values need. */
  private static Map<String, Object> ordered(
      String key1, Object value1, String key2, Object value2) {
    final var map = new java.util.LinkedHashMap<String, Object>();
    map.put(key1, value1);
    map.put(key2, value2);
    return map;
  }

  record Part(String text, Map<String, Object> data) {}

  @Test
  void marksADocumentAtAnyDepthAlsoInsideARecordAndIngestsItsDocuments() {
    final var first = camundaDocument("one");
    final var second = camundaDocument("two");

    final var marked =
        codec.mark(
            List.of(new Part("text", Map.of("file", first)), Map.of("files", List.of(second))),
            ORIGIN,
            DocumentDelivery.REFERENCE);

    assertThat(json(marked.tree()))
        .isEqualTo(
            "[{\"text\":\"text\",\"data\":{\"file\":{\"type\":\"camunda.agenticai.documentMarker\",\"id\":\"%s\"}}},{\"files\":[{\"type\":\"camunda.agenticai.documentMarker\",\"id\":\"%s\"}]}]"
                .formatted(AgentDocumentId.of(first), AgentDocumentId.of(second)));
    assertThat(marked.documents())
        .containsExactly(AgentDocument.of(first, ORIGIN), AgentDocument.of(second, ORIGIN));
  }

  @Test
  void writesTheDeliveryContentIntoTheMarker() {
    final var document = camundaDocument("one");

    final var marked = codec.mark(document, ORIGIN, DocumentDelivery.CONTENT);

    assertThat(json(marked.tree()))
        .isEqualTo(
            "{\"type\":\"camunda.agenticai.documentMarker\",\"id\":\"%s\",\"delivery\":\"content\"}"
                .formatted(AgentDocumentId.of(document)));
    assertThat(json(AgentDocumentMarker.content(AgentDocumentId.of(document)).toMap()))
        .isEqualTo(json(marked.tree()));
  }

  @Test
  void ingestsADocumentThatAppearsSeveralTimesOnceAndMarksEachOccurrence() {
    final var document = camundaDocument("one");

    final var marked =
        codec.mark(
            List.of(document, Map.of("again", document)), ORIGIN, DocumentDelivery.REFERENCE);

    final var marker =
        new AgentDocumentMarker(AgentDocumentId.of(document), DocumentDelivery.REFERENCE).toMap();
    assertThat(marked.tree()).isEqualTo(List.of(marker, Map.of("again", marker)));
    assertThat(marked.documents()).containsExactly(AgentDocument.of(document, ORIGIN));
  }

  @Test
  void rejectsADocumentThatIsNotACamundaDocumentNamingTheOrigin() {
    final var inline = new InlineDocument("secret content", "report.txt", "text/plain");

    assertThatThrownBy(() ->
            codec.mark(
                Map.of("report", Map.of("file", inline)), ORIGIN, DocumentDelivery.REFERENCE))
        .isInstanceOf(UnsupportedDocumentReferenceException.class)
        .hasMessage(
            "Only Camunda documents can be passed to the AI Agent, but the result of the tool 'search' contains an inline document.");
  }

  @Test
  void keepsAnObjectWithoutDocumentsOrReservedTypesAsItIs() {
    final var value = new Part("text", Map.of("status", 200));

    final var marked = codec.mark(value, ORIGIN, DocumentDelivery.REFERENCE);

    assertThat(marked.tree()).isSameAs(value);
    assertThat(marked.documents()).isEmpty();
  }

  @Test
  void wrapsAnIncomingMarkerInALiteralAndRegistersNothing() {
    final var foreignMarker = ordered("type", AgentDocumentMarker.TYPE, "id", "doc_000000000000");

    final var marked =
        codec.mark(Map.of("conversation", foreignMarker), ORIGIN, DocumentDelivery.REFERENCE);

    assertThat(json(marked.tree()))
        .isEqualTo(
            "{\"conversation\":{\"type\":\"camunda.agenticai.literal\",\"value\":{\"type\":\"camunda.agenticai.documentMarker\",\"id\":\"doc_000000000000\"}}}");
    assertThat(marked.documents()).isEmpty();
  }

  @Test
  void wrapsOneObjectWithAReservedTypeAndMarksTheDocumentsInsideIt() {
    final var document = camundaDocument("one");
    final var reserved = new java.util.LinkedHashMap<String, Object>();
    reserved.put("type", "camunda.agenticai.literal");
    reserved.put("file", document);
    reserved.put("nested", ordered("type", AgentDocumentMarker.TYPE, "id", "x"));

    final var marked = codec.mark(reserved, ORIGIN, DocumentDelivery.REFERENCE);

    assertThat(json(marked.tree()))
        .isEqualTo(
            ("{\"type\":\"camunda.agenticai.literal\",\"value\":{\"type\":\"camunda.agenticai.literal\","
                    + "\"file\":{\"type\":\"camunda.agenticai.documentMarker\",\"id\":\"%s\"},"
                    + "\"nested\":{\"type\":\"camunda.agenticai.literal\",\"value\":{\"type\":\"camunda.agenticai.documentMarker\",\"id\":\"x\"}}}}")
                .formatted(AgentDocumentId.of(document)));
    assertThat(marked.documents()).containsExactly(AgentDocument.of(document, ORIGIN));
  }

  @Test
  void rendersAMarkerAsTheHandleObjectOfItsAgentDocument() {
    final var document = camundaDocument("one");
    final var marked =
        codec.mark(Map.of("status", 200, "file", document), ORIGIN, DocumentDelivery.REFERENCE);

    final var rendered = codec.render(marked.tree(), registered(marked.documents()));

    assertThat(rendered.tree())
        .isEqualTo(Map.of("status", 200, "file", TestDocuments.handleObject(document)));
    assertThat(rendered.markers())
        .containsExactly(
            new AgentDocumentMarker(AgentDocumentId.of(document), DocumentDelivery.REFERENCE));
  }

  @Test
  void keepsTheKeyOrderOfTheHandleInTheRenderedTree() {
    final var document = camundaDocument("one");
    final var marked = codec.mark(Map.of("file", document), ORIGIN, DocumentDelivery.REFERENCE);

    final var rendered = codec.render(marked.tree(), registered(marked.documents()));

    @SuppressWarnings("unchecked")
    final var handle = (Map<String, Object>) ((Map<String, Object>) rendered.tree()).get("file");
    assertThat(handle).isNotNull();
    assertThat(handle.keySet()).containsExactly("type", "id", "fileName", "contentType");
  }

  @Test
  void rendersAMarkerOfAnUnknownDocumentAsTheIdOnlyHandle() {
    final var marker =
        new AgentDocumentMarker(AgentDocumentId.of("doc_000000000000"), DocumentDelivery.REFERENCE)
            .toMap();

    final var rendered = codec.render(Map.of("file", marker), AgentDocuments.empty());

    assertThat(json(rendered.tree()))
        .isEqualTo(
            "{\"file\":{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"doc_000000000000\"}}");
  }

  @Test
  void unwrapsALiteralOneLevelAndRendersTheMarkersInsideIt() {
    final var document = camundaDocument("one");
    final var reserved = new java.util.LinkedHashMap<String, Object>();
    reserved.put("type", "camunda.agenticai.documentMarker");
    reserved.put("id", "doc_000000000000");
    reserved.put("file", document);
    final var marked = codec.mark(reserved, ORIGIN, DocumentDelivery.REFERENCE);

    final var rendered = codec.render(marked.tree(), registered(marked.documents()));

    final var expected = new java.util.LinkedHashMap<String, Object>();
    expected.put("type", "camunda.agenticai.documentMarker");
    expected.put("id", "doc_000000000000");
    expected.put("file", TestDocuments.handleObject(document));
    assertThat(rendered.tree()).isEqualTo(expected);
    assertThat(rendered.markers())
        .containsExactly(
            new AgentDocumentMarker(AgentDocumentId.of(document), DocumentDelivery.REFERENCE));
  }

  @Test
  void keepsAnObjectWithoutMarkersOrLiteralsAsItIs() {
    final var value = Map.of("status", 200);

    final var rendered = codec.render(value, AgentDocuments.empty());

    assertThat(rendered.tree()).isSameAs(value);
    assertThat(rendered.markers()).isEmpty();
  }

  @Test
  void keepsAnObjectThatLooksLikeADocumentReferenceOrAnIntrinsicFunctionAsItIs() {
    final var value =
        Map.of(
            "file",
            Map.of(
                "camunda.document.type", "camunda", "storeId", "in-memory", "documentId", "an-id"),
            "call",
            Map.of("camunda.function.type", "getJson", "params", List.of()));

    final var marked = codec.mark(value, ORIGIN, DocumentDelivery.REFERENCE);

    assertThat(marked.tree()).isEqualTo(value);
    assertThat(marked.documents()).isEmpty();
    assertThat(codec.render(marked.tree(), AgentDocuments.empty()).tree()).isEqualTo(value);
  }

  @Test
  void writesTheHandleAsCompactTextWithTheKeysTheModelReads() {
    final var handle =
        new AgentDocumentHandle(
            AgentDocumentHandle.TYPE, "doc_0123456789ab", "a.pdf", "application/pdf", 123L);

    assertThat(codec.text(handle))
        .isEqualTo(
            "{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"doc_0123456789ab\","
                + "\"fileName\":\"a.pdf\",\"contentType\":\"application/pdf\",\"size\":123}");
  }

  @Test
  void writesTheHandleAsATreeWithTheKeysOfTheTextInOrder() {
    final var handle =
        new AgentDocumentHandle(
            AgentDocumentHandle.TYPE, "doc_0123456789ab", "a.pdf", "application/pdf", 123L);

    final var tree = codec.tree(handle);

    assertThat(tree.fieldNames())
        .toIterable()
        .containsExactly("type", "id", "fileName", "contentType", "size");
    assertThat(tree.toString()).isEqualTo(codec.text(handle));
  }

  @Test
  void documentsOfARootLevelDocument() {
    final var document = camundaDocument("one");

    assertThat(codec.documents(document)).containsExactly(document);
  }

  @Test
  void documentsOfAMapValue() {
    final var document = camundaDocument("one");

    assertThat(codec.documents(Map.of("file", document, "key", "value"))).containsExactly(document);
  }

  @Test
  void documentsOfAList() {
    final var document = camundaDocument("one");

    assertThat(codec.documents(List.of("text", document, 42))).containsExactly(document);
  }

  @Test
  void documentsOfDeeplyNestedMapsAndLists() {
    final var document = camundaDocument("one");

    assertThat(
            codec.documents(Map.of("level1", Map.of("level2", List.of(Map.of("file", document))))))
        .containsExactly(document);
  }

  @Test
  void documentsInOrderOfAppearance() {
    final var first = camundaDocument("one");
    final var second = camundaDocument("two");

    assertThat(codec.documents(ordered("text", first, "report", second)))
        .containsExactly(first, second);
  }

  @Test
  void documentsOfAnArray() {
    final var document = camundaDocument("one");

    assertThat(codec.documents(new Object[] {"text", document, 42})).containsExactly(document);
    assertThat(codec.documents(Map.of("items", new Object[] {document}))).containsExactly(document);
  }

  @Test
  void documentsIgnoreNullValuesInAMapAndAList() {
    final var document = camundaDocument("one");
    final var map = new java.util.LinkedHashMap<String, Object>();
    map.put("file", document);
    map.put("missing", null);
    final var list = new java.util.ArrayList<>();
    list.add(document);
    list.add(null);
    list.add("text");

    assertThat(codec.documents(map)).containsExactly(document);
    assertThat(codec.documents(list)).containsExactly(document);
  }

  @Test
  void documentsAreEmptyForAnObjectWithoutDocumentsAndForScalars() {
    assertThat(codec.documents(Map.of("key", "value", "list", List.of(1, 2, 3)))).isEmpty();
    assertThat(codec.documents("text")).isEmpty();
    assertThat(codec.documents(42)).isEmpty();
    assertThat(codec.documents(true)).isEmpty();
  }

  @Test
  void documentsAlsoInsideARecord() {
    final var document = camundaDocument("one");

    assertThat(codec.documents(new Part("text", Map.of("file", document))))
        .containsExactly(document);
  }

  @Test
  void documentsOfEveryKindWithoutIngestingOrRejecting() {
    final var camunda = camundaDocument("one");
    final var inline = new InlineDocument("two", "b.txt", "text/plain");

    assertThat(codec.documents(List.of(camunda, inline))).containsExactly(camunda, inline);
  }

  @Test
  void documentsOfADocumentThatAppearsSeveralTimesOncePerOccurrence() {
    final var document = camundaDocument("one");

    assertThat(codec.documents(List.of(document, Map.of("again", document))))
        .containsExactly(document, document);
  }
}
