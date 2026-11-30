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
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.common.annotation.AgenticAiRecord;
import io.soabase.recordbuilder.core.RecordBuilder;
import java.util.List;
import java.util.Map;

/**
 * A message that holds the results of tool calls.
 *
 * @param id the self-generated id of the message
 * @param results the results of the tool calls
 * @param metadata the metadata of the message
 */
@AgenticAiRecord
@JsonDeserialize(builder = ToolCallResultMessage.ToolCallResultMessageJacksonProxyBuilder.class)
public record ToolCallResultMessage(
    @RecordBuilder.Initializer(source = MessageUtil.class, value = "generateId") MessageId id,
    List<ToolCallResultContent> results,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, Object> metadata)
    implements ToolCallResultMessageBuilder.With, Message {

  /**
   * A new builder for a tool call result message.
   *
   * @return the builder
   */
  public static ToolCallResultMessageBuilder builder() {
    return ToolCallResultMessageBuilder.builder();
  }

  /** The builder that Jackson uses to deserialize a tool call result message. */
  @JsonPOJOBuilder(withPrefix = "")
  public static class ToolCallResultMessageJacksonProxyBuilder
      extends ToolCallResultMessageBuilder {

    /** Creates the builder. */
    public ToolCallResultMessageJacksonProxyBuilder() {}
  }
}
