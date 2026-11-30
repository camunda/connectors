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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolHandler;
import io.camunda.connector.agenticai.aiagent.document.DocumentReferenceXmlTag;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistry;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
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
        new UntrackedDocumentHandling(new ToolCallResultDocumentExtractor(gatewayToolHandlers));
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

    var arrived = handling.runtimeToolCallResult(content, List.of());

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

    var arrived = handling.runtimeToolCallResult(content, List.of());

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

    var arrived = handling.processToolCallResult(result);

    assertThat(arrived.result()).isEqualTo(ToolCallResultContent.from(result));
    assertThat(arrived.documents())
        .isEqualTo(new ArrivedResultDocuments(List.of(), pairOf(document)));
  }

  @Test
  void aProcessResultWithoutDocumentsHasNone() {
    var result = ToolCallResult.builder().id("first").name("getWeather").content("Sunny").build();

    var arrived = handling.processToolCallResult(result);

    assertThat(arrived.result()).isEqualTo(ToolCallResultContent.from(result));
    assertThat(arrived.documents()).isEqualTo(ArrivedResultDocuments.none());
  }

  @Test
  void aProcessResultOfAGatewayToolPairsTheDocumentsOfItsHandler() {
    var document = document("gateway");
    var result =
        ToolCallResult.builder().id("first").name("MCP_server").content("gateway content").build();
    var handler = mock(GatewayToolHandler.class);
    when(handler.extractDocuments(result)).thenReturn(List.of(document));
    when(gatewayToolHandlers.handlerForToolDefinition("MCP_server"))
        .thenReturn(Optional.of(handler));

    var arrived = handling.processToolCallResult(result);

    assertThat(arrived.result()).isEqualTo(ToolCallResultContent.from(result));
    assertThat(arrived.documents().documentMessagePairs())
        .containsExactly(
            textContent(DocumentReferenceXmlTag.from(document, "first", "MCP_server").toXml()),
            DocumentContent.documentContent(document));
    verify(handler).extractDocuments(result);
    verifyNoMoreInteractions(handler);
  }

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
