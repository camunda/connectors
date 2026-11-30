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

/**
 * The system prompt of a conversation.
 *
 * @param id the self-generated id of the message
 * @param content the content blocks of the message
 * @param metadata the metadata of the message
 */
@AgenticAiRecord
@JsonDeserialize(builder = SystemMessage.SystemMessageJacksonProxyBuilder.class)
public record SystemMessage(
    @RecordBuilder.Initializer(source = MessageUtil.class, value = "generateId") MessageId id,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Content> content,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, Object> metadata)
    implements SystemMessageBuilder.With, Message, ContentMessage {

  /**
   * A new builder for a system message.
   *
   * @return the builder
   */
  public static SystemMessageBuilder builder() {
    return SystemMessageBuilder.builder();
  }

  /** The builder that Jackson uses to deserialize a system message. */
  @JsonPOJOBuilder(withPrefix = "")
  public static class SystemMessageJacksonProxyBuilder extends SystemMessageBuilder {

    /** Creates the builder. */
    public SystemMessageJacksonProxyBuilder() {}
  }
}
