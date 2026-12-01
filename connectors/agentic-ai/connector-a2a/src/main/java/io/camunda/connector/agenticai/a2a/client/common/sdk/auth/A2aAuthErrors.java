/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.auth;

import static io.camunda.connector.agenticai.a2a.client.common.A2aErrorCodes.ERROR_CODE_A2A_CLIENT_AUTHENTICATION_REJECTED;

import io.camunda.connector.api.error.ConnectorException;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.SecurityScheme;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.jspecify.annotations.Nullable;

/**
 * Turns a rejected call into an error that names the security schemes of the Agent Card. The SDK
 * reports HTTP 401 and gRPC UNAUTHENTICATED as "Authentication failed", and HTTP 403 and gRPC
 * PERMISSION_DENIED as "Authorization failed".
 */
public final class A2aAuthErrors {

  private static final String AUTHENTICATION_FAILED = "Authentication failed";
  private static final String AUTHORIZATION_FAILED = "Authorization failed";

  private A2aAuthErrors() {}

  /** Describes the security schemes of the card, for example {@code bearerAuth (http Bearer)}. */
  public static String describeSchemes(AgentCard card) {
    final Map<String, SecurityScheme> schemes = card.securitySchemes();
    if (schemes == null || schemes.isEmpty()) {
      return "The agent card declares no security schemes.";
    }
    return "The agent card declares these security schemes: "
        + schemes.entrySet().stream()
            .map(e -> e.getKey() + " (" + e.getValue().type() + ")")
            .collect(Collectors.joining(", "))
        + ".";
  }

  /**
   * Returns a connector error when the cause chain holds a rejected authentication or
   * authorization, and {@code null} otherwise.
   */
  public static @Nullable ConnectorException translate(
      Throwable error, @Nullable String schemesDescription) {
    final var messages =
        ExceptionUtils.getThrowableList(error).stream()
            .map(Throwable::getMessage)
            .filter(Objects::nonNull)
            .toList();
    final var unauthenticated = messages.stream().anyMatch(m -> m.contains(AUTHENTICATION_FAILED));
    final var unauthorized = messages.stream().anyMatch(m -> m.contains(AUTHORIZATION_FAILED));
    if (!unauthenticated && !unauthorized) {
      return null;
    }
    return new ConnectorException(
        ERROR_CODE_A2A_CLIENT_AUTHENTICATION_REJECTED,
        "The remote agent rejected the call (%s). %s Check the authentication of the A2A client."
            .formatted(
                unauthenticated
                    ? "HTTP 401, credentials missing or invalid"
                    : "HTTP 403, no permission",
                schemesDescription == null ? "" : schemesDescription),
        error);
  }

  /** Whether the cause chain holds a rejected authentication or authorization. */
  public static boolean isRejected(Throwable error) {
    return translate(error, null) != null;
  }
}
