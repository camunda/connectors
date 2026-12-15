/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.common.retry;

@FunctionalInterface
public interface ErrorClassifier {

  Decision classify(Throwable t);

  /**
   * Returns a classifier that classifies every throwable as {@link Decision#RETRYABLE}. Use it when
   * the error type needs no distinction.
   */
  static ErrorClassifier onAllExceptions() {
    return t -> Decision.RETRYABLE;
  }

  enum Decision {
    RETRYABLE,
    PERMANENT;

    public boolean isRetryable() {
      return this == RETRYABLE;
    }
  }
}
