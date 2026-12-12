/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.document;

import java.util.Objects;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;

/**
 * Pure domain decision on whether the content of a document can be included in a model request
 * given the effective {@link DocumentContentCapabilities} (provider capabilities tightened by any
 * operator limits) and the document's reference metadata.
 *
 * <p>Performs no I/O: the decision inspects only the content type and size from metadata. When the
 * metadata carries no size ({@code null}), the size check passes without downloading the document.
 */
public sealed interface DocumentContentDecision
    permits DocumentContentDecision.Allowed,
        DocumentContentDecision.UnsupportedContentType,
        DocumentContentDecision.SizeLimitExceeded {

  /**
   * The document's content type is supported and its known size is within the effective limit.
   *
   * @param kind matched content kind
   * @param maxSizeBytes effective maximum size in bytes for {@code kind}
   */
  record Allowed(DocumentContentKind kind, long maxSizeBytes) implements DocumentContentDecision {
    public Allowed {
      Objects.requireNonNull(kind, "kind must not be null");
      if (maxSizeBytes <= 0) {
        throw new IllegalArgumentException(
            "maxSizeBytes must be positive, got: %d".formatted(maxSizeBytes));
      }
    }
  }

  /**
   * The document's content type is unset, unparseable, or not supported by the chat model provider.
   *
   * @param contentType raw content type from document metadata, or {@code null} when unset or blank
   */
  record UnsupportedContentType(@Nullable String contentType) implements DocumentContentDecision {
    public UnsupportedContentType {
      contentType = StringUtils.trimToNull(contentType);
    }
  }

  /**
   * The document's content type is supported, but its metadata size exceeds the effective limit for
   * its kind.
   *
   * @param kind matched content kind
   * @param contentType raw content type from document metadata
   * @param sizeBytes document size in bytes reported by metadata
   * @param maxSizeBytes effective maximum size in bytes for {@code kind}
   */
  record SizeLimitExceeded(
      DocumentContentKind kind, @Nullable String contentType, long sizeBytes, long maxSizeBytes)
      implements DocumentContentDecision {
    public SizeLimitExceeded {
      Objects.requireNonNull(kind, "kind must not be null");
      contentType = StringUtils.trimToNull(contentType);
      if (sizeBytes <= 0) {
        throw new IllegalArgumentException(
            "sizeBytes must be positive, got: %d".formatted(sizeBytes));
      }
      if (maxSizeBytes <= 0) {
        throw new IllegalArgumentException(
            "maxSizeBytes must be positive, got: %d".formatted(maxSizeBytes));
      }
      if (sizeBytes <= maxSizeBytes) {
        throw new IllegalArgumentException(
            "sizeBytes (%d) must exceed maxSizeBytes (%d)".formatted(sizeBytes, maxSizeBytes));
      }
    }
  }

  /**
   * Decides whether a document with the given metadata content type and size can be sent to a chat
   * model with {@code capabilities}.
   *
   * @param capabilities effective provider capabilities (including any operator limits)
   * @param contentType document content type from metadata, or {@code null} if unset
   * @param sizeBytes document size in bytes from metadata, or {@code null} if unknown
   */
  static DocumentContentDecision decide(
      DocumentContentCapabilities capabilities,
      @Nullable String contentType,
      @Nullable Long sizeBytes) {
    Objects.requireNonNull(capabilities, "capabilities must not be null");
    final var matched = capabilities.match(contentType);
    if (matched.isEmpty()) {
      return new UnsupportedContentType(contentType);
    }
    final var capability = matched.get();
    if (sizeBytes != null && sizeBytes > capability.maxSizeBytes()) {
      return new SizeLimitExceeded(
          capability.kind(), contentType, sizeBytes, capability.maxSizeBytes());
    }
    return new Allowed(capability.kind(), capability.maxSizeBytes());
  }

  /**
   * Decides whether {@code document}'s content can be sent to a chat model with {@code
   * capabilities}, reading only the reference metadata of {@code document} without downloading it.
   */
  static DocumentContentDecision decide(
      DocumentContentCapabilities capabilities, AgentDocument document) {
    Objects.requireNonNull(document, "document must not be null");
    final var descriptors = AgentDocument.Descriptors.of(document.reference());
    return decide(capabilities, descriptors.contentType(), descriptors.size());
  }
}
