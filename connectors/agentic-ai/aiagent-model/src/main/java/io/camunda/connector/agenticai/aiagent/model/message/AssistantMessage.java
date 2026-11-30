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
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.common.annotation.AgenticAiRecord;
import io.soabase.recordbuilder.core.RecordBuilder;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * A message the model returned.
 *
 * @param id the self-generated id of the message
 * @param content the content blocks of the message
 * @param toolCalls the tool calls the model asked for
 * @param modelId the id of the model that returned the message, if known
 * @param messageId the id the provider gave the message, if any
 * @param stopReason why the model stopped, if known
 * @param metadata the metadata of the message
 */
@AgenticAiRecord
@JsonDeserialize(builder = AssistantMessage.AssistantMessageJacksonProxyBuilder.class)
public record AssistantMessage(
    @RecordBuilder.Initializer(source = MessageUtil.class, value = "generateId") MessageId id,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Content> content,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ToolCall> toolCalls,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String modelId,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String messageId,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable StopReason stopReason,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable Map<String, Object> metadata)
    implements AssistantMessageBuilder.With, Message, ContentMessage {

  /**
   * Whether the message holds tool calls.
   *
   * @return {@code true} if {@code toolCalls} is not {@code null} and not empty
   */
  public boolean hasToolCalls() {
    return toolCalls != null && !toolCalls.isEmpty();
  }

  /**
   * A new builder for an assistant message.
   *
   * @return the builder
   */
  public static AssistantMessageBuilder builder() {
    return AssistantMessageBuilder.builder();
  }

  /** The builder that Jackson uses to deserialize an assistant message. */
  @JsonPOJOBuilder(withPrefix = "")
  public static class AssistantMessageJacksonProxyBuilder extends AssistantMessageBuilder {

    /** Creates the builder. */
    public AssistantMessageJacksonProxyBuilder() {}
  }
}
