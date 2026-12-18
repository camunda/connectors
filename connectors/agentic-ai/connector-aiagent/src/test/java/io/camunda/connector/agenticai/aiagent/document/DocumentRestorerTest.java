/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.camunda.client.api.command.ClientHttpException;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class DocumentRestorerTest {

  private final DocumentFactoryImpl documentFactory =
      new DocumentFactoryImpl(InMemoryDocumentStore.INSTANCE);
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
            .register(
                List.of(
                    AgentDocument.of(
                        document, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID))));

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
  void restoresADocumentForTheModelWithoutReadingItsContent() {
    final var stored = mock(Document.class);
    final var storedFactory = mock(DocumentFactory.class);
    when(storedFactory.resolve(any())).thenReturn(stored);
    final var agentDocument = knownDocument("hello");

    final var restored = new DocumentRestorer(storedFactory).restoreForModel(agentDocument);

    assertThat(restored).isInstanceOf(UnavailableAwareDocument.class);
    verify(stored, never()).asByteArray();
    verify(stored, never()).asInputStream();
    verify(stored, never()).asBase64();
  }

  @Test
  void aDocumentRestoredForTheModelReadsItsContent() {
    final var agentDocument = knownDocument("hello");

    final var restored = restorer.restoreForModel(agentDocument);

    assertThat(restored.asByteArray()).isEqualTo("hello".getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void aDocumentRestoredForTheModelNamesTheAgentDocumentWhenTheStoreAnswers404() {
    final var stored = mock(Document.class);
    when(stored.asByteArray()).thenThrow(new ClientHttpException(404, "Not Found"));
    final var storedFactory = mock(DocumentFactory.class);
    when(storedFactory.resolve(any())).thenReturn(stored);
    final var agentDocument = knownDocument("hello");

    final var restored = new DocumentRestorer(storedFactory).restoreForModel(agentDocument);

    assertThatThrownBy(restored::asByteArray)
        .isInstanceOfSatisfying(
            AgentDocumentUnavailableException.class,
            e -> assertThat(e.documentId()).isEqualTo(agentDocument.id()));
  }

  private AgentDocument knownDocument(String content) {
    return AgentDocument.of(
        documentFactory.create(
            DocumentCreationRequest.from(content.getBytes(StandardCharsets.UTF_8)).build()),
        AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID));
  }
}
