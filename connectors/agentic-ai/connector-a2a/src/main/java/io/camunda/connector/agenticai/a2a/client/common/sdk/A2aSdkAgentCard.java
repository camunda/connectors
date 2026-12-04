/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk;

import java.util.Map;
import java.util.stream.Collectors;
import org.a2aproject.sdk.spec.AgentCard;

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
   * declares these security schemes: bearerAuth.}
   */
  String describeSecuritySchemes() {
    final Map<String, ?> schemes = sdkAgentCard.securitySchemes();
    if (schemes == null || schemes.isEmpty()) {
      return "The Agent Card declares no security schemes.";
    }
    return schemes.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .map(Map.Entry::getKey)
        .collect(Collectors.joining(", ", "The Agent Card declares these security schemes: ", "."));
  }
}
