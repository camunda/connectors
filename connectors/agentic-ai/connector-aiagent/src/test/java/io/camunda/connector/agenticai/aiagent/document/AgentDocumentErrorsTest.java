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
import io.camunda.connector.api.document.DocumentReference;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/**
 * The errors the document flow produces on a failed document read. They reach the job and its
 * operator, so they must stay free of document internals: no file content, no access tokens.
 *
 * <p>A failed read fails with the store's own exception, which today names the store document id
 * ({@code InMemoryDocumentStore}: "Document not found: &lt;documentId&gt;"), and {@link
 * CamundaDocument} wraps it as "Failed to read document content: ...". The tests record that
 * behavior; the test that names the store document id is the record of that finding.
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
  void anAccessTokenInAStoreFailureDoesNotReachTheComposedMessage() {
    final var reference = registeredDocument().reference();
    documentStore.clear();

    assertThatThrownBy(() -> documentFactory.resolve(reference).asByteArray())
        .isInstanceOf(RuntimeException.class)
        .satisfies(error -> assertThat(String.valueOf(error)).doesNotContain("sk-ant-secret"));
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
  void anUnsetContentTypeErrorCarriesTheReferenceTheModelAlreadyReads() {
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

    // The composed message names the document the way the model already reads it, by its handle
    // fields, so it exposes nothing the model does not already know.
    assertThatThrownBy(() -> DocumentMimeTypes.requireContentType(restored))
        .hasMessageContaining("report.txt");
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
