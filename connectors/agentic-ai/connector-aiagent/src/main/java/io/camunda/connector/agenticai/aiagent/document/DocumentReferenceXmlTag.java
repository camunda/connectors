/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.document;

import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentMetadata;
import io.camunda.connector.api.document.DocumentReference.CamundaDocumentReference;
import io.camunda.connector.api.document.DocumentReference.ExternalDocumentReference;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.text.StringEscapeUtils;
import org.jspecify.annotations.Nullable;

/**
 * A self-closing XML tag that labels a document, e.g.:
 *
 * <pre>{@code
 * <doc toolName="search" toolCallId="call_abc" documentId="25ece9fa-aeea-..." storeId="in-memory" contentType="application/pdf" fileName="report.pdf" />
 * }</pre>
 *
 * <p>The attribute names are the JSON field names of a serialized document reference. Blank and
 * null attributes are omitted. Only {@link CamundaDocumentReferenceXmlTag} has {@code contentType}
 * and {@code fileName}.
 */
public sealed interface DocumentReferenceXmlTag {

  @Nullable String toolCallId();

  @Nullable String toolName();

  String toXml();

  /**
   * Creates a tag from a document and its tool call context. Dispatches on the {@link Document}'s
   * reference type:
   *
   * <ul>
   *   <li>{@link CamundaDocumentReference} → {@link CamundaDocumentReferenceXmlTag}
   *   <li>{@link ExternalDocumentReference} → {@link ExternalDocumentReferenceXmlTag}
   *   <li>any other reference type (including inline) → {@link GenericDocumentReferenceXmlTag}
   * </ul>
   */
  static DocumentReferenceXmlTag from(
      Document document, @Nullable String toolCallId, @Nullable String toolName) {
    return switch (document.reference()) {
      case CamundaDocumentReference ref -> {
        // Camunda references carry metadata in-memory, so reading it back here is free.
        final DocumentMetadata md = document.metadata();
        yield new CamundaDocumentReferenceXmlTag(
            toolCallId,
            toolName,
            ref.getDocumentId(),
            ref.getStoreId(),
            md != null ? md.getContentType() : null,
            md != null ? md.getFileName() : null);
      }
      case ExternalDocumentReference ref ->
          new ExternalDocumentReferenceXmlTag(toolCallId, toolName, ref.url(), ref.name());
      case null, default -> new GenericDocumentReferenceXmlTag(toolCallId, toolName);
    };
  }

  /** Creates a tag from a document without tool call context. */
  static DocumentReferenceXmlTag from(Document document) {
    return from(document, null, null);
  }

  record CamundaDocumentReferenceXmlTag(
      @Nullable String toolCallId,
      @Nullable String toolName,
      String documentId,
      @Nullable String storeId,
      @Nullable String contentType,
      @Nullable String fileName)
      implements DocumentReferenceXmlTag {

    @Override
    public String toXml() {
      var attributes = new LinkedHashMap<String, String>();
      attributes.put("toolName", toolName);
      attributes.put("toolCallId", toolCallId);
      attributes.put("documentId", documentId);
      attributes.put("storeId", storeId);
      attributes.put("contentType", contentType);
      attributes.put("fileName", fileName);
      return renderTag(attributes);
    }
  }

  record ExternalDocumentReferenceXmlTag(
      @Nullable String toolCallId, @Nullable String toolName, String url, @Nullable String name)
      implements DocumentReferenceXmlTag {

    @Override
    public String toXml() {
      var attributes = new LinkedHashMap<String, String>();
      attributes.put("toolName", toolName);
      attributes.put("toolCallId", toolCallId);
      attributes.put("url", url);
      attributes.put("name", name);
      return renderTag(attributes);
    }
  }

  record GenericDocumentReferenceXmlTag(@Nullable String toolCallId, @Nullable String toolName)
      implements DocumentReferenceXmlTag {

    @Override
    public String toXml() {
      var attributes = new LinkedHashMap<String, String>();
      attributes.put("toolName", toolName);
      attributes.put("toolCallId", toolCallId);
      return renderTag(attributes);
    }
  }

  private static String renderTag(Map<String, String> attributes) {
    var sb = new StringBuilder("<doc");
    attributes.forEach((name, value) -> appendAttribute(sb, name, value));
    sb.append(" />");
    return sb.toString();
  }

  private static void appendAttribute(StringBuilder sb, String name, String value) {
    if (StringUtils.isNotBlank(value)) {
      sb.append(" %s=\"%s\"".formatted(name, StringEscapeUtils.escapeXml10(value)));
    }
  }
}
