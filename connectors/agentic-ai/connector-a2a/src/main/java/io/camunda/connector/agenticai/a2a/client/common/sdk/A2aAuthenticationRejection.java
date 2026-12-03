/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk;

import static io.camunda.connector.agenticai.a2a.client.common.A2aErrorCodes.ERROR_CODE_A2A_CLIENT_AUTHENTICATION_FAILED;

import io.camunda.connector.api.error.ConnectorException;
import java.util.List;
import java.util.Optional;
import org.a2aproject.sdk.spec.A2AClientException;
import org.a2aproject.sdk.spec.A2AClientHTTPError;
import org.apache.commons.lang3.exception.ExceptionUtils;

/**
 * A call that the remote agent rejected with HTTP 401 or 403, or with gRPC UNAUTHENTICATED or
 * PERMISSION_DENIED.
 *
 * @param status the protocol status, for example {@code HTTP 401}
 */
record A2aAuthenticationRejection(String status) {

  // Copies of the SDK's A2AErrorMessages, the only text of a gRPC rejection.
  static final String GRPC_UNAUTHENTICATED_MESSAGE =
      "Authentication failed: Client credentials are missing or invalid";
  static final String GRPC_PERMISSION_DENIED_MESSAGE =
      "Authorization failed: Client does not have permission for the operation";

  /** Finds a rejection in the cause chain of an SDK error. */
  static Optional<A2aAuthenticationRejection> find(Throwable error) {
    final List<Throwable> chain = ExceptionUtils.getThrowableList(error);
    for (Throwable throwable : chain) {
      if (throwable instanceof A2AClientHTTPError httpError
          && (httpError.getCode() == 401 || httpError.getCode() == 403)) {
        return Optional.of(new A2aAuthenticationRejection("HTTP " + httpError.getCode()));
      }
    }
    for (Throwable throwable : chain) {
      if (throwable instanceof A2AClientException sdkError
          && sdkError.getCause() == null
          && sdkError.getMessage() != null) {
        if (sdkError.getMessage().endsWith(GRPC_UNAUTHENTICATED_MESSAGE)) {
          return Optional.of(new A2aAuthenticationRejection("gRPC UNAUTHENTICATED"));
        }
        if (sdkError.getMessage().endsWith(GRPC_PERMISSION_DENIED_MESSAGE)) {
          return Optional.of(new A2aAuthenticationRejection("gRPC PERMISSION_DENIED"));
        }
      }
    }
    return Optional.empty();
  }

  /** The error for a rejected protocol call, naming the security schemes of the Agent Card. */
  ConnectorException toCallException(A2aSdkAgentCard agentCard, Throwable cause) {
    return new ConnectorException(
        ERROR_CODE_A2A_CLIENT_AUTHENTICATION_FAILED,
        "The remote agent rejected the request (%s). %s Check the field 'Authentication'."
            .formatted(status, agentCard.describeSecuritySchemes()),
        cause);
  }

  /** The error for a rejected Agent Card request, when the security schemes are unknown. */
  ConnectorException toAgentCardException(Throwable cause) {
    return new ConnectorException(
        ERROR_CODE_A2A_CLIENT_AUTHENTICATION_FAILED,
        ("The remote agent rejected the Agent Card request (%s). The security schemes of the agent"
                + " are unknown. Check the fields 'Authentication' and 'Authenticate Agent Card"
                + " request'.")
            .formatted(status),
        cause);
  }
}
