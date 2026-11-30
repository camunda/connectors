/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.chatmodel;

import io.camunda.connector.agenticai.aiagent.model.AgentMetrics;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;

/**
 * The outcome of a single round-trip performed by a {@link ChatModel}: the assistant message
 * produced for the round and its metrics ({@code modelCalls}, {@code tokenUsage}, {@code
 * toolCalls}, and the measured {@code executionTime}).
 */
public sealed interface ChatResult {

  /**
   * The assistant message that the provider produced in this round-trip.
   *
   * @return the assistant message
   */
  AssistantMessage assistantMessage();

  /**
   * The metrics of this round-trip.
   *
   * @return the metrics
   */
  AgentMetrics metrics();

  /**
   * The round-trip finished the agent's turn; no further model call is needed for it.
   *
   * @param assistantMessage the assistant message of the round-trip
   * @param metrics the metrics of the round-trip
   */
  record Completed(AssistantMessage assistantMessage, AgentMetrics metrics) implements ChatResult {}

  /**
   * The provider paused mid-turn (e.g. Anthropic's {@code pause_turn} stop reason) and must be
   * called again — without new user/tool input — to continue producing the same logical turn.
   *
   * @param assistantMessage the assistant message of the round-trip
   * @param metrics the metrics of the round-trip
   */
  record Continuation(AssistantMessage assistantMessage, AgentMetrics metrics)
      implements ChatResult {}
}
