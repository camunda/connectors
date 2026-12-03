/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.model.result;

import static io.camunda.connector.agenticai.a2a.client.common.A2aConstants.A2A_PROTOCOL_VERSION;

import io.camunda.connector.agenticai.common.annotation.AgenticAiRecord;
import org.jspecify.annotations.Nullable;

@AgenticAiRecord
public record A2aClientResponse(
    A2aResult result,
    String protocolVersion,
    @Nullable PushNotificationData pushNotificationData,
    @Nullable PollingData pollingData) {

  public static A2aClientResponseBuilder builder() {
    return new A2aClientResponseBuilder().protocolVersion(A2A_PROTOCOL_VERSION);
  }

  public record PushNotificationData(String token) {}

  public record PollingData(
      /*
       Task or message identifier or a unique generated identifier for the agent card.
       It is used primarily for message correlation by the A2A inbound polling connector.
      */
      String id) {}
}
