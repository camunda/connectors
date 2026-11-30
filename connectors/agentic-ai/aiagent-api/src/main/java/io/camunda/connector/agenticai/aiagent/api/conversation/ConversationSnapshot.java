/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.conversation;

import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import java.util.List;
import java.util.Objects;

/**
 * Immutable snapshot of the windowed conversation sent to the LLM. Carries the filtered message
 * list and the tool definitions for this invocation.
 *
 * @param messages the messages to send, an unmodifiable copy
 * @param toolDefinitions the tool definitions to send, an unmodifiable copy
 */
public record ConversationSnapshot(List<Message> messages, List<ToolDefinition> toolDefinitions) {

  /**
   * Creates the snapshot with unmodifiable copies of both lists.
   *
   * @param messages the messages to send
   * @param toolDefinitions the tool definitions to send
   * @throws NullPointerException if a list is {@code null} or contains {@code null}
   */
  public ConversationSnapshot {
    Objects.requireNonNull(messages);
    Objects.requireNonNull(toolDefinitions);
    messages = List.copyOf(messages);
    toolDefinitions = List.copyOf(toolDefinitions);
  }

  /**
   * The snapshot with the given messages and the same tool definitions.
   *
   * @param messages the messages of the new snapshot
   * @return a new snapshot
   */
  public ConversationSnapshot withMessages(List<Message> messages) {
    return new ConversationSnapshot(messages, toolDefinitions);
  }
}
