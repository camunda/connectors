/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent.objectContent;
import static io.camunda.connector.agenticai.aiagent.model.message.content.TextContent.textContent;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolHandler;
import io.camunda.connector.agenticai.aiagent.document.DocumentReferenceXmlTag;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistry;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentReference;
import io.camunda.connector.document.jackson.DocumentReferenceModel.ExternalDocumentReferenceModel;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class UntrackedDocumentHandlingTest {

  private final DocumentFactoryImpl documentFactory =
      new DocumentFactoryImpl(InMemoryDocumentStore.INSTANCE);

  private GatewayToolHandlerRegistry gatewayToolHandlers;
  private UntrackedDocumentHandling handling;

  @BeforeEach
  void setUp() {
    gatewayToolHandlers = mock(GatewayToolHandlerRegistry.class);
    when(gatewayToolHandlers.handlerForToolDefinition(any())).thenReturn(Optional.empty());
    handling =
        new UntrackedDocumentHandling(TestDocuments.documentMarkerCodec(), gatewayToolHandlers);
  }

  /** A document of the given reference, which is not a Camunda document. */
  private static Document documentOf(DocumentReference reference) {
    var document = mock(Document.class);
    when(document.reference()).thenReturn(reference);
    return document;
  }

  private static Document externalDocument() {
    return documentOf(
        new ExternalDocumentReferenceModel("https://example.com/report.pdf", "report"));
  }

  private void manageByAGatewayToolHandler(String toolName) {
    when(gatewayToolHandlers.handlerForToolDefinition(toolName))
        .thenReturn(Optional.of(mock(GatewayToolHandler.class)));
  }

  private Document document(String name) {
    return documentFactory.create(
        DocumentCreationRequest.from(name.getBytes(StandardCharsets.UTF_8))
            .contentType("text/plain")
            .fileName(name + ".txt")
            .build());
  }

  /** The tag of the document of the call {@code first} of {@code getWeather} and the document. */
  private static List<Content> pairOf(Document document) {
    return List.of(
        textContent(DocumentReferenceXmlTag.from(document, "first", "getWeather").toXml()),
        DocumentContent.documentContent(document));
  }

  @Test
  void aRuntimeResultKeepsItsContentAndPairsTheDocumentsOfTheContent() {
    var directDocument = document("direct");
    var nestedDocument = document("nested");
    var content =
        ToolCallResultContent.builder()
            .id("first")
            .name("getWeather")
            .content(
                List.of(
                    textContent("text"),
                    DocumentContent.documentContent(directDocument),
                    objectContent(Map.of("file", nestedDocument))))
            .build();

    var arrived = handling.runtimeToolCallEntry(content, List.of());

    assertThat(arrived.result()).isEqualTo(content);
    assertThat(arrived.documents())
        .isEqualTo(
            new ArrivedResultDocuments(
                List.of(),
                List.of(
                    pairOf(directDocument).get(0),
                    pairOf(directDocument).get(1),
                    pairOf(nestedDocument).get(0),
                    pairOf(nestedDocument).get(1))));
  }

  @Test
  void aRuntimeResultWithoutDocumentsHasNone() {
    var content =
        ToolCallResultContent.builder()
            .id("first")
            .name("getWeather")
            .content(List.of(textContent("text")))
            .build();

    var arrived = handling.runtimeToolCallEntry(content, List.of());

    assertThat(arrived.result()).isEqualTo(content);
    assertThat(arrived.documents()).isEqualTo(ArrivedResultDocuments.none());
  }

  @Test
  void aProcessResultIsLiftedAndPairsTheDocumentsItsExtractorFinds() {
    var document = document("attachment");
    var result =
        ToolCallResult.builder()
            .id("first")
            .name("getWeather")
            .content(Map.of("result", "Sunny", "attachment", document))
            .build();

    var arrived = handling.processToolCallEntry(result);

    assertThat(arrived.result()).isEqualTo(ToolCallResultContent.from(result));
    assertThat(arrived.documents())
        .isEqualTo(new ArrivedResultDocuments(List.of(), pairOf(document)));
  }

  @Test
  void aProcessResultWithoutDocumentsHasNone() {
    var result = ToolCallResult.builder().id("first").name("getWeather").content("Sunny").build();

    var arrived = handling.processToolCallEntry(result);

    assertThat(arrived.result()).isEqualTo(ToolCallResultContent.from(result));
    assertThat(arrived.documents()).isEqualTo(ArrivedResultDocuments.none());
  }

  @Test
  void aProcessResultReferringToTheSameDocumentAtTwoPlacesHasOnePair() {
    var document = document("attachment");
    var result =
        ToolCallResult.builder()
            .id("first")
            .name("getWeather")
            .content(Map.of("first", document, "second", List.of(document)))
            .build();

    var arrived = handling.processToolCallEntry(result);

    assertThat(arrived.documents().documentMessagePairs())
        .containsExactlyElementsOf(pairOf(document));
  }

  @Test
  void aProcessResultWithTheSameDocumentAsTwoReadsOfOneReferenceHasOnePair() {
    // two documents of the same reference: found twice, kept once
    var first = document("attachment");
    var second = documentFactory.resolve(first.reference());
    var result =
        ToolCallResult.builder()
            .id("first")
            .name("getWeather")
            .content(List.of(Map.of("file", first), Map.of("file", second)))
            .build();

    var arrived = handling.processToolCallEntry(result);

    assertThat(arrived.documents().documentMessagePairs()).containsExactlyElementsOf(pairOf(first));
  }

  @Test
  void aProcessResultFindsTheDocumentsOfTypedContent() {
    var document = document("typed");
    var result =
        ToolCallResult.builder()
            .id("first")
            .name("getWeather")
            .content(new TypedContent("Sunny", new TypedPart(document)))
            .build();

    var arrived = handling.processToolCallEntry(result);

    assertThat(arrived.documents().documentMessagePairs())
        .containsExactlyElementsOf(pairOf(document));
  }

  @Test
  void aProcessResultOfAGatewayToolPairsItsCamundaDocumentsAndKeepsAnExternalReferenceAsJson() {
    var camundaDocument = document("gateway");
    var result =
        ToolCallResult.builder()
            .id("first")
            .name("MCP_server")
            .content(List.of(Map.of("file", camundaDocument), Map.of("link", externalDocument())))
            .build();
    manageByAGatewayToolHandler("MCP_server");

    var arrived = handling.processToolCallEntry(result);

    assertThat(arrived.result()).isEqualTo(ToolCallResultContent.from(result));
    assertThat(arrived.documents().documentMessagePairs())
        .containsExactly(
            textContent(
                DocumentReferenceXmlTag.from(camundaDocument, "first", "MCP_server").toXml()),
            DocumentContent.documentContent(camundaDocument));
  }

  @Test
  void aProcessResultOfAGatewayToolWithOnlyAnExternalReferenceHasNoPair() {
    var result =
        ToolCallResult.builder()
            .id("first")
            .name("MCP_server")
            .content(Map.of("link", externalDocument()))
            .build();
    manageByAGatewayToolHandler("MCP_server");

    var arrived = handling.processToolCallEntry(result);

    assertThat(arrived.result()).isEqualTo(ToolCallResultContent.from(result));
    assertThat(arrived.documents()).isEqualTo(ArrivedResultDocuments.none());
  }

  @Test
  void aProcessResultOfNoGatewayToolPairsAnExternalReference() {
    var external = externalDocument();
    var result =
        ToolCallResult.builder()
            .id("first")
            .name("getWeather")
            .content(Map.of("link", external))
            .build();

    var arrived = handling.processToolCallEntry(result);

    assertThat(arrived.documents().documentMessagePairs())
        .containsExactlyElementsOf(pairOf(external));
  }

  @Test
  void aProcessResultWithoutANameIsNoGatewayToolResult() {
    var external = externalDocument();
    var result = ToolCallResult.builder().id("first").content(Map.of("link", external)).build();

    var arrived = handling.processToolCallEntry(result);

    assertThat(arrived.documents().documentMessagePairs())
        .containsExactly(
            textContent(DocumentReferenceXmlTag.from(external, "first", null).toXml()),
            DocumentContent.documentContent(external));
  }

  @Test
  void anEventWithoutIdAndNameIsTheContentFollowedByThePreambleAndThePairs() {
    var document = document("invoice");
    var payload = Map.of("invoice", document);
    var event = ToolCallResult.builder().content(payload).build();

    var eventContent = handling.eventContent(event, TestDocuments.MESSAGE_ID);

    assertThat(eventContent.content())
        .containsExactly(
            objectContent(payload),
            textContent(UntrackedDocumentHandling.EVENT_DOCUMENTS_PREAMBLE),
            textContent(DocumentReferenceXmlTag.from(document).toXml()),
            DocumentContent.documentContent(document));
    assertThat(eventContent.documents()).isEmpty();
  }

  @Test
  void anEventWithoutDocumentsIsOnlyItsContent() {
    var eventContent =
        handling.eventContent(
            ToolCallResult.builder().content("An event occurred").build(),
            TestDocuments.MESSAGE_ID);

    assertThat(eventContent.content()).containsExactly(textContent("An event occurred"));
  }

  /** The typed content of a gateway tool result, with a document in a record. */
  record TypedContent(String text, TypedPart part) {}

  record TypedPart(Document file) {}

  @Test
  void theDocumentMessageIsThePreambleAndThePairs() {
    var document = document("attachment");

    var message = handling.documentMessage(pairOf(document)).orElseThrow();

    assertThat(message.content())
        .containsExactly(
            textContent(UntrackedDocumentHandling.TOOL_CALL_DOCUMENTS_PREAMBLE),
            pairOf(document).get(0),
            pairOf(document).get(1));
    assertThat(message.metadata())
        .containsEntry(
            io.camunda.connector.agenticai.aiagent.model.message.UserMessage
                .METADATA_TOOL_CALL_DOCUMENTS,
            true);
  }

  @Test
  void aBatchWithoutPairsHasNoDocumentMessage() {
    assertThat(handling.documentMessage(List.of())).isEmpty();
  }
}
