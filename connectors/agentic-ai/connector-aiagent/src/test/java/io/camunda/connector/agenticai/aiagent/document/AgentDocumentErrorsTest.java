/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.document;

import static io.camunda.connector.agenticai.aiagent.agent.AgentErrorCodes.ERROR_CODE_FAILED_MODEL_CALL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.agenticai.aiagent.chatmodel.provider.DocumentMimeTypes;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentLinkParameters;
import io.camunda.connector.api.document.DocumentReference;
import io.camunda.connector.api.document.DocumentReference.CamundaDocumentReference;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.store.CamundaDocumentStore;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/**
 * The errors the document flow produces on a failed document read. They reach the job and its
 * operator, so they must stay free of document internals: no file content, no store identifiers.
 *
 * <p>What the connector composes itself stays clean: the content-type guard errors name the
 * document by its file name only. What the connector cannot yet guarantee is the store's own
 * failure message, which the runtime's CamundaDocument propagates verbatim: today it names the
 * store document id ({@code InMemoryDocumentStore}: "Document not found: &lt;documentId&gt;") and a
 * store that embeds a token in its message leaks it. The tests record both findings; the fix lives
 * in connector-runtime-core, outside this connector.
 */
class AgentDocumentErrorsTest {

  private static final String DOCUMENT_CONTENT = "content nobody may read";
  private static final String STORE_DOCUMENT_ID = "store-document-id-123";

  private final InMemoryDocumentStore documentStore = InMemoryDocumentStore.INSTANCE;
  private final DocumentFactoryImpl documentFactory = new DocumentFactoryImpl(documentStore);

  @Test
  void aFailedReadFailsWithTheStoreErrorAndCarriesNoDocumentContent() {
    final var document = registeredDocument();
    documentStore.clear();

    assertThatThrownBy(document::asByteArray)
        .isInstanceOf(RuntimeException.class)
        .hasMessageContaining("Failed to read document content")
        .satisfies(error -> assertThat(error.getMessage()).doesNotContain(DOCUMENT_CONTENT));
  }

  @Test
  void theFailedReadMessageNamesTheStoreDocumentIdToday() {
    final var document = registeredDocument();
    final var storeDocumentId =
        ((DocumentReference.CamundaDocumentReference) document.reference()).getDocumentId();
    documentStore.clear();

    assertThatThrownBy(document::asByteArray)
        .hasMessageContaining(storeDocumentId)
        .satisfies(error -> assertThat(error.getMessage()).doesNotContain(DOCUMENT_CONTENT));
  }

  @Test
  void aTokenInAStoreFailureMessageReachesTheComposedErrorToday() {
    // A store's failure message is propagated verbatim by CamundaDocument, so a store that
    // embeds an access token in it (e.g. a signed-URL store) leaks that token into the job
    // error. This records the finding; the fix lives in connector-runtime-core, outside this
    // connector.
    final CamundaDocumentStore store =
        new CamundaDocumentStore() {
          @Override
          public CamundaDocumentReference createDocument(DocumentCreationRequest request) {
            return InMemoryDocumentStore.INSTANCE.createDocument(request);
          }

          @Override
          public InputStream getDocumentContent(CamundaDocumentReference reference) {
            throw new RuntimeException("GET https://store.example.com/failed?token=sk-ant-secret");
          }

          @Override
          public void deleteDocument(CamundaDocumentReference reference) {
            InMemoryDocumentStore.INSTANCE.deleteDocument(reference);
          }

          @Override
          public String generateLink(
              CamundaDocumentReference reference, DocumentLinkParameters parameters) {
            return InMemoryDocumentStore.INSTANCE.generateLink(reference, parameters);
          }
        };
    final var factory = new DocumentFactoryImpl(store);
    final var document =
        factory.create(
            DocumentCreationRequest.from(DOCUMENT_CONTENT.getBytes(StandardCharsets.UTF_8))
                .contentType("text/plain")
                .fileName("report.txt")
                .build());

    assertThatThrownBy(document::asByteArray)
        .isInstanceOf(RuntimeException.class)
        .hasMessageContaining("Failed to read document content")
        .hasMessageContaining("sk-ant-secret");
  }

  @Test
  void anUnsetContentTypeIsRejectedWithoutTheStoreDocumentIdOrTheContent() {
    final var document =
        documentFactory.create(
            DocumentCreationRequest.from(DOCUMENT_CONTENT.getBytes(StandardCharsets.UTF_8))
                // no content type: requireContentType must reject the document
                .fileName("report.txt")
                .build());
    final var documents =
        AgentDocuments.empty()
            .register(document, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID));

    assertThatThrownBy(() ->
            DocumentMimeTypes.requireContentType(
                documents
                    .find(AgentDocumentId.of(document))
                    .orElseThrow()
                    .toDocument(documentFactory)))
        .isInstanceOf(ConnectorException.class)
        .hasFieldOrPropertyWithValue("errorCode", ERROR_CODE_FAILED_MODEL_CALL)
        .satisfies(error -> assertThat(error.getMessage()).doesNotContain(DOCUMENT_CONTENT));
  }

  @Test
  void anUnsetContentTypeErrorNamesTheDocumentAsTheModelReadsIt() {
    final var document =
        documentFactory.create(
            DocumentCreationRequest.from(DOCUMENT_CONTENT.getBytes(StandardCharsets.UTF_8))
                .fileName("report.txt")
                .build());
    final var documents =
        AgentDocuments.empty()
            .register(document, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID));
    final var restored =
        documents.find(AgentDocumentId.of(document)).orElseThrow().toDocument(documentFactory);

    // The composed message names the document by its file name - the way the model reads it in
    // its handle - so it exposes none of the reference internals the operator must not see.
    assertThatThrownBy(() -> DocumentMimeTypes.requireContentType(restored))
        .hasMessage("Content type is unset for document 'report.txt'")
        .satisfies(error -> {
          assertThat(error.getMessage()).doesNotContain(STORE_DOCUMENT_ID);
          assertThat(error.getMessage()).doesNotContain("in-memory");
        });
  }

  private Document registeredDocument() {
    final var document =
        documentFactory.create(
            DocumentCreationRequest.from(DOCUMENT_CONTENT.getBytes(StandardCharsets.UTF_8))
                .contentType("text/plain")
                .documentId(STORE_DOCUMENT_ID)
                .fileName("report.txt")
                .build());
    final var documents =
        AgentDocuments.empty()
            .register(document, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID));
    return documents.find(AgentDocumentId.of(document)).orElseThrow().toDocument(documentFactory);
  }
}
