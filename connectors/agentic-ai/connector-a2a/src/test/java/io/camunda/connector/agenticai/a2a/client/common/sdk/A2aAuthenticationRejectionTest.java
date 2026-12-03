/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.a2aproject.sdk.spec.A2AClientException;
import org.a2aproject.sdk.spec.A2AClientHTTPError;
import org.a2aproject.sdk.spec.APIKeySecurityScheme;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.HTTPAuthSecurityScheme;
import org.a2aproject.sdk.spec.SecurityScheme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class A2aAuthenticationRejectionTest {

  @ParameterizedTest
  @ValueSource(ints = {401, 403})
  void findsAnHttpRejectionInTheCauseChain(int status) {
    final var error =
        new A2AClientException(
            "call failed", new A2AClientHTTPError(status, "rejected", null, Map.of()));

    assertThat(A2aAuthenticationRejection.find(error))
        .contains(new A2aAuthenticationRejection("HTTP " + status));
  }

  @Test
  void ignoresOtherHttpErrors() {
    final var error =
        new A2AClientException(
            "call failed", new A2AClientHTTPError(500, "server error", null, Map.of()));

    assertThat(A2aAuthenticationRejection.find(error)).isEmpty();
  }

  @Test
  void findsAGrpcRejectionByTheSdkMessage() {
    assertThat(
            A2aAuthenticationRejection.find(
                new A2AClientException(
                    "gRPC error: " + A2aAuthenticationRejection.GRPC_UNAUTHENTICATED_MESSAGE)))
        .contains(new A2aAuthenticationRejection("gRPC UNAUTHENTICATED"));
    assertThat(
            A2aAuthenticationRejection.find(
                new A2AClientException(
                    "gRPC error: " + A2aAuthenticationRejection.GRPC_PERMISSION_DENIED_MESSAGE)))
        .contains(new A2aAuthenticationRejection("gRPC PERMISSION_DENIED"));
  }

  @Test
  void ignoresAnAgentErrorThatOnlyMentionsAuthentication() {
    final var error =
        new A2AClientException(
            "Authentication failed for CRM tool",
            new A2AClientHTTPError(500, "Authentication failed for CRM tool", null, Map.of()));

    assertThat(A2aAuthenticationRejection.find(error)).isEmpty();
    assertThat(
            A2aAuthenticationRejection.find(
                new A2AClientException("gRPC error: Authentication failed for CRM tool")))
        .isEmpty();
  }

  @Test
  void namesTheSecuritySchemesOfTheAgentCard() {
    final Map<String, SecurityScheme> schemes = new LinkedHashMap<>();
    schemes.put(
        "apiKey",
        APIKeySecurityScheme.builder()
            .location(APIKeySecurityScheme.Location.HEADER)
            .name("X-API-Key")
            .build());
    schemes.put("bearer", HTTPAuthSecurityScheme.builder().scheme("bearer").build());

    final var exception =
        new A2aAuthenticationRejection("HTTP 401")
            .toCallException(card(schemes), new RuntimeException("rejected"));

    assertThat(exception.getErrorCode()).isEqualTo("A2A_CLIENT_AUTHENTICATION_FAILED");
    assertThat(exception.getMessage())
        .isEqualTo(
            "The remote agent rejected the request (HTTP 401). The Agent Card declares these"
                + " security schemes: apiKey (API key in header 'X-API-Key'), bearer (HTTP"
                + " Bearer). Check the field 'Authentication'.");
  }

  @Test
  void statesThatTheAgentCardDeclaresNoSecuritySchemes() {
    final var exception =
        new A2aAuthenticationRejection("HTTP 403")
            .toCallException(card(Map.of()), new RuntimeException("rejected"));

    assertThat(exception.getMessage())
        .isEqualTo(
            "The remote agent rejected the request (HTTP 403). The Agent Card declares no"
                + " security schemes. Check the field 'Authentication'.");
  }

  private static A2aSdkAgentCard card(Map<String, SecurityScheme> schemes) {
    return new A2aSdkAgentCard(
        AgentCard.builder()
            .name("agent")
            .description("agent")
            .version("1.0.0")
            .capabilities(AgentCapabilities.builder().build())
            .defaultInputModes(List.of("text"))
            .defaultOutputModes(List.of("text"))
            .skills(List.of())
            .securitySchemes(schemes)
            .supportedInterfaces(List.of())
            .build());
  }
}
