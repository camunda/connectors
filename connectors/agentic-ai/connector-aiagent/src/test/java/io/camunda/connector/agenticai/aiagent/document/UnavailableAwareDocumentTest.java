/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import io.camunda.client.api.command.ClientHttpException;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentLinkParameters;
import io.camunda.connector.api.document.DocumentMetadata;
import io.camunda.connector.api.document.DocumentReference;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class UnavailableAwareDocumentTest {

  private static final AgentDocumentId ID = AgentDocumentId.of("doc_000000000001");

  private final Document delegate = mock(Document.class);
  private final UnavailableAwareDocument document = new UnavailableAwareDocument(ID, delegate);

  private static ClientHttpException notFound() {
    return new ClientHttpException(404, "Not Found");
  }

  @Test
  void readsTheContentOfTheDelegate() throws IOException {
    when(delegate.asByteArray()).thenReturn(new byte[] {1, 2});
    when(delegate.asBase64()).thenReturn("AQI=");
    when(delegate.asInputStream()).thenReturn(new ByteArrayInputStream(new byte[] {1, 2}));

    assertThat(document.asByteArray()).containsExactly(1, 2);
    assertThat(document.asBase64()).isEqualTo("AQI=");
    try (var stream = document.asInputStream()) {
      assertThat(stream.readAllBytes()).containsExactly(1, 2);
    }
  }

  @Test
  void passesTheReferenceTheMetadataAndTheLinkThroughWithoutReadingTheContent() {
    final var reference = mock(DocumentReference.class);
    final var metadata = mock(DocumentMetadata.class);
    final var parameters = mock(DocumentLinkParameters.class);
    when(delegate.reference()).thenReturn(reference);
    when(delegate.metadata()).thenReturn(metadata);
    when(delegate.generateLink(parameters)).thenReturn("https://link");

    assertThat(document.reference()).isSameAs(reference);
    assertThat(document.metadata()).isSameAs(metadata);
    assertThat(document.generateLink(parameters)).isEqualTo("https://link");
    verify(delegate, never()).asByteArray();
    verify(delegate, never()).asBase64();
    verify(delegate, never()).asInputStream();
  }

  @ParameterizedTest
  @ValueSource(strings = {"asByteArray", "asBase64", "asInputStream"})
  void aNotFoundNamesTheAgentDocument(String read) {
    final var failure = notFound();
    when(delegate.asByteArray()).thenThrow(failure);
    when(delegate.asBase64()).thenThrow(failure);
    when(delegate.asInputStream()).thenThrow(failure);

    assertThatThrownBy(() -> readWith(read))
        .isInstanceOfSatisfying(
            AgentDocumentUnavailableException.class,
            e -> {
              assertThat(e.documentId()).isEqualTo(ID);
              assertThat(e).hasCause(failure);
            });
  }

  @Test
  void aNotFoundAnywhereInTheCauseChainNamesTheAgentDocument() {
    when(delegate.asByteArray())
        .thenThrow(
            new IllegalStateException(
                "Failed to read document content", new CompletionException(notFound())));

    assertThatThrownBy(document::asByteArray)
        .isInstanceOfSatisfying(
            AgentDocumentUnavailableException.class, e -> assertThat(e.documentId()).isEqualTo(ID));
  }

  @Test
  void anotherStatusPropagatesUnchanged() {
    final var failure = new ClientHttpException(500, "Server Error");
    when(delegate.asByteArray()).thenThrow(failure);

    assertThatThrownBy(document::asByteArray).isSameAs(failure);
  }

  @Test
  void anotherFailurePropagatesUnchanged() {
    final var failure = new IllegalStateException("connection reset");
    when(delegate.asByteArray()).thenThrow(failure);

    assertThatThrownBy(document::asByteArray).isSameAs(failure);
  }

  @Test
  void probeOpensTheContentAndClosesItAtOnce() throws IOException {
    final var stream = mock(InputStream.class);
    when(delegate.asInputStream()).thenReturn(stream);

    document.probe();

    verify(stream).close();
    verifyNoMoreInteractions(stream);
    verify(delegate, never()).asByteArray();
  }

  @Test
  void probeOfAMissingDocumentNamesTheAgentDocument() {
    when(delegate.asInputStream()).thenThrow(notFound());

    assertThatThrownBy(document::probe)
        .isInstanceOfSatisfying(
            AgentDocumentUnavailableException.class, e -> assertThat(e.documentId()).isEqualTo(ID));
  }

  @Test
  void probeFailureThatIsNotAMissingDocumentPropagatesUnchanged() {
    final var failure = new ClientHttpException(503, "Unavailable");
    when(delegate.asInputStream()).thenThrow(failure);

    assertThatThrownBy(document::probe).isSameAs(failure);
  }

  @Test
  void twoDocumentsAreEqualWithTheSameIdAndReference() {
    final var reference = mock(DocumentReference.class);
    final var other = mock(Document.class);
    when(delegate.reference()).thenReturn(reference);
    when(other.reference()).thenReturn(reference);

    assertThat(document).isEqualTo(new UnavailableAwareDocument(ID, other));
    assertThat(document).hasSameHashCodeAs(new UnavailableAwareDocument(ID, other));
    assertThat(document)
        .isNotEqualTo(new UnavailableAwareDocument(AgentDocumentId.of("doc_000000000002"), other));
    when(other.reference()).thenReturn(mock(DocumentReference.class));
    assertThat(document).isNotEqualTo(new UnavailableAwareDocument(ID, other));
    verifyNoInteractionsWithTheContent();
  }

  private void verifyNoInteractionsWithTheContent() {
    verify(delegate, never()).asByteArray();
    verify(delegate, never()).asInputStream();
  }

  private void readWith(String read) {
    final Consumer<UnavailableAwareDocument> reader =
        switch (read) {
          case "asByteArray" -> UnavailableAwareDocument::asByteArray;
          case "asBase64" -> UnavailableAwareDocument::asBase64;
          default -> UnavailableAwareDocument::asInputStream;
        };
    reader.accept(document);
  }
}
