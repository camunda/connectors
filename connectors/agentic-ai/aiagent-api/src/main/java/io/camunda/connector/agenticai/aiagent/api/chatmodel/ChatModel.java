/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.chatmodel;

/**
 * Per-provider chat model. One instance serves a single agent request across all of its
 * continuation rounds and must be closed once that request is done; a single {@link
 * #execute(ChatRequest)} invocation performs exactly one round-trip against the provider.
 */
public interface ChatModel extends AutoCloseable {

  /**
   * Sends the request to the provider and returns the result of this round-trip.
   *
   * @param request the execution context and the conversation to send
   * @return the assistant message and the metrics of the round-trip
   * @throws ChatModelRejectedException when the provider rejects the request for a known reason
   */
  ChatResult execute(ChatRequest request);

  /** Releases the resources of this chat model. It does not declare a checked exception. */
  @Override
  void close();
}
