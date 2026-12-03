/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.convert;

import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aDataPart;
import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aPart;
import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aTextPart;
import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aUrlPart;
import org.a2aproject.sdk.spec.DataPart;
import org.a2aproject.sdk.spec.FilePart;
import org.a2aproject.sdk.spec.FileWithUri;
import org.a2aproject.sdk.spec.Part;
import org.a2aproject.sdk.spec.TextPart;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class A2aPartConverterImpl implements A2aPartConverter {

  private static final Logger LOGGER = LoggerFactory.getLogger(A2aPartConverterImpl.class);

  @Override
  public @Nullable A2aPart convert(Part<?> part) {
    return switch (part) {
      case TextPart textPart ->
          new A2aTextPart(textPart.text(), textPart.mediaType(), textPart.metadata());
      case DataPart dataPart -> {
        if (dataPart.data() == null) {
          yield skip("data part without data");
        }
        yield new A2aDataPart(dataPart.data(), dataPart.mediaType(), dataPart.metadata());
      }
      case FilePart filePart when filePart.file() instanceof FileWithUri file ->
          new A2aUrlPart(file.uri(), file.mimeType(), file.name(), filePart.metadata());
      case FilePart ignored -> skip("raw file part");
      default -> skip(part.getClass().getName());
    };
  }

  private static @Nullable A2aPart skip(String partKind) {
    LOGGER.warn("Skipping unsupported A2A part: {}", partKind);
    return null;
  }
}
