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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic.AnthropicContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.bedrock.BedrockConverseContentConverter;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentMarker;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentContentCapabilities;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentContentKind;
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
import io.camunda.connector.document.jackson.DocumentReferenceModel.CamundaDocumentMetadataModel;
import io.camunda.connector.document.jackson.DocumentReferenceModel.CamundaDocumentReferenceModel;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
        List.of(messages),
        documents,
        TestDocuments.documentFactory(),
        DocumentContentCapabilities.defaults());
  }

  private static AgentDocument metadataOnlyDocument(
      String id, String fileName, @Nullable String contentType, @Nullable Long size) {
    final var reference =
        new CamundaDocumentReferenceModel(
            "in-memory",
            id,
            "hash",
            new CamundaDocumentMetadataModel(contentType, null, size, fileName, null, null, null));
    return new AgentDocument(AgentDocumentId.of(id), ORIGIN, reference);
  }

  private static Document createDocument(String content, String fileName, String contentType) {
    return new DocumentFactoryImpl(InMemoryDocumentStore.INSTANCE)
        .create(
            DocumentCreationRequest.from(content.getBytes(StandardCharsets.UTF_8))
                .contentType(contentType)
                .fileName(fileName)
                .build());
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
            DocumentContentCapabilities.defaults());

    assertThat(((UserMessage) expanded.messages().getFirst()).content())
        .containsExactly(textContent(TestDocuments.handleText(document)));
    assertThat(expanded.toolDefinitions()).isEqualTo(snapshot.toolDefinitions());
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

  @Test
  void rejectsUnsupportedContentTypeInUserPromptWithoutDownloadingDocument() {
    final var zipDoc =
        metadataOnlyDocument("doc_zip123456789", "archive.zip", "application/zip", 512L);
    final var documents = AgentDocuments.of(List.of(zipDoc));
    final var factory = mock(DocumentFactory.class);
    final var prompt =
        UserMessage.builder()
            .content(
                List.of(
                    objectContent(
                        new AgentDocumentMarker(zipDoc.id(), DocumentDelivery.CONTENT).toMap())))
            .build();

    final var expanded =
        expander.expandMessages(
            List.of(prompt), documents, factory, DocumentContentCapabilities.defaults());

    verifyNoInteractions(factory);
    assertThat(((UserMessage) expanded.getFirst()).content())
        .containsExactly(
            textContent(TestDocuments.handleText(documents, zipDoc.id())),
            textContent(
                "The content of this document was not included because the content type"
                    + " 'application/zip' is not supported by the model provider. You can still"
                    + " pass its handle to a tool."));
  }

  @Test
  void rejectsUnsetContentTypeWithoutDownloadingDocument() {
    final var untypedDoc = metadataOnlyDocument("doc_untyped12345", "unknown.bin", null, 128L);
    final var documents = AgentDocuments.of(List.of(untypedDoc));
    final var factory = mock(DocumentFactory.class);
    final var prompt =
        UserMessage.builder()
            .content(
                List.of(
                    objectContent(
                        new AgentDocumentMarker(untypedDoc.id(), DocumentDelivery.CONTENT)
                            .toMap())))
            .build();

    final var expanded =
        expander.expandMessages(
            List.of(prompt), documents, factory, DocumentContentCapabilities.defaults());

    verifyNoInteractions(factory);
    assertThat(((UserMessage) expanded.getFirst()).content())
        .containsExactly(
            textContent(TestDocuments.handleText(documents, untypedDoc.id())),
            textContent(
                "The content of this document was not included because its content type is not set"
                    + " and cannot be read by the model provider. You can still pass its handle to"
                    + " a tool."));
  }

  @Test
  void rejectsOversizedDocumentInDerivedToolResultMessageWithoutDownloading() {
    final long oversized = DocumentContentCapabilities.DEFAULT_IMAGE_MAX_SIZE_BYTES + 1;
    final var largeImage =
        metadataOnlyDocument("doc_bigimg123456", "photo.png", "image/png", oversized);
    final var documents = AgentDocuments.of(List.of(largeImage));
    final var factory = mock(DocumentFactory.class);
    final var toolResult =
        resultMessage(
            result(
                "call-1",
                textContent("Requested the content of the document."),
                objectContent(
                    new AgentDocumentMarker(largeImage.id(), DocumentDelivery.CONTENT).toMap())));

    final var expanded =
        expander.expandMessages(
            List.of(toolResult), documents, factory, DocumentContentCapabilities.defaults());

    verifyNoInteractions(factory);
    assertThat(expanded).hasSize(2);
    final var derived = (UserMessage) expanded.get(1);
    assertThat(derived.content())
        .containsExactly(
            textContent(DERIVED_CONTENT_PREAMBLE),
            textContent(TestDocuments.handleText(documents, largeImage.id())),
            textContent(
                ("The content of this document was not included because its size (%d bytes)"
                        + " exceeds the limit (%d bytes) for image documents. You can still pass"
                        + " its handle to a tool.")
                    .formatted(
                        oversized, DocumentContentCapabilities.DEFAULT_IMAGE_MAX_SIZE_BYTES)));
  }

  @Test
  void operatorLimitsCanLowerProviderLimitsWithoutRaisingThem() {
    final var customExpander =
        new DocumentExpander(
            codec, Map.of(DocumentContentKind.TEXT, 100L, DocumentContentKind.IMAGE, 100_000_000L));
    final var tooLargeText =
        metadataOnlyDocument("doc_text12345678", "notes.txt", "text/plain", 101L);
    final var tooLargeImage =
        metadataOnlyDocument(
            "doc_img123456789",
            "photo.png",
            "image/png",
            DocumentContentCapabilities.DEFAULT_IMAGE_MAX_SIZE_BYTES + 1);
    final var documents = AgentDocuments.of(List.of(tooLargeText, tooLargeImage));
    final var factory = mock(DocumentFactory.class);
    final var prompt =
        UserMessage.builder()
            .content(
                List.of(
                    objectContent(
                        new AgentDocumentMarker(tooLargeText.id(), DocumentDelivery.CONTENT)
                            .toMap()),
                    objectContent(
                        new AgentDocumentMarker(tooLargeImage.id(), DocumentDelivery.CONTENT)
                            .toMap())))
            .build();

    final var expanded =
        customExpander.expandMessages(
            List.of(prompt), documents, factory, DocumentContentCapabilities.defaults());

    verifyNoInteractions(factory);
    assertThat(((UserMessage) expanded.getFirst()).content())
        .containsExactly(
            textContent(TestDocuments.handleText(documents, tooLargeText.id())),
            textContent(
                "The content of this document was not included because its size (101 bytes) exceeds"
                    + " the limit (100 bytes) for text documents. You can still pass its handle to"
                    + " a tool."),
            textContent(TestDocuments.handleText(documents, tooLargeImage.id())),
            textContent(
                ("The content of this document was not included because its size (%d bytes)"
                        + " exceeds the limit (%d bytes) for image documents. You can still pass"
                        + " its handle to a tool.")
                    .formatted(
                        DocumentContentCapabilities.DEFAULT_IMAGE_MAX_SIZE_BYTES + 1,
                        DocumentContentCapabilities.DEFAULT_IMAGE_MAX_SIZE_BYTES)));
  }

  @Test
  void sameStoredDocumentFollowsActiveProviderCapabilitiesAcrossCalls() {
    final var docxMime = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    final var docx = createDocument("docx-bytes", "spec.docx", docxMime);
    final var documents = documentsOf(docx);
    final var prompt =
        UserMessage.builder().content(List.of(marker(docx, DocumentDelivery.CONTENT))).build();

    final var forAnthropic =
        expander.expandMessages(
            List.of(prompt),
            documents,
            TestDocuments.documentFactory(),
            AnthropicContentConverter.DOCUMENT_CONTENT_CAPABILITIES);
    final var forBedrock =
        expander.expandMessages(
            List.of(prompt),
            documents,
            TestDocuments.documentFactory(),
            BedrockConverseContentConverter.DOCUMENT_CONTENT_CAPABILITIES);

    assertThat(((UserMessage) forAnthropic.getFirst()).content())
        .containsExactly(
            textContent(TestDocuments.handleText(docx)),
            textContent(
                ("The content of this document was not included because the content type '%s' is"
                        + " not supported by the model provider. You can still pass its handle to"
                        + " a tool.")
                    .formatted(docxMime)));
    final var bedrockContent = ((UserMessage) forBedrock.getFirst()).content();
    assertThat(bedrockContent).hasSize(2);
    assertThat(bedrockContent.getFirst()).isEqualTo(textContent(TestDocuments.handleText(docx)));
    assertDocumentOf(bedrockContent.get(1), docx);
  }
}
