/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolResult;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolCallEffect;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.tool.runtime.RuntimeToolExecution;
import io.camunda.connector.agenticai.aiagent.tool.runtime.RuntimeTools;
import java.util.List;

/**
 * Produces the tool call results of the local tool calls that are executed: the calls of runtime
 * tools. A rejected call is answered by its rejection when its batch is created (see {@link
 * ToolCallBatch#of}), so it never reaches this step.
 */
public class LocalToolCallExecutor {

  private final RuntimeTools runtimeTools;

  public LocalToolCallExecutor(RuntimeTools runtimeTools) {
    this.runtimeTools = runtimeTools;
  }

  /**
   * Returns one entry per call, with the result as the document handling of the agent instance
   * stores it, its documents ({@link DocumentHandling#runtimeToolCallEntry}), its effects and the
   * time its execution started. The entries only hold the documents and the effects; {@link
   * ToolCallResultsInputBuilder} returns the documents in the input of the next turn and applies
   * the effects.
   *
   * @throws IllegalStateException if a call is not a call of a runtime tool
   * @throws
   *     io.camunda.connector.agenticai.aiagent.model.document.UnsupportedDocumentReferenceException
   *     if an agent instance that tracks its documents gets a document that is not a Camunda
   *     document from a runtime tool
   * @throws IllegalArgumentException if an agent instance that does not track its documents gets a
   *     result with effects
   */
  public List<ToolCallBatch.Entry> execute(
      AgentExecutionContext executionContext,
      AgentContext agentContext,
      DocumentHandling documentHandling,
      List<ToolCall> calls) {
    for (final var call : calls) {
      if (!isExecutedByTheAgent(call)) {
        throw new IllegalStateException(
            "The call '%s' of the tool '%s' is not executed by the agent, its result source is %s"
                .formatted(call.id(), call.name(), call.resultSource()));
      }
    }
    if (calls.isEmpty()) {
      return List.of();
    }
    return runtimeTools.execute(executionContext, agentContext, calls).stream()
        .map(execution ->
            documentHandling
                .runtimeToolCallEntry(execution.toolCallResult(), effectsOf(execution))
                .withStartedAt(execution.startedAt()))
        .toList();
  }

  private static List<ToolCallEffect> effectsOf(RuntimeToolExecution execution) {
    return switch (execution.result()) {
      case RuntimeToolResult.Success success -> success.effects();
      case RuntimeToolResult.Error ignored -> List.of();
    };
  }

  private static boolean isExecutedByTheAgent(ToolCall call) {
    return switch (call.resultSource()) {
      case RUNTIME -> true;
      case PROCESS, REJECTED -> false;
    };
  }
}
