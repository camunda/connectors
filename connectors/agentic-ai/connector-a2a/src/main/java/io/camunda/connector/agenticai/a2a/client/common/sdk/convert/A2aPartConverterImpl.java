/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.convert;

import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aDataPart;
import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aDocumentPart;
import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aPart;
import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aTextPart;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentFactory;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import org.a2aproject.sdk.spec.DataPart;
import org.a2aproject.sdk.spec.FilePart;
import org.a2aproject.sdk.spec.FileWithBytes;
import org.a2aproject.sdk.spec.FileWithUri;
import org.a2aproject.sdk.spec.Part;
import org.a2aproject.sdk.spec.TextPart;

public class A2aPartConverterImpl implements A2aPartConverter {

  private final DocumentFactory documentFactory;

  public A2aPartConverterImpl(DocumentFactory documentFactory) {
    this.documentFactory = documentFactory;
  }

  @Override
  public A2aPart convert(Part<?> part) {
    return switch (part) {
      case TextPart textPart -> new A2aTextPart(textPart.text(), textPart.metadata());
      case DataPart dataPart -> {
        final var data = dataPart.data();
        if (data == null) {
          throw new RuntimeException("Data part without data is not supported.");
        }
        yield new A2aDataPart(data, dataPart.metadata());
      }
      case FilePart filePart -> convertFile(filePart);
      default -> throw new RuntimeException("Unsupported part type: " + part.getClass().getName());
    };
  }

  private A2aPart convertFile(FilePart filePart) {
    return switch (filePart.file()) {
      // a raw part becomes a Camunda document with its media type and file name
      case FileWithBytes bytes ->
          new A2aDocumentPart(
              documentFactory.create(
                  DocumentCreationRequest.from(Base64.getDecoder().decode(bytes.bytes()))
                      .contentType(bytes.mimeType())
                      .fileName(bytes.name())
                      .build()),
              filePart.metadata());
      // a url part passes through as a URL, the connector does not download it
      case FileWithUri uri -> new A2aDataPart(urlData(uri), filePart.metadata());
      default ->
          throw new RuntimeException(
              "Unsupported file content: " + filePart.file().getClass().getName());
    };
  }

  private static Map<String, Object> urlData(FileWithUri uri) {
    final var data = new LinkedHashMap<String, Object>();
    data.put("url", uri.uri());
    if (uri.name() != null) {
      data.put("filename", uri.name());
    }
    if (uri.mimeType() != null) {
      data.put("mediaType", uri.mimeType());
    }
    return data;
  }
}
