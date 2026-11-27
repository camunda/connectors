/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ProviderContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ReasoningContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentMetadata;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.document.jackson.DocumentReferenceModel.CamundaDocumentMetadataModel;
import io.camunda.connector.document.jackson.DocumentReferenceModel.CamundaDocumentReferenceModel;
import io.camunda.connector.document.jackson.DocumentReferenceModel.ExternalDocumentReferenceModel;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class OpenAiContentConverterTest {

  private final OpenAiContentConverter converter =
      new OpenAiContentConverter(TestObjectMapperSupplier.INSTANCE);

  private static Document mockDocument(String contentType, String base64) {
    final var document = mock(Document.class);
    final var metadata = mock(DocumentMetadata.class);
    when(document.metadata()).thenReturn(metadata);
    when(metadata.getContentType()).thenReturn(contentType);
    when(document.asBase64()).thenReturn(base64);
    // stubbed so a reference-only fallback (tool-result documents) can serialize this mock via
    // JacksonModuleDocumentSerializer, which dispatches on Document#reference()
    when(document.reference())
        .thenReturn(new ExternalDocumentReferenceModel("https://example.com/document", "document"));
    return document;
  }

  private static Document pngDocument() {
    return mockDocument("image/png", "QUJD");
  }

  private static Document pdfDocument() {
    final var document = mock(Document.class);
    final var metadata = mock(DocumentMetadata.class);
    when(document.metadata()).thenReturn(metadata);
    when(metadata.getContentType()).thenReturn("application/pdf");
    when(metadata.getFileName()).thenReturn("report.pdf");
    when(document.asBase64()).thenReturn("UERGQ09OVEVOVA==");
    return document;
  }

  private static Document documentWithContentType(String contentType) {
    return mockDocument(contentType, "QUJD");
  }

  @Nested
  class ToResponsesContentParts {

    @Test
    void mapsTextContentToInputTextPart() {
      final var parts =
          converter.toResponsesContentParts(List.of(new TextContent("hello world", null)));

      assertThat(parts).hasSize(1);
      assertThat(parts.get(0).isInputText()).isTrue();
      assertThat(parts.get(0).asInputText().text()).isEqualTo("hello world");
    }

    @Test
    void mapsImageDocumentToInputImagePart() {
      final var doc = mockDocument("image/png", "QUJD");

      final var parts = converter.toResponsesContentParts(List.of(new DocumentContent(doc, null)));

      assertThat(parts).hasSize(1);
      assertThat(parts.get(0).isInputImage()).isTrue();
      assertThat(parts.get(0).asInputImage().imageUrl()).hasValue("data:image/png;base64,QUJD");
    }

    @Test
    void mapsPdfDocumentToInputFilePart() {
      final var document = pdfDocument();

      final var parts =
          converter.toResponsesContentParts(List.of(new DocumentContent(document, null)));

      assertThat(parts).hasSize(1);
      assertThat(parts.get(0).isInputFile()).isTrue();
      final var file = parts.get(0).asInputFile();
      assertThat(file.filename()).hasValue("report.pdf");
      assertThat(file.fileData()).hasValue("data:application/pdf;base64,UERGQ09OVEVOVA==");
    }

    @Test
    void mapsTextDocumentToInputTextPart() {
      final var document = mock(Document.class);
      final var metadata = mock(DocumentMetadata.class);
      when(document.metadata()).thenReturn(metadata);
      when(metadata.getContentType()).thenReturn("text/plain");
      when(document.asByteArray())
          .thenReturn("plain text content".getBytes(StandardCharsets.UTF_8));

      final var parts =
          converter.toResponsesContentParts(List.of(new DocumentContent(document, null)));

      assertThat(parts).hasSize(1);
      assertThat(parts.get(0).isInputText()).isTrue();
      assertThat(parts.get(0).asInputText().text()).isEqualTo("plain text content");
    }

    @Test
    void throwsForUnsupportedDocumentContentType() {
      final var document = mockDocument("audio/mpeg", "QUJD");

      assertThatThrownBy(
              () -> converter.toResponsesContentParts(List.of(new DocumentContent(document, null))))
          .isInstanceOf(ConnectorException.class)
          .hasMessageContaining("audio/mpeg");
    }

    /**
     * A document the store cannot read fails the request build with the store's raw exception, the
     * message the job sees. The message must not carry the document content.
     */
    @Test
    void failsTheRequestBuildWhenTheDocumentContentCannotBeRead() {
      final var document = mock(Document.class);
      final var metadata = mock(DocumentMetadata.class);
      when(document.metadata()).thenReturn(metadata);
      when(metadata.getContentType()).thenReturn("text/plain");
      when(document.asByteArray())
          .thenThrow(
              new RuntimeException("Failed to read document content: Document not found: doc-1"));

      assertThatThrownBy(
              () -> converter.toResponsesContentParts(List.of(new DocumentContent(document, null))))
          .isInstanceOf(RuntimeException.class)
          .hasMessage("Failed to read document content: Document not found: doc-1");
    }

    /**
     * The unset-content-type error of {@code DocumentMimeTypes} must not leak the document
     * reference: for a Camunda document that reference renders the store id, the store document id
     * and the content hash, none of which the job's operator has any business reading.
     */
    @Test
    void theUnsetContentTypeErrorNamesNoStoreInternalsForACamundaDocument() {
      final var reference =
          new CamundaDocumentReferenceModel(
              "in-memory",
              "secret-store-document-id",
              "hash-1",
              new CamundaDocumentMetadataModel(null, null, null, "report.pdf", null, null, null));
      final var document = mock(Document.class);
      when(document.metadata()).thenReturn(reference.getMetadata());
      when(document.reference()).thenReturn(reference);

      assertThatThrownBy(
              () -> converter.toResponsesContentParts(List.of(new DocumentContent(document, null))))
          .isInstanceOf(ConnectorException.class)
          .hasMessage("Content type is unset for document 'report.pdf'")
          .satisfies(error -> {
            assertThat(error.getMessage()).doesNotContain("secret-store-document-id");
            assertThat(error.getMessage()).doesNotContain("in-memory");
            assertThat(error.getMessage()).doesNotContain("hash-1");
          });
    }

    @Test
    void mapsObjectContentToInputTextPart() {
      final var parts =
          converter.toResponsesContentParts(
              List.of(new ObjectContent(Map.of("key", "value"), null)));

      assertThat(parts).hasSize(1);
      assertThat(parts.get(0).isInputText()).isTrue();
      assertThat(parts.get(0).asInputText().text()).isEqualTo("{\"key\":\"value\"}");
    }

    @Test
    void mapsReasoningContentToInputTextPartFallback() {
      final var parts =
          converter.toResponsesContentParts(
              List.of(new ReasoningContent("openai", Map.of("type", "reasoning"), null, null)));

      assertThat(parts).hasSize(1);
      assertThat(parts.get(0).isInputText()).isTrue();
    }

    @Test
    void mapsProviderContentToInputTextPartFallback() {
      final var payload = Map.<String, Object>of("type", "server_tool_use", "id", "srvtoolu_01ABC");

      final var parts =
          converter.toResponsesContentParts(List.of(new ProviderContent("openai", payload, null)));

      assertThat(parts).hasSize(1);
      assertThat(parts.get(0).isInputText()).isTrue();
    }
  }

  @Nested
  class ToResponsesToolResultOutputItems {

    @Test
    void mapsTextContentToInputTextItem() {
      final var items =
          converter.toResponsesToolResultOutputItems(List.of(new TextContent("hello world", null)));

      assertThat(items).hasSize(1);
      assertThat(items.get(0).isInputText()).isTrue();
      assertThat(items.get(0).asInputText().text()).isEqualTo("hello world");
    }

    @Test
    void mapsDocumentContentToInputTextReferenceItem() {
      // never embedded natively here, regardless of content type - the composer's synthetic
      // <doc/> fallback message already delivers the actual bytes for tool results, so this
      // renders the same JSON reference ObjectContent would, avoiding a double-send
      final var doc = mockDocument("image/png", "QUJD");

      final var items =
          converter.toResponsesToolResultOutputItems(List.of(new DocumentContent(doc, null)));

      assertThat(items).hasSize(1);
      assertThat(items.get(0).isInputText()).isTrue();
    }

    @Test
    void mapsObjectContentToInputTextItem() {
      final var items =
          converter.toResponsesToolResultOutputItems(
              List.of(new ObjectContent(Map.of("key", "value"), null)));

      assertThat(items).hasSize(1);
      assertThat(items.get(0).isInputText()).isTrue();
      assertThat(items.get(0).asInputText().text()).isEqualTo("{\"key\":\"value\"}");
    }

    @Test
    void unwrapsObjectContentRatherThanSerializingTheEnvelope() {
      final var items =
          converter.toResponsesToolResultOutputItems(List.of(ObjectContent.objectContent(24)));

      assertThat(items).hasSize(1);
      assertThat(items.get(0).inputText().orElseThrow().text()).isEqualTo("24");
    }

    @Test
    void mapsMixedTextAndDocumentPreservingOrder() {
      final var doc = mockDocument("image/png", "QUJD");

      final var items =
          converter.toResponsesToolResultOutputItems(
              List.of(new TextContent("see attached", null), new DocumentContent(doc, null)));

      assertThat(items).hasSize(2);
      assertThat(items.get(0).isInputText()).isTrue();
      assertThat(items.get(0).asInputText().text()).isEqualTo("see attached");
      assertThat(items.get(1).isInputText()).isTrue();
    }
  }

  @Test
  void mapsImageDocumentToNativeInputImageOnResponses() {
    var parts =
        converter.toResponsesContentParts(List.of(DocumentContent.documentContent(pngDocument())));

    assertThat(parts).singleElement().satisfies(p -> assertThat(p.inputImage()).isPresent());
  }

  @Test
  void rejectsUnsupportedContentType() {
    assertThatThrownBy(() ->
            converter.toResponsesContentParts(
                List.of(
                    DocumentContent.documentContent(
                        documentWithContentType("application/x-nope")))))
        .isInstanceOf(ConnectorException.class)
        .hasMessageContaining("application/x-nope");
  }
}
