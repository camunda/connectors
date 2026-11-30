/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.message;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.util.Map;

/**
 * A message of the conversation. It is serialized with the discriminator {@code role}: {@code
 * system}, {@code assistant}, {@code user} or {@code tool_call_result}.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "role")
@JsonSubTypes({
  @JsonSubTypes.Type(value = SystemMessage.class, name = "system"),
  @JsonSubTypes.Type(value = AssistantMessage.class, name = "assistant"),
  @JsonSubTypes.Type(value = UserMessage.class, name = "user"),
  @JsonSubTypes.Type(value = ToolCallResultMessage.class, name = "tool_call_result"),
})
public interface Message {

  /**
   * Self-generated id (UUIDv7), independent of any provider id. Stable across persistence.
   *
   * @return the id of the message
   */
  MessageId id();

  /**
   * The metadata of the message.
   *
   * @return the metadata
   */
  Map<String, Object> metadata();
}
