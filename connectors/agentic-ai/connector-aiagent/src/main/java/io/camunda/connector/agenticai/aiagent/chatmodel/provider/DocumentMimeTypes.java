/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider;

import static io.camunda.connector.agenticai.aiagent.agent.AgentErrorCodes.ERROR_CODE_FAILED_MODEL_CALL;

import io.camunda.connector.agenticai.aiagent.model.document.DocumentContentCapabilities;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentContentKind;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.error.ConnectorException;
import java.util.Locale;
import org.apache.hc.core5.http.ContentType;
import org.jspecify.annotations.Nullable;

/**
 * MIME-type primitives shared by native providers' document content-type handling. Classification
 * delegates to {@link DocumentContentCapabilities} so the standard MIME-type rules have a single
 * source of truth.
 */
public final class DocumentMimeTypes {

  private DocumentMimeTypes() {}

  /**
   * A document's content type. Throws a {@link ConnectorException} if it's unset or blank, naming
   * the actual problem instead of failing classification on a made-up value later.
   */
  public static String requireContentType(Document document) {
    final var metadata = document.metadata();
    final var type = metadata != null ? metadata.getContentType() : null;
    if (type == null || type.isBlank()) {
      throw new ConnectorException(
          ERROR_CODE_FAILED_MODEL_CALL,
          "Content type is unset for document with reference '%s'".formatted(document.reference()));
    }
    return type;
  }

  /** Parses a raw content-type header, or returns {@code null} if it is blank or unparseable. */
  public static @Nullable ContentType parse(String contentType) {
    if (contentType.isBlank()) {
      return null;
    }
    try {
      return ContentType.parse(contentType.trim().toLowerCase(Locale.ROOT));
    } catch (RuntimeException e) {
      return null;
    }
  }

  /** Whether {@code contentType} is one of the natively supported image formats. */
  public static boolean isImage(ContentType contentType) {
    return DocumentContentCapabilities.defaults()
        .classify(contentType.getMimeType())
        .filter(DocumentContentKind.IMAGE::equals)
        .isPresent();
  }

  /** Whether {@code contentType} is PDF. */
  public static boolean isPdf(ContentType contentType) {
    return DocumentContentCapabilities.defaults()
        .classify(contentType.getMimeType())
        .filter(DocumentContentKind.PDF::equals)
        .isPresent();
  }

  /**
   * Whether {@code contentType} should be treated as text: {@code text/*}, JSON/XML/YAML, or a
   * structured syntax suffix ({@code +json}/{@code +xml}/{@code +yaml}).
   */
  public static boolean isTextIsh(ContentType contentType) {
    return DocumentContentCapabilities.defaults()
        .classify(contentType.getMimeType())
        .filter(DocumentContentKind.TEXT::equals)
        .isPresent();
  }
}
