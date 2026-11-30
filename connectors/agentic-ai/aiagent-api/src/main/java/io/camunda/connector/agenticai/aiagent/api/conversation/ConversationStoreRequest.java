/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.conversation;

import io.camunda.connector.agenticai.aiagent.model.message.Message;
import java.util.List;
import java.util.Objects;

/**
 * Request to store a conversation via {@link ConversationSession#storeMessages}.
 *
 * @param messages the full message list to store, an unmodifiable copy
 */
public record ConversationStoreRequest(List<Message> messages) {

  /**
   * Creates the request with an unmodifiable copy of the messages.
   *
   * @param messages the full message list to store
   * @throws NullPointerException if {@code messages} is {@code null} or contains {@code null}
   */
  public ConversationStoreRequest {
    Objects.requireNonNull(messages, "messages must not be null");
    messages = List.copyOf(messages);
  }

  /**
   * Creates the request with the given messages.
   *
   * @param messages the full message list to store
   * @return the request
   */
  public static ConversationStoreRequest of(List<Message> messages) {
    return new ConversationStoreRequest(messages);
  }
}
