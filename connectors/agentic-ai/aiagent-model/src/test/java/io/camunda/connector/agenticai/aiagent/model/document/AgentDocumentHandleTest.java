/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.model.message.MessageId;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentReference;
import io.camunda.connector.document.jackson.DocumentReferenceModel.CamundaDocumentMetadataModel;
import io.camunda.connector.document.jackson.DocumentReferenceModel.CamundaDocumentReferenceModel;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.ExternalDocument;
import io.camunda.connector.runtime.core.document.InlineDocument;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class AgentDocumentHandleTest {

  private static final String ID = "doc_0123456789ab";

  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

  private final DocumentFactoryImpl documentFactory =
      new DocumentFactoryImpl(InMemoryDocumentStore.INSTANCE);

  private static String json(AgentDocumentHandle handle) {
    try {
      return OBJECT_MAPPER.writeValueAsString(handle);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  @Test
  void writesAllFieldsInKeyOrderWithTheSizeAsANumber() throws Exception {
    final var handle =
        new AgentDocumentHandle(AgentDocumentHandle.TYPE, ID, "a.pdf", "application/pdf", 123L);

    assertThat(json(handle))
        .isEqualTo(
            "{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"doc_0123456789ab\","
                + "\"fileName\":\"a.pdf\",\"contentType\":\"application/pdf\",\"size\":123}");
  }

  @Test
  void writesTheIdOnly() throws Exception {
    assertThat(json(AgentDocumentHandle.of(AgentDocumentId.of(ID))))
        .isEqualTo("{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"doc_0123456789ab\"}");
  }

  @Test
  void escapesTheFileName() throws Exception {
    final var handle =
        new AgentDocumentHandle(AgentDocumentHandle.TYPE, ID, "a \"b\" <c> \\ ä.txt", null, null);

    assertThat(json(handle))
        .isEqualTo(
            "{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"doc_0123456789ab\","
                + "\"fileName\":\"a \\\"b\\\" <c> \\\\ ä.txt\"}");
  }

  @Test
  void omitsBlankValuesAndKeepsASizeOfZero() throws Exception {
    final var handle = new AgentDocumentHandle(AgentDocumentHandle.TYPE, ID, " ", "", 0L);

    assertThat(json(handle))
        .isEqualTo(
            "{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"doc_0123456789ab\",\"size\":0}");
  }

  @Test
  void readsTheDescriptorsOfAKnownDocumentWithoutItsContent() throws Exception {
    final var document =
        new AgentDocument(
            AgentDocumentId.of(ID),
            AgentDocumentOrigin.userMessage(MessageId.of("0190a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a2b")),
            new CamundaDocumentReferenceModel(
                "store",
                "doc-1",
                "hash",
                new CamundaDocumentMetadataModel(
                    "text/plain", null, null, "a.txt", null, null, null)));

    assertThat(json(AgentDocumentHandle.of(document)))
        .isEqualTo(
            "{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"doc_0123456789ab\","
                + "\"fileName\":\"a.txt\",\"contentType\":\"text/plain\"}");
  }

  @Test
  void aDocumentThatIsNotACamundaDocumentHasNoHandle() {
    final var documents =
        List.<Document>of(
            new ExternalDocument("https://example.com/a.pdf", "a.pdf", u -> null),
            new InlineDocument("{\"a\":1}", "data.json", "application/json"));

    for (final var document : documents) {
      assertThatThrownBy(() -> AgentDocumentHandle.of(document))
          .isInstanceOf(UnsupportedDocumentReferenceException.class);
    }
  }

  @Test
  void rejectsAnotherType() {
    assertThatThrownBy(() -> new AgentDocumentHandle("other", ID, null, null, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theDocumentSchemaIsTheObjectSchemaOfAHandleWithTheDescription() throws Exception {
    final var schema = AgentDocumentHandle.schema("The file");

    assertThat(schema).isEqualTo(expectedSchema("The file"));
    // the order of the keys is part of the schema: it is stored with the tool definition
    assertThat(OBJECT_MAPPER.writeValueAsString(schema))
        .isEqualTo(
            "{\"type\":\"object\",\"description\":\"The file\",\"properties\":{"
                + "\"type\":{\"type\":\"string\",\"enum\":[\"camunda.agenticai.documentHandle\"]},"
                + "\"id\":{\"type\":\"string\",\"description\":\"The id of the document.\"}},"
                + "\"required\":[\"type\",\"id\"]}");
  }

  @Test
  void theDocumentSchemaWithoutAUsableDescriptionHasNone() {
    final var schema = AgentDocumentHandle.schema(null);

    assertThat(schema).isEqualTo(expectedSchema(null));
    assertThat(List.copyOf(schema.keySet())).containsExactly("type", "properties", "required");
    assertThat(AgentDocumentHandle.schema("  ")).isEqualTo(expectedSchema(null));
  }

  @Test
  void theDocumentSchemaHasNoFormatAndNoAdditionalPropertiesRule() {
    assertThat(AgentDocumentHandle.schema("The file"))
        .doesNotContainKeys("format", "additionalProperties");
  }

  @Test
  void theIdOfAHandleObjectIgnoresItsOtherFields() {
    final var handle = new LinkedHashMap<String, Object>();
    handle.put("type", AgentDocumentHandle.TYPE);
    handle.put("id", ID);
    handle.put("fileName", "renamed.txt");
    handle.put("size", 1);
    handle.put("unknown", List.of(1, 2));

    assertThat(AgentDocumentHandle.idOf(handle)).contains(AgentDocumentId.of(ID));
  }

  @Test
  void theIdOfAStringThatHoldsAHandleObjectIsTheIdOfTheHandle() throws Exception {
    final var handle = Map.of("type", AgentDocumentHandle.TYPE, "id", ID);

    assertThat(AgentDocumentHandle.idOf(OBJECT_MAPPER.writeValueAsString(handle)))
        .contains(AgentDocumentId.of(ID));
    assertThat(AgentDocumentHandle.idOf("\n " + OBJECT_MAPPER.writeValueAsString(handle) + " \t"))
        .contains(AgentDocumentId.of(ID));
  }

  @Test
  void theIdOfAStringThatHoldsAHandleObjectWithAnIntrinsicFunctionFieldIsTheIdOfTheHandle() {
    final var text =
        "{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"doc_0123456789ab\","
            + "\"note\":{\"camunda.function.type\":\"base64\",\"params\":[\"x\"]}}";

    assertThat(AgentDocumentHandle.idOf(text)).contains(AgentDocumentId.of(ID));
  }

  @ParameterizedTest
  @MethodSource("valuesThatAreNoHandle")
  void aValueThatIsNoHandleHasNoId(@Nullable Object value) {
    assertThat(AgentDocumentHandle.idOf(value)).isEmpty();
  }

  static Stream<Arguments> valuesThatAreNoHandle() {
    final var handleText = "{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"" + ID + "\"}";
    return Stream.of(
        Arguments.of((Object) null),
        Arguments.of(Map.of("id", ID)),
        Arguments.of(Map.of("type", "other", "id", ID)),
        Arguments.of(Map.of("type", AgentDocumentHandle.TYPE, "id", " ")),
        Arguments.of(Map.of("type", AgentDocumentHandle.TYPE, "id", 7)),
        Arguments.of(Map.of("type", AgentDocumentHandle.TYPE)),
        Arguments.of(Map.of()),
        Arguments.of("  "),
        Arguments.of(ID),
        Arguments.of("nope"),
        Arguments.of("[" + handleText + "]"),
        Arguments.of("{\"id\":\"" + ID + "\"}"),
        Arguments.of("{\"type\":\"camunda.agenticai.documentHandle\",\"id\":7}"),
        Arguments.of("{not json"),
        Arguments.of(handleText + " and more"),
        Arguments.of(handleText + handleText),
        Arguments.of(42),
        Arguments.of(true),
        Arguments.of(List.of(Map.of("type", AgentDocumentHandle.TYPE, "id", ID))));
  }

  private static Map<String, Object> handleObject(String id) {
    return Map.of("type", AgentDocumentHandle.TYPE, "id", id);
  }

  private static String handleText(String id) {
    return "{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"" + id + "\"}";
  }

  @Test
  void theIdsInAValueAreTheIdsOfItsHandlesAtAnyDepthEachOnceInTheOrderOfTheirFirstHandle() {
    final var arguments = new LinkedHashMap<String, Object>();
    arguments.put("first", handleObject("doc_000000000001"));
    arguments.put(
        "nested",
        List.of(
            "plain text",
            Map.of("deeper", List.of(handleObject("doc_000000000002"))),
            handleObject("doc_000000000001")));
    arguments.put("textual", handleText("doc_000000000003"));
    arguments.put("number", 7);
    arguments.put("nothing", null);

    assertThat(AgentDocumentHandle.idsIn(arguments))
        .containsExactly(
            AgentDocumentId.of("doc_000000000001"),
            AgentDocumentId.of("doc_000000000002"),
            AgentDocumentId.of("doc_000000000003"));
  }

  @Test
  void theIdsInAStringThatHoldsJsonAreTheIdsOfTheHandlesInTheObject() {
    final var text =
        "{\"files\":[" + handleText("doc_000000000001") + "],\"note\":\"x\",\"n\":{\"k\":null}}";

    assertThat(AgentDocumentHandle.idsIn(text))
        .containsExactly(AgentDocumentId.of("doc_000000000001"));
    assertThat(AgentDocumentHandle.idsIn(Map.of("payload", text)))
        .containsExactly(AgentDocumentId.of("doc_000000000001"));
  }

  @Test
  void theWalkStopsAtAHandleAndDoesNotReadItsOtherFields() {
    final var handle = new LinkedHashMap<String, Object>(handleObject("doc_000000000001"));
    handle.put("inner", handleObject("doc_000000000002"));

    assertThat(AgentDocumentHandle.idsIn(List.of(handle)))
        .containsExactly(AgentDocumentId.of("doc_000000000001"));
  }

  @ParameterizedTest
  @MethodSource("valuesThatHoldNoHandle")
  void aValueThatHoldsNoHandleHasNoIdsAndTheWalkDoesNotThrow(@Nullable Object value) {
    assertThat(AgentDocumentHandle.idsIn(value)).isEmpty();
  }

  static Stream<Arguments> valuesThatHoldNoHandle() {
    final var cycle = new LinkedHashMap<String, Object>();
    cycle.put("self", cycle);
    Object deep = "end";
    for (int i = 0; i < 100_000; i++) {
      deep = List.of(deep);
    }
    return Stream.of(
        Arguments.of((Object) null),
        Arguments.of(Map.of()),
        Arguments.of(List.of()),
        Arguments.of("{not json"),
        Arguments.of("{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\" \"}"),
        Arguments.of(Map.of("type", AgentDocumentHandle.TYPE, "id", 7)),
        Arguments.of(Map.of("other", Map.of("type", "other", "id", "doc_000000000001"))),
        Arguments.of(42),
        Arguments.of(cycle),
        Arguments.of(deep));
  }

  private static Map<String, Object> expectedSchema(@Nullable String description) {
    final var expected = new LinkedHashMap<String, Object>();
    expected.put("type", "object");
    if (description != null) {
      expected.put("description", description);
    }
    expected.put(
        "properties",
        Map.of(
            "type",
            Map.of("type", "string", "enum", List.of("camunda.agenticai.documentHandle")),
            "id",
            Map.of("type", "string", "description", "The id of the document.")));
    expected.put("required", List.of("type", "id"));
    return expected;
  }

  private static AgentDocuments agentDocumentsOf(Document document, AgentDocumentOrigin origin) {
    return AgentDocuments.empty().register(List.of(AgentDocument.of(document, origin)));
  }

  /** The text of the handle of the known document. */
  private static String text(Document document) {
    return json(
        AgentDocumentHandle.of(
            agentDocumentsOf(
                document,
                AgentDocumentOrigin.userMessage(
                    MessageId.of("0190a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a2b"))),
            AgentDocumentId.of(document)));
  }

  private Document camundaDocument(@Nullable String fileName, @Nullable String contentType) {
    final var request =
        DocumentCreationRequest.from("data".getBytes(StandardCharsets.UTF_8))
            .contentType(contentType)
            .fileName(fileName);
    return documentFactory.create(request.build());
  }

  private static Document camundaDocumentWithSize(@Nullable Long size) {
    final var reference =
        new CamundaDocumentReferenceModel(
            "store",
            "doc-1",
            "hash",
            new CamundaDocumentMetadataModel(
                "application/pdf", null, size, "report.pdf", null, null, null));
    return documentWith(reference, reference.metadata());
  }

  private static Document documentWith(
      DocumentReference reference, io.camunda.connector.api.document.DocumentMetadata metadata) {
    final var document = mock(Document.class);
    when(document.reference()).thenReturn(reference);
    when(document.metadata()).thenReturn(metadata);
    return document;
  }

  @Test
  void camundaDocumentRendersIdFileNameAndContentTypeAndNeverItsStoreInternals() {
    final var doc = camundaDocument("report.pdf", "application/pdf");

    final var text = text(doc);

    assertThat(text)
        .isEqualTo(
            "{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"%s\",\"fileName\":\"report.pdf\",\"contentType\":\"application/pdf\"}"
                .formatted(AgentDocumentId.of(doc)));
    assertThat(text).doesNotContain("storeId", "contentHash", "documentId", "metadata", "url");
  }

  @Test
  void camundaDocumentWithoutMetadataOmitsFileNameAndContentType() {
    final var doc = camundaDocument(null, null);

    assertThat(text(doc))
        .isEqualTo(
            "{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"%s\"}"
                .formatted(AgentDocumentId.of(doc)));
  }

  @Test
  void omitsAFileNameThatEqualsTheCamundaDocumentIdOfTheReference() {
    final var doc =
        documentFactory.create(
            DocumentCreationRequest.from("data".getBytes(StandardCharsets.UTF_8))
                .documentId("0f6b0a1e-aaaa-bbbb-cccc-0123456789ab")
                .fileName("0f6b0a1e-aaaa-bbbb-cccc-0123456789ab")
                .contentType("text/plain")
                .build());

    assertThat(text(doc))
        .isEqualTo(
            "{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"%s\",\"contentType\":\"text/plain\"}"
                .formatted(AgentDocumentId.of(doc)));
  }

  @Test
  void keepsAFileNameThatDiffersFromTheCamundaDocumentId() {
    final var doc =
        documentFactory.create(
            DocumentCreationRequest.from("data".getBytes(StandardCharsets.UTF_8))
                .documentId("doc-1")
                .fileName("doc-1.txt")
                .build());

    assertThat(text(doc))
        .isEqualTo(
            "{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"%s\",\"fileName\":\"doc-1.txt\"}"
                .formatted(AgentDocumentId.of(doc)));
  }

  @Test
  void writesAllFieldsInOrderWithTheSizeAsANumber() {
    final var doc = camundaDocumentWithSize(48213L);

    assertThat(text(doc))
        .isEqualTo(
            "{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"%s\",\"fileName\":\"report.pdf\",\"contentType\":\"application/pdf\",\"size\":48213}"
                .formatted(AgentDocumentId.of(doc)));
  }

  @Test
  void theHandleHasNoOriginWhateverTheOriginOfTheDocument() {
    final var doc = camundaDocument("a.txt", "text/plain");
    final var expected = json(AgentDocumentHandle.of(doc));

    for (final var origin :
        List.of(
            AgentDocumentOrigin.userMessage(MessageId.of("0190a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a2b")),
            AgentDocumentOrigin.event(MessageId.of("0190a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a2b")),
            AgentDocumentOrigin.toolCall("search", "call_1"))) {
      assertThat(
              json(AgentDocumentHandle.of(agentDocumentsOf(doc, origin), AgentDocumentId.of(doc))))
          .isEqualTo(expected);
    }
  }

  @Test
  void theSizeIsReadFromTheMetadataWithoutReadingTheDocument() {
    final var document = camundaDocumentWithSize(10L);

    assertThat(json(AgentDocumentHandle.of(document))).contains("\"size\":10");

    verify(document, atLeastOnce()).reference();
    verifyNoMoreInteractions(document);
  }

  @Test
  void aDocumentWithoutAKnownSizeRendersNone() {
    assertThat(text(camundaDocumentWithSize(null))).doesNotContain("size");
  }

  @Test
  void theHandleOfAKnownIdEqualsTheHandleOfTheLiveDocument() {
    final var documents =
        List.<Document>of(
            camundaDocument("a.txt", "text/plain"),
            camundaDocument(null, null),
            camundaDocumentWithSize(48213L));

    for (final var doc : documents) {
      assertThat(text(doc)).as("%s", doc.reference()).isEqualTo(json(AgentDocumentHandle.of(doc)));
    }
  }

  @Test
  void aDocumentTheAgentDoesNotKnowIsRenderedWithItsIdOnly() {
    final var id = AgentDocumentId.of("doc_000000000000");
    final var expected =
        "{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"doc_000000000000\"}";

    assertThat(json(AgentDocumentHandle.of(AgentDocuments.empty(), id))).isEqualTo(expected);
    assertThat(json(AgentDocumentHandle.of(id))).isEqualTo(expected);
  }
}
