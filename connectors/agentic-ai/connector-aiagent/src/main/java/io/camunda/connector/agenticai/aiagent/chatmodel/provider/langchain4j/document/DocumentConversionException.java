/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.document;

import org.jspecify.annotations.Nullable;

public class DocumentConversionException extends RuntimeException {

  public DocumentConversionException(String message) {
    super(message);
  }

  public DocumentConversionException(String message, @Nullable Throwable cause) {
    super(message, cause);
  }
}
