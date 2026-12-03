/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk;

import java.util.Map;
import java.util.stream.Collectors;
import org.a2aproject.sdk.spec.APIKeySecurityScheme;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.HTTPAuthSecurityScheme;
import org.a2aproject.sdk.spec.MutualTLSSecurityScheme;
import org.a2aproject.sdk.spec.OAuth2SecurityScheme;
import org.a2aproject.sdk.spec.OpenIdConnectSecurityScheme;
import org.a2aproject.sdk.spec.SecurityScheme;
import org.apache.commons.lang3.StringUtils;

/**
 * Opaque handle to an Agent Card of the A2A SDK. It lets code outside of the SDK adapter package
 * pass an Agent Card from the fetcher to the client factory without depending on the SDK types.
 */
public final class A2aSdkAgentCard {

  private final AgentCard sdkAgentCard;

  A2aSdkAgentCard(AgentCard sdkAgentCard) {
    this.sdkAgentCard = sdkAgentCard;
  }

  AgentCard sdkAgentCard() {
    return sdkAgentCard;
  }

  public String name() {
    return sdkAgentCard.name();
  }

  /**
   * Describes the security schemes that the card declares, for example {@code The Agent Card
   * declares these security schemes: bearerAuth (HTTP Bearer).}
   */
  String describeSecuritySchemes() {
    final Map<String, SecurityScheme> schemes = sdkAgentCard.securitySchemes();
    if (schemes == null || schemes.isEmpty()) {
      return "The Agent Card declares no security schemes.";
    }
    return schemes.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .map(entry -> entry.getKey() + " (" + describe(entry.getValue()) + ")")
        .collect(Collectors.joining(", ", "The Agent Card declares these security schemes: ", "."));
  }

  private static String describe(SecurityScheme scheme) {
    return switch (scheme) {
      case APIKeySecurityScheme apiKey ->
          "API key in %s '%s'".formatted(apiKey.location().asString(), apiKey.name());
      case HTTPAuthSecurityScheme http -> "HTTP " + StringUtils.capitalize(http.scheme());
      case OAuth2SecurityScheme ignored -> "OAuth 2.0";
      case OpenIdConnectSecurityScheme ignored -> "OpenID Connect";
      case MutualTLSSecurityScheme ignored -> "mutual TLS";
    };
  }
}
