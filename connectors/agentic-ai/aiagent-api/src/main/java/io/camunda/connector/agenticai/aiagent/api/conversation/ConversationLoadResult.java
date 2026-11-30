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
 * Result of loading a conversation from a {@link ConversationSession}.
 *
 * @param messages the loaded messages, an unmodifiable copy
 */
public record ConversationLoadResult(List<Message> messages) {

  /**
   * Creates the result with an unmodifiable copy of the messages.
   *
   * @param messages the loaded messages
   * @throws NullPointerException if {@code messages} is {@code null} or contains {@code null}
   */
  public ConversationLoadResult {
    Objects.requireNonNull(messages, "messages must not be null");
    messages = List.copyOf(messages);
  }

  /**
   * Creates the result with the given messages.
   *
   * @param messages the loaded messages
   * @return the result
   */
  public static ConversationLoadResult of(List<Message> messages) {
    return new ConversationLoadResult(messages);
  }

  /**
   * The result for a conversation without messages.
   *
   * @return a result with an empty message list
   */
  public static ConversationLoadResult empty() {
    return new ConversationLoadResult(List.of());
  }
}
