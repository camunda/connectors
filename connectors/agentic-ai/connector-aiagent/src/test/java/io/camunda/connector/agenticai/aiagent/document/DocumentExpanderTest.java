/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.document;

import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.assistantMessage;
import static io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent.objectContent;
import static io.camunda.connector.agenticai.aiagent.model.message.content.TextContent.textContent;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.camunda.client.api.command.ClientHttpException;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentMarker;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentFactory;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class DocumentExpanderTest {

  private static final String DERIVED_CONTENT_PREAMBLE =
      "Content of the documents from the tool results above (added by the system):";

  private static final AgentDocumentOrigin ORIGIN =
      AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID);

  private final DocumentMarkerCodec codec = TestDocuments.documentMarkerCodec();
  private final DocumentExpander expander = new DocumentExpander(codec);

  private static AgentDocuments documentsOf(Document... documents) {
    return AgentDocuments.empty()
        .register(List.of(documents).stream().map(d -> AgentDocument.of(d, ORIGIN)).toList());
  }

  private static ObjectContent marker(Document document, DocumentDelivery delivery) {
    return objectContent(new AgentDocumentMarker(AgentDocumentId.of(document), delivery).toMap());
  }

  private static Map<String, Object> markerMap(Document document) {
    return new AgentDocumentMarker(AgentDocumentId.of(document), DocumentDelivery.REFERENCE)
        .toMap();
  }

  private static ToolCallResultMessage resultMessage(ToolCallResultContent... results) {
    return ToolCallResultMessage.builder().results(List.of(results)).build();
  }

  private static ToolCallResultContent result(String id, Content... content) {
    return ToolCallResultContent.builder().id(id).name("tool").content(List.of(content)).build();
  }

  private List<Message> expand(AgentDocuments documents, Message... messages) {
    return expander.expandMessages(
        List.of(messages), documents, TestDocuments.documentFactory(), Set.of());
  }

  private static String json(Object value) {
    try {
      return TestObjectMapperSupplier.INSTANCE.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  private static void assertDocumentOf(Content content, Document expected) {
    assertThat(content)
        .isInstanceOfSatisfying(
            DocumentContent.class,
            documentContent ->
                assertThat(AgentDocumentId.of(documentContent.document()))
                    .isEqualTo(AgentDocumentId.of(expected)));
  }

  @Test
  void aUserPromptDocumentWithTheDeliveryReferenceIsItsExactHandleText() {
    final var document = TestDocuments.createDocument("data", "r \"1\".pdf");

    final var expanded =
        expand(
            documentsOf(document),
            UserMessage.builder()
                .content(List.of(textContent("see"), marker(document, DocumentDelivery.REFERENCE)))
                .build());

    assertThat(((UserMessage) expanded.getFirst()).content())
        .containsExactly(
            textContent("see"),
            textContent(
                "{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"%s\",\"fileName\":\"r \\\"1\\\".pdf\",\"contentType\":\"text/plain\"}"
                    .formatted(AgentDocumentId.of(document))));
  }

  @Test
  void aUserPromptDocumentWithTheDeliveryContentIsItsHandleTextFollowedByTheDocument() {
    final var document = TestDocuments.createDocument("data", "report.txt");

    final var expanded =
        expand(
            documentsOf(document),
            UserMessage.builder()
                .content(List.of(marker(document, DocumentDelivery.CONTENT)))
                .build());

    final var content = ((UserMessage) expanded.getFirst()).content();
    assertThat(content).hasSize(2);
    assertThat(content.getFirst()).isEqualTo(textContent(TestDocuments.handleText(document)));
    assertDocumentOf(content.get(1), document);
  }

  @Test
  void aToolResultHasItsDocumentsAsHandlesAtTheirPlaceAndNoContent() {
    final var whole = TestDocuments.createDocument("whole", "whole.txt");
    final var nested = TestDocuments.createDocument("nested", "nested.txt");

    final var expanded =
        expand(
            documentsOf(whole, nested),
            resultMessage(
                result("c1", marker(whole, DocumentDelivery.REFERENCE)),
                result("c2", objectContent(Map.of("status", 200, "file", markerMap(nested))))));

    assertThat(expanded).hasSize(1);
    final var results = ((ToolCallResultMessage) expanded.getFirst()).results();
    assertThat(results.get(0).content())
        .containsExactly(textContent(TestDocuments.handleText(whole)));
    assertThat(json(results.get(1).content().getFirst()))
        .isEqualTo(
            json(objectContent(Map.of("status", 200, "file", TestDocuments.handleObject(nested)))));
  }

  @Test
  void theContentALoadAsksForFollowsTheToolResultsInOneDerivedMessageOncePerDocument() {
    final var first = TestDocuments.createDocument("first", "first.txt");
    final var second = TestDocuments.createDocument("second", "second.txt");
    final var results =
        resultMessage(
            result("c1", textContent("loaded"), marker(first, DocumentDelivery.CONTENT)),
            result(
                "c2",
                textContent("loaded"),
                marker(second, DocumentDelivery.CONTENT),
                marker(first, DocumentDelivery.CONTENT)));

    final var expanded = expand(documentsOf(first, second), results);

    assertThat(expanded).hasSize(2);
    assertThat(((ToolCallResultMessage) expanded.getFirst()).results().getFirst().content())
        .containsExactly(textContent("loaded"), textContent(TestDocuments.handleText(first)));
    final var derived = (UserMessage) expanded.get(1);
    assertThat(derived.metadata())
        .isEqualTo(Map.of(UserMessage.METADATA_TOOL_CALL_DOCUMENTS, true));
    assertThat(derived.content()).hasSize(5);
    assertThat(derived.content().get(0)).isEqualTo(textContent(DERIVED_CONTENT_PREAMBLE));
    assertThat(derived.content().get(1)).isEqualTo(textContent(TestDocuments.handleText(first)));
    assertDocumentOf(derived.content().get(2), first);
    assertThat(derived.content().get(3)).isEqualTo(textContent(TestDocuments.handleText(second)));
    assertDocumentOf(derived.content().get(4), second);
  }

  @Test
  void theDerivedMessageIsInTheStoredFormAndHasTheSameIdInEveryExpansion() {
    final var document = TestDocuments.createDocument("data", "report.txt");
    final var results = resultMessage(result("call-1", marker(document, DocumentDelivery.CONTENT)));

    final var first = expander.withDerivedMessages(List.of(results));
    final var again = expander.withDerivedMessages(List.of(results));

    assertThat(first).hasSize(2);
    assertThat(((UserMessage) first.get(1)).content())
        .containsExactly(
            textContent(DERIVED_CONTENT_PREAMBLE), marker(document, DocumentDelivery.CONTENT));
    assertThat(first.get(1).id()).isEqualTo(again.get(1).id());
    assertThat(first.get(1).id().value())
        .isEqualTo(
            java.util.UUID.nameUUIDFromBytes(
                "call-1:documents".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
  }

  @Test
  void anEventObjectHasItsDocumentsAsHandlesInPlace() {
    final var document = TestDocuments.createDocument("data", "event.txt");

    final var expanded =
        expand(
            documentsOf(document),
            UserMessage.builder()
                .content(
                    List.of(objectContent(Map.of("text", "event", "file", markerMap(document)))))
                .build());

    assertThat(json(((UserMessage) expanded.getFirst()).content()))
        .isEqualTo(
            json(
                List.of(
                    objectContent(
                        Map.of("text", "event", "file", TestDocuments.handleObject(document))))));
  }

  @Test
  void aMarkerOfADocumentTheAgentDoesNotKnowIsTheIdOnlyHandleWithoutContent() {
    final var unknown = AgentDocumentId.of("doc_000000000000");

    final var expanded =
        expand(
            AgentDocuments.empty(),
            UserMessage.builder()
                .content(
                    List.of(
                        objectContent(
                            new AgentDocumentMarker(unknown, DocumentDelivery.CONTENT).toMap())))
                .build());

    assertThat(((UserMessage) expanded.getFirst()).content())
        .containsExactly(textContent(TestDocuments.unknownHandleText(unknown)));
  }

  @Test
  void aSubAgentResultThatHoldsAMarkerReachesTheModelUnchangedAndRegistersNothing() {
    final var foreign = Map.of("type", AgentDocumentMarker.TYPE, "id", "doc_000000000000");
    final var marked =
        codec.mark(
            Map.of("conversation", List.of(foreign)),
            AgentDocumentOrigin.toolCall("subAgent", "c1"),
            DocumentDelivery.REFERENCE);

    final var expanded =
        expand(AgentDocuments.empty(), resultMessage(result("c1", objectContent(marked.tree()))));

    assertThat(marked.documents()).isEmpty();
    assertThat(expanded).hasSize(1);
    assertThat(((ToolCallResultMessage) expanded.getFirst()).results().getFirst().content())
        .containsExactly(objectContent(Map.of("conversation", List.of(foreign))));
  }

  @Test
  void noMarkerSurvivesTheExpansionOutsideAnUnwrappedLiteral() {
    final var document = TestDocuments.createDocument("data", "report.txt");
    final var foreign = Map.of("type", AgentDocumentMarker.TYPE, "id", "doc_000000000000");
    final var marked =
        codec.mark(
            Map.of("file", document, "data", foreign, "list", List.of(document)),
            ORIGIN,
            DocumentDelivery.REFERENCE);
    final var documents = AgentDocuments.empty().register(marked.documents());

    final var expanded =
        expand(
            documents,
            UserMessage.builder()
                .content(
                    List.of(
                        marker(document, DocumentDelivery.CONTENT), objectContent(marked.tree())))
                .build(),
            resultMessage(
                result(
                    "c1",
                    marker(document, DocumentDelivery.CONTENT),
                    objectContent(marked.tree()))));

    final var markers = new ArrayList<Object>();
    expanded.forEach(
        message -> collectMarkers(TestObjectMapperSupplier.INSTANCE.valueToTree(message), markers));
    assertThat(markers).containsExactly(foreign, foreign);
  }

  private static void collectMarkers(
      com.fasterxml.jackson.databind.JsonNode node, List<Object> markers) {
    if (node.isObject()) {
      if (AgentDocumentMarker.TYPE.equals(node.path("type").asText(null))) {
        markers.add(TestObjectMapperSupplier.INSTANCE.convertValue(node, Map.class));
        return;
      }
      node.forEach(child -> collectMarkers(child, markers));
    } else if (node.isArray()) {
      node.forEach(child -> collectMarkers(child, markers));
    }
  }

  @Test
  void theExpansionOfAMessageDoesNotDependOnLaterMessages() {
    final var document = TestDocuments.createDocument("data", "report.txt");
    final var documents = documentsOf(document);
    final var prompt =
        UserMessage.builder().content(List.of(marker(document, DocumentDelivery.CONTENT))).build();
    final var results = resultMessage(result("c1", marker(document, DocumentDelivery.CONTENT)));

    final var thinking = assistantMessage("thinking");

    final var alone = expand(documents, prompt, thinking, results);
    final var withMore = expand(documents, prompt, thinking, results, assistantMessage("done"));

    assertThat(json(withMore.subList(0, alone.size()))).isEqualTo(json(alone));
  }

  @Test
  void expandsTheMessagesOfTheSnapshotAndKeepsItsToolDefinitions() {
    final var document = TestDocuments.createDocument("data", "report.txt");
    final var snapshot =
        new ConversationSnapshot(
            List.of(
                UserMessage.builder()
                    .content(List.of(marker(document, DocumentDelivery.REFERENCE)))
                    .build()),
            List.of());

    final var expanded =
        expander.expand(
            snapshot,
            AgentContext.empty().withDocuments(documentsOf(document)),
            TestDocuments.documentFactory(),
            Set.of());

    assertThat(((UserMessage) expanded.messages().getFirst()).content())
        .containsExactly(textContent(TestDocuments.handleText(document)));
    assertThat(expanded.toolDefinitions()).isEqualTo(snapshot.toolDefinitions());
  }

  private static final String UNAVAILABLE_SENTENCE =
      "The content of this document is no longer available.";

  private static AgentDocuments unavailable(AgentDocuments documents, Document... missing) {
    return documents.markUnavailable(List.of(missing).stream().map(AgentDocumentId::of).toList());
  }

  /** A document factory that fails the test when a document is restored, so none is read. */
  private static DocumentFactory untouchedDocumentFactory() {
    return mock(DocumentFactory.class);
  }

  @Test
  void aUserPromptDocumentMarkedUnavailableHasTheSentenceAfterItsHandleAndIsNeverRead() {
    final var document = TestDocuments.createDocument("data", "report.txt");
    final var documentFactory = untouchedDocumentFactory();

    final var expanded =
        expander.expandMessages(
            List.of(
                UserMessage.builder()
                    .content(
                        List.of(textContent("see"), marker(document, DocumentDelivery.CONTENT)))
                    .build()),
            unavailable(documentsOf(document), document),
            documentFactory,
            Set.of());

    assertThat(((UserMessage) expanded.getFirst()).content())
        .containsExactly(
            textContent("see"),
            textContent(TestDocuments.handleText(document)),
            textContent(UNAVAILABLE_SENTENCE));
    verifyNoInteractions(documentFactory);
  }

  @Test
  void aDocumentMarkedUnavailableWithTheDeliveryReferenceStaysItsHandleOnly() {
    final var document = TestDocuments.createDocument("data", "report.txt");

    final var expanded =
        expand(
            unavailable(documentsOf(document), document),
            UserMessage.builder()
                .content(List.of(marker(document, DocumentDelivery.REFERENCE)))
                .build());

    assertThat(((UserMessage) expanded.getFirst()).content())
        .containsExactly(textContent(TestDocuments.handleText(document)));
  }

  @Test
  void aLoadedDocumentMarkedUnavailableHasTheSentenceAfterItsHandleInTheDerivedMessage() {
    final var missing = TestDocuments.createDocument("missing", "missing.txt");
    final var present = TestDocuments.createDocument("present", "present.txt");
    final var results =
        resultMessage(
            result(
                "c1",
                textContent("loaded"),
                marker(missing, DocumentDelivery.CONTENT),
                marker(present, DocumentDelivery.CONTENT)));

    final var expanded = expand(unavailable(documentsOf(missing, present), missing), results);

    assertThat(expanded).hasSize(2);
    assertThat(((ToolCallResultMessage) expanded.getFirst()).results().getFirst().content())
        .containsExactly(
            textContent("loaded"),
            textContent(TestDocuments.handleText(missing)),
            textContent(TestDocuments.handleText(present)));
    final var derived = ((UserMessage) expanded.get(1)).content();
    assertThat(derived).hasSize(5);
    assertThat(derived.get(0)).isEqualTo(textContent(DERIVED_CONTENT_PREAMBLE));
    assertThat(derived.get(1)).isEqualTo(textContent(TestDocuments.handleText(missing)));
    assertThat(derived.get(2)).isEqualTo(textContent(UNAVAILABLE_SENTENCE));
    assertThat(derived.get(3)).isEqualTo(textContent(TestDocuments.handleText(present)));
    assertDocumentOf(derived.get(4), present);
  }

  private static final String UNREADABLE_NOTE_PREFIX =
      "The model provider cannot read the content of this document";

  private static Document createDocument(@Nullable String contentType) {
    final var request = DocumentCreationRequest.from("PK".getBytes(StandardCharsets.UTF_8));
    if (contentType != null) {
      request.contentType(contentType);
    }
    return TestDocuments.documentFactory().create(request.fileName("archive").build());
  }

  @Test
  void aUserPromptDocumentTheProviderCannotReadHasTheNoteWithItsContentTypeAfterItsHandle() {
    final var document = createDocument("application/zip");
    final var documentFactory = untouchedDocumentFactory();

    final var expanded =
        expander.expandMessages(
            List.of(
                UserMessage.builder()
                    .content(
                        List.of(textContent("see"), marker(document, DocumentDelivery.CONTENT)))
                    .build()),
            documentsOf(document),
            documentFactory,
            Set.of(AgentDocumentId.of(document)));

    assertThat(((UserMessage) expanded.getFirst()).content())
        .containsExactly(
            textContent("see"),
            textContent(TestDocuments.handleText(document)),
            textContent(UNREADABLE_NOTE_PREFIX + " (content type application/zip)."));
    verifyNoInteractions(documentFactory);
  }

  @Test
  void aLoadedDocumentTheProviderCannotReadHasTheNoteAfterItsHandleInTheDerivedMessage() {
    final var unreadable = createDocument("application/zip");
    final var present = TestDocuments.createDocument("present", "present.txt");
    final var results =
        resultMessage(
            result(
                "c1",
                marker(unreadable, DocumentDelivery.CONTENT),
                marker(present, DocumentDelivery.CONTENT)));

    final var expanded =
        expander.expandMessages(
            List.of(results),
            documentsOf(unreadable, present),
            TestDocuments.documentFactory(),
            Set.of(AgentDocumentId.of(unreadable)));

    final var derived = ((UserMessage) expanded.get(1)).content();
    assertThat(derived).hasSize(5);
    assertThat(derived.get(0)).isEqualTo(textContent(DERIVED_CONTENT_PREAMBLE));
    assertThat(derived.get(1)).isEqualTo(textContent(TestDocuments.handleText(unreadable)));
    assertThat(derived.get(2))
        .isEqualTo(textContent(UNREADABLE_NOTE_PREFIX + " (content type application/zip)."));
    assertThat(derived.get(3)).isEqualTo(textContent(TestDocuments.handleText(present)));
    assertDocumentOf(derived.get(4), present);
  }

  @Test
  void aDocumentWithoutContentTypeTheProviderCannotReadHasTheNoteWithoutContentType() {
    final var document = createDocument(null);

    final var expanded =
        expander.expandMessages(
            List.of(
                UserMessage.builder()
                    .content(List.of(marker(document, DocumentDelivery.CONTENT)))
                    .build()),
            documentsOf(document),
            untouchedDocumentFactory(),
            Set.of(AgentDocumentId.of(document)));

    assertThat(((UserMessage) expanded.getFirst()).content())
        .containsExactly(
            textContent(TestDocuments.handleText(document)),
            textContent(UNREADABLE_NOTE_PREFIX + " (no content type)."));
  }

  @Test
  void aDocumentThatIsUnavailableAndUnreadableHasTheUnavailableSentence() {
    final var document = createDocument("application/zip");

    final var expanded =
        expander.expandMessages(
            List.of(
                UserMessage.builder()
                    .content(List.of(marker(document, DocumentDelivery.CONTENT)))
                    .build()),
            unavailable(documentsOf(document), document),
            untouchedDocumentFactory(),
            Set.of(AgentDocumentId.of(document)));

    assertThat(((UserMessage) expanded.getFirst()).content())
        .containsExactly(
            textContent(TestDocuments.handleText(document)), textContent(UNAVAILABLE_SENTENCE));
  }

  @Test
  void theExpansionIsPureAndTheSameInputsGiveEqualOutput() {
    final var missing = TestDocuments.createDocument("missing", "missing.txt");
    final var present = TestDocuments.createDocument("present", "present.txt");
    final var documents = unavailable(documentsOf(missing, present), missing);
    final var messages =
        List.<Message>of(
            UserMessage.builder()
                .content(
                    List.of(
                        marker(missing, DocumentDelivery.CONTENT),
                        marker(present, DocumentDelivery.CONTENT)))
                .build(),
            resultMessage(result("c1", marker(present, DocumentDelivery.CONTENT))));

    final var first =
        expander.expandMessages(messages, documents, TestDocuments.documentFactory(), Set.of());
    final var again =
        expander.expandMessages(messages, documents, TestDocuments.documentFactory(), Set.of());

    assertThat(again).isEqualTo(first);
    assertThat(((UserMessage) first.getFirst()).content())
        .contains(textContent(UNAVAILABLE_SENTENCE));
  }

  @Test
  void theDocumentOfAnotherDocumentThatIsNotMarkedNamesItsAgentDocumentWhenTheStoreAnswers404() {
    final var document = TestDocuments.createDocument("data", "report.txt");
    final var stored = mock(Document.class);
    when(stored.asByteArray()).thenThrow(new ClientHttpException(404, "Not Found"));
    final var documentFactory = mock(DocumentFactory.class);
    when(documentFactory.resolve(any())).thenReturn(stored);

    final var expanded =
        expander.expandMessages(
            List.of(
                UserMessage.builder()
                    .content(List.of(marker(document, DocumentDelivery.CONTENT)))
                    .build()),
            documentsOf(document),
            documentFactory,
            Set.of());

    final var content = ((UserMessage) expanded.getFirst()).content().get(1);
    assertThat(content)
        .isInstanceOfSatisfying(
            DocumentContent.class,
            documentContent ->
                assertThatThrownBy(documentContent.document()::asByteArray)
                    .isInstanceOfSatisfying(
                        AgentDocumentUnavailableException.class,
                        e -> assertThat(e.documentId()).isEqualTo(AgentDocumentId.of(document))));
  }

  @Test
  void keepsTextThatHoldsAHandleAsText() {
    final var text =
        textContent("{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"doc_1\"}");

    final var expanded =
        expand(
            AgentDocuments.empty(), UserMessage.builder().content(List.<Content>of(text)).build());

    assertThat(((UserMessage) expanded.getFirst()).content()).containsExactly((TextContent) text);
  }
}
