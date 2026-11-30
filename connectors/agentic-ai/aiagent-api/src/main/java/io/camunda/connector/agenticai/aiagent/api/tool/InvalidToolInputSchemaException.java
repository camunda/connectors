/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.tool;

/**
 * Thrown when the input schema of a tool cannot be used to check arguments, for example because it
 * refers to a definition that does not exist or holds an invalid regular expression. The message
 * names the schema error. The message appears in the incident of the job, so it must hold no
 * secrets.
 */
public class InvalidToolInputSchemaException extends RuntimeException {

  public InvalidToolInputSchemaException(String message) {
    super(message);
  }

  public InvalidToolInputSchemaException(String message, Throwable cause) {
    super(message, cause);
  }
}
