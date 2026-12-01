/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.tool;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;

public interface ToolCallConverter {
  ToolExecutionRequest asToolExecutionRequest(ToolCall toolCall);

  /**
   * The call of the request. Blank arguments and the JSON value {@code null} give empty arguments.
   * The arguments are read as one JSON object, without unwrapping an array and without text after
   * the object. Any other arguments give a call with empty arguments and the {@link
   * ToolCall.InvalidJsonArguments} marker. The converter knows no provider, so the caller stores
   * the raw text in the metadata.
   */
  ToolCall asToolCall(ToolExecutionRequest toolExecutionRequest);

  ToolExecutionResultMessage asToolExecutionResultMessage(ToolCallResultContent toolCallResult);
}
