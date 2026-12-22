/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.pagerduty;

import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.error.ConnectorExceptionBuilder;
import io.camunda.connector.api.error.ConnectorRetryException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Adds PagerDuty's own error message to a failed call. The error code stays the HTTP status, such
 * as {@code 404}, and the error variables keep the response, as with the REST connector, so error
 * expressions can branch on them.
 */
final class PagerDutyErrors {

  private PagerDutyErrors() {}

  static ConnectorException from(ConnectorException e) {
    String detail = pagerDutyMessage(e.getErrorVariables());
    if (detail == null) {
      return e;
    }
    return new ConnectorExceptionBuilder()
        .errorCode(e.getErrorCode())
        .message("PagerDuty returned " + e.getErrorCode() + ": " + detail)
        .cause(e)
        .errorVariables(e.getErrorVariables())
        .build();
  }

  /**
   * Whether PagerDuty may have applied the request despite the error: a server error, a timeout or
   * a lost connection. A client error other than 408 means PagerDuty rejected it.
   */
  static boolean mayHaveBeenApplied(ConnectorException e) {
    try {
      int status = Integer.parseInt(e.getErrorCode());
      return status >= 500 || status == 408;
    } catch (NumberFormatException notAnHttpStatus) {
      return true;
    }
  }

  /**
   * Fails the job without retries, so a write that PagerDuty may have applied is not repeated. The
   * incident shows the error, and the process can be retried once someone has checked PagerDuty.
   */
  static ConnectorRetryException notRetried(ConnectorException e) {
    ConnectorException detailed = from(e);
    return ConnectorRetryException.builder()
        .errorCode(e.getErrorCode())
        .message(
            detailed.getMessage()
                + ". Not retried: PagerDuty may have applied the request, so check PagerDuty"
                + " before retrying.")
        .errorVariables(e.getErrorVariables())
        .retries(0)
        .cause(e)
        .build();
  }

  /**
   * Reads PagerDuty's error body, {@code {"error": {"message": "...", "errors": ["..."]}}}, as the
   * message and the reasons in brackets. Null when the response has no such body.
   */
  static String pagerDutyMessage(Map<String, Object> errorVariables) {
    if (errorVariables == null
        || !(errorVariables.get("response") instanceof Map<?, ?> response)
        || !(response.get("body") instanceof Map<?, ?> body)
        || !(body.get("error") instanceof Map<?, ?> error)) {
      return null;
    }
    String message = error.get("message") instanceof String s && !s.isBlank() ? s : null;
    String reasons =
        error.get("errors") instanceof List<?> errors
            ? errors.stream()
                .filter(Objects::nonNull)
                .map(String::valueOf)
                .filter(reason -> !reason.isBlank())
                .collect(Collectors.joining("; "))
            : "";
    if (message == null) {
      return reasons.isEmpty() ? null : reasons;
    }
    return reasons.isEmpty() ? message : message + " (" + reasons + ")";
  }
}
