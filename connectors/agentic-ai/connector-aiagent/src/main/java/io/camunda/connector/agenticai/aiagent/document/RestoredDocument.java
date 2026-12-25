/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.document;

import io.camunda.client.api.command.ClientHttpException;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentLinkParameters;
import io.camunda.connector.api.document.DocumentMetadata;
import io.camunda.connector.api.document.DocumentReference;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.function.Supplier;
import org.apache.commons.lang3.exception.ExceptionUtils;

/**
 * The document of an agent document that the model reads. It knows the id of its agent document. It
 * reads the content from the delegate and turns a failure whose cause chain holds a {@link
 * ClientHttpException} with the status 404 into an {@link AgentDocumentUnavailableException} that
 * names the agent document. It rethrows every other failure unchanged. The reference and the
 * metadata are those of the delegate, and reading them never touches the store.
 *
 * <p>Two documents are equal when they have the same agent document id and the same reference.
 */
final class RestoredDocument implements Document {

  private static final int NOT_FOUND = 404;

  private final AgentDocumentId id;
  private final Document delegate;

  RestoredDocument(AgentDocumentId id, Document delegate) {
    this.id = id;
    this.delegate = delegate;
  }

  AgentDocumentId id() {
    return id;
  }

  /**
   * Opens the content and closes it at once. It tells whether the document is in its store: the
   * store answers 404 when the content is opened.
   *
   * @throws AgentDocumentUnavailableException if the store answers 404
   */
  void probe() {
    try (var content = asInputStream()) {
      // opened to be closed at once
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Override
  public DocumentMetadata metadata() {
    return delegate.metadata();
  }

  @Override
  public String asBase64() {
    return read(delegate::asBase64);
  }

  @Override
  public InputStream asInputStream() {
    return read(delegate::asInputStream);
  }

  @Override
  public byte[] asByteArray() {
    return read(delegate::asByteArray);
  }

  @Override
  public DocumentReference reference() {
    return delegate.reference();
  }

  @Override
  public String generateLink(DocumentLinkParameters parameters) {
    return delegate.generateLink(parameters);
  }

  private <T> T read(Supplier<T> read) {
    try {
      return read.get();
    } catch (RuntimeException e) {
      final var httpException = ExceptionUtils.throwableOfType(e, ClientHttpException.class);
      if (httpException != null && httpException.code() == NOT_FOUND) {
        throw new AgentDocumentUnavailableException(id, e);
      }
      throw e;
    }
  }

  @Override
  public boolean equals(Object other) {
    return other instanceof RestoredDocument that
        && id.equals(that.id)
        && Objects.equals(reference(), that.reference());
  }

  @Override
  public int hashCode() {
    return Objects.hash(id, reference());
  }

  @Override
  public String toString() {
    return "RestoredDocument[" + id.value() + "]";
  }
}
