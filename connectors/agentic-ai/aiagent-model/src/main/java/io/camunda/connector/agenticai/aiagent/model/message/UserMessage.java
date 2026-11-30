/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.message;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.common.annotation.AgenticAiRecord;
import io.soabase.recordbuilder.core.RecordBuilder;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * A message from the user side of the conversation.
 *
 * @param id the self-generated id of the message
 * @param name the name of the user, if any
 * @param content the content blocks of the message
 * @param metadata the metadata of the message
 */
@AgenticAiRecord
@JsonDeserialize(builder = UserMessage.UserMessageJacksonProxyBuilder.class)
public record UserMessage(
    @RecordBuilder.Initializer(source = MessageUtil.class, value = "generateId") MessageId id,
    @Nullable String name,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Content> content,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, Object> metadata)
    implements UserMessageBuilder.With, Message, ContentMessage {

  /**
   * Metadata key identifying a user message as containing documents extracted from tool call
   * results. For an agent instance that tracks its documents, this is the message that follows the
   * tool results with the documents whose content a tool asked for.
   */
  public static final String METADATA_TOOL_CALL_DOCUMENTS = "toolCallDocuments";

  /**
   * A new builder for a user message.
   *
   * @return the builder
   */
  public static UserMessageBuilder builder() {
    return UserMessageBuilder.builder();
  }

  /** The builder that Jackson uses to deserialize a user message. */
  @JsonPOJOBuilder(withPrefix = "")
  public static class UserMessageJacksonProxyBuilder extends UserMessageBuilder {

    /** Creates the builder. */
    public UserMessageJacksonProxyBuilder() {}
  }
}
