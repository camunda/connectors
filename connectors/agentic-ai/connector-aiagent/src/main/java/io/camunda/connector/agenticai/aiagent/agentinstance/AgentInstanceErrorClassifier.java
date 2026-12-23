/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agentinstance;

import io.camunda.client.api.command.ClientHttpException;
import io.camunda.connector.agenticai.common.retry.ErrorClassifier;
import java.io.IOException;

/**
 * Classifies the errors of the agent-instance write endpoints (create, update, history items). The
 * first matching error in the cause chain decides: a {@link ClientHttpException} with the status
 * {@code 429} or {@code 5xx} is retryable, one with another {@code 4xx} status is permanent, and an
 * {@link IOException} is retryable. Any other error is permanent.
 *
 * <p>The write endpoints are {@code x-eventually-consistent: false}, so a {@code 404} means that
 * the referenced entity does not exist, not that it is not visible yet.
 */
public enum AgentInstanceErrorClassifier implements ErrorClassifier {
  INSTANCE;

  // Identity check guards against getCause() overrides that return the throwable itself
  @SuppressWarnings("ReferenceEquality")
  @Override
  public Decision classify(Throwable t) {
    Throwable current = t;
    while (current != null) {
      if (current instanceof ClientHttpException httpEx) {
        int status = httpEx.code();
        if (status == 429 || status >= 500) {
          return Decision.RETRYABLE;
        }
        if (status >= 400) {
          return Decision.PERMANENT;
        }
      }

      if (current instanceof IOException) {
        return Decision.RETRYABLE;
      }

      Throwable cause = current.getCause();
      if (cause == current) {
        break;
      }
      current = cause;
    }

    return Decision.PERMANENT;
  }
}
