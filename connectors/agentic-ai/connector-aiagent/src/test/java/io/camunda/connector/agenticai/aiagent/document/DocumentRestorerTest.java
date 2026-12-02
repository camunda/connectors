/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class DocumentRestorerTest {

  private final InMemoryDocumentStore documentStore = InMemoryDocumentStore.INSTANCE;
  private final DocumentFactoryImpl documentFactory = new DocumentFactoryImpl(documentStore);
  private final DocumentRestorer restorer = new DocumentRestorer(documentFactory);

  @Test
  void restoresACamundaDocument() {
    final var document =
        documentFactory.create(
            DocumentCreationRequest.from("hello".getBytes(StandardCharsets.UTF_8))
                .fileName("a.txt")
                .build());
    final var documents =
        AgentDocuments.empty()
            .register(document, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID));

    final var restored = restorer.restore(documents, AgentDocumentId.of(document));

    assertThat(restored)
        .hasValueSatisfying(value -> {
          assertThat(AgentDocumentId.of(value)).isEqualTo(AgentDocumentId.of(document));
          assertThat(value.asByteArray()).isEqualTo("hello".getBytes(StandardCharsets.UTF_8));
        });
  }

  @Test
  void isEmptyForADocumentTheAgentDoesNotKnow() {
    assertThat(restorer.restore(AgentDocuments.empty(), AgentDocumentId.of("unknown"))).isEmpty();
  }

  @Test
  void restoringReadsNothingFromTheStore() {
    final var document = createDocument("hello", "a.txt");
    final var documents =
        AgentDocuments.empty()
            .register(document, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID));

    // A known id restores the live document without touching the store: the returned document is
    // lazy, so the emptied store must only fail where the content is read.
    documentStore.clear();

    final var restored = restorer.restore(documents, AgentDocumentId.of(document));

    assertThat(restored)
        .hasValueSatisfying(value -> {
          assertThat(AgentDocumentId.of(value)).isEqualTo(AgentDocumentId.of(document));
          assertThat(value.metadata().getFileName()).isEqualTo("a.txt");
        });
  }

  @Test
  void aDocumentMissingFromTheStoreIsRestoredAndFailsWhereItsContentIsRead() {
    final var document = createDocument("hello", "a.txt");
    final var documents =
        AgentDocuments.empty()
            .register(document, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID));

    documentStore.clear();
    final var restored = restorer.restore(documents, AgentDocumentId.of(document));

    assertThat(restored).isPresent();
    assertThatThrownBy(restored.orElseThrow()::asByteArray).isInstanceOf(RuntimeException.class);
  }

  private Document createDocument(String content, String fileName) {
    return documentFactory.create(
        DocumentCreationRequest.from(content.getBytes(StandardCharsets.UTF_8))
            .fileName(fileName)
            .build());
  }
}
