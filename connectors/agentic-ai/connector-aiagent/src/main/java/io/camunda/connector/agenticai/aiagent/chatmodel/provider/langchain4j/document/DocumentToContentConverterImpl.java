/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.document;

import dev.langchain4j.data.image.Image;
import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.PdfFileContent;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.pdf.PdfFile;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentContentCapabilities;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentContentKind;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentMetadata;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;
import org.apache.commons.lang3.StringUtils;

/**
 * Converts a Camunda {@link Document} to a LangChain4j {@link Content} object to be used in user
 * messages.
 *
 * <p>Document classification reads from {@link #DOCUMENT_CONTENT_CAPABILITIES}, the same
 * declaration exposed by {@code LangChain4JChatModel#documentContentCapabilities()}.
 */
public class DocumentToContentConverterImpl implements DocumentToContentConverter {

  /**
   * Document content capabilities for the LangChain4j bridge: matches {@link
   * DocumentContentCapabilities#defaults()} (text, PDF, and images).
   */
  public static final DocumentContentCapabilities DOCUMENT_CONTENT_CAPABILITIES =
      DocumentContentCapabilities.defaults();

  @Override
  public Content convert(Document camundaDocument) {
    final var rawContentType = requireContentType(camundaDocument);
    final var kind = DOCUMENT_CONTENT_CAPABILITIES.classify(rawContentType).orElse(null);

    if (DocumentContentKind.TEXT.equals(kind)) {
      return new TextContent(new String(camundaDocument.asByteArray(), StandardCharsets.UTF_8));
    }

    if (DocumentContentKind.PDF.equals(kind)) {
      return PdfFileContent.from(PdfFile.builder().base64Data(camundaDocument.asBase64()).build());
    }

    if (DocumentContentKind.IMAGE.equals(kind)) {
      final var normalized =
          Objects.requireNonNull(DocumentContentCapabilities.normalizeMimeType(rawContentType));
      return ImageContent.from(
          Image.builder().mimeType(normalized).base64Data(camundaDocument.asBase64()).build(),
          ImageContent.DetailLevel.AUTO);
    }

    throw new DocumentConversionException(
        "Unsupported content type '%s' for document with reference '%s'"
            .formatted(rawContentType, camundaDocument.reference()));
  }

  private static String requireContentType(Document camundaDocument) {
    return Optional.ofNullable(camundaDocument.metadata())
        .map(DocumentMetadata::getContentType)
        .filter(StringUtils::isNotBlank)
        .orElseThrow(() ->
            new DocumentConversionException(
                "Content type is unset for document with reference '%s'"
                    .formatted(camundaDocument.reference())));
  }
}
