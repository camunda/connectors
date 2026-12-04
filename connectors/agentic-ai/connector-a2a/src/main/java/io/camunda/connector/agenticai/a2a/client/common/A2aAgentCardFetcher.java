/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common;

import io.camunda.connector.agenticai.a2a.client.common.model.A2aConnectionConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.A2aAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aAgentCard;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkAgentCard;

/**
 * Fetches the Agent Card of a remote agent. The {@code authentication} authenticates the Agent Card
 * request; pass {@code NoAuthentication} for a public Agent Card.
 */
public interface A2aAgentCardFetcher {
  A2aAgentCard fetchAgentCard(
      A2aConnectionConfiguration connection, A2aAuthentication authentication);

  A2aSdkAgentCard fetchAgentCardRaw(
      A2aConnectionConfiguration connection, A2aAuthentication authentication);

  /** Fetches the public Agent Card for polling, which has no authentication configuration. */
  A2aSdkAgentCard fetchAgentCardForPolling(A2aConnectionConfiguration connection);
}
