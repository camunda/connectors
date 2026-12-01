/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.tool.runtime;

import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import java.time.OffsetDateTime;

/** The execution of one runtime tool call: its result and when it was executed. */
public record RuntimeToolExecution(
    ToolCall call, RuntimeToolResult result, OffsetDateTime startedAt, OffsetDateTime completedAt) {

  /**
   * The tool call result that becomes part of the conversation. The result of a {@link
   * RuntimeToolResult.Error} is flagged as a tool call error.
   */
  public ToolCallResultContent toolCallResult() {
    final var toolCallResult =
        ToolCallResultContent.builder()
            .id(call.id())
            .name(call.name())
            .content(result.content())
            .completedAt(completedAt)
            .build();
    return switch (result) {
      case RuntimeToolResult.Success ignored -> toolCallResult;
      case RuntimeToolResult.Error ignored -> toolCallResult.asToolCallError();
    };
  }
}
