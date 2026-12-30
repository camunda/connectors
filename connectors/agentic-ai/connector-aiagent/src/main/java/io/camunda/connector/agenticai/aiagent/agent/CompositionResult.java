/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import java.util.List;
import java.util.Map;

/** Whether the next turn can be composed, and the input to compose it from. */
public sealed interface CompositionResult {

  /**
   * No messages ready yet — wait for more tool results before proceeding.
   *
   * @param arrivedEntries the entries of the tool call results that have arrived from the process
   *     so far for the pending turn, in call order: already correlated to a tool call this turn is
   *     waiting on, gateway (MCP/A2A) transformed and turned into their stored form and their
   *     documents by the document handling of the agent instance
   */
  record Deferred(List<ToolCallBatch.Entry> arrivedEntries) implements CompositionResult {
    public Deferred {
      arrivedEntries = List.copyOf(arrivedEntries);
    }
  }

  /**
   * No input could be composed for this turn (no user prompt, documents or events to add). Carries
   * no error semantics.
   */
  record NoInput() implements CompositionResult {}

  /**
   * The next turn can be assembled once the calls of the batch that are still unanswered have their
   * results: the calls of runtime tools. The results of the process calls and of the rejected calls
   * are in the batch, and so are the cancelled results of an interrupted turn.
   *
   * @param agentContext the agent context the next turn is composed with
   * @param documentHandling the document handling of the agent instance, the one the next turn was
   *     resolved with
   * @param toolCallBatch the calls of the previous turn, none when the next turn has no tool call
   *     results
   * @param userPrompt the input of the user prompt of a turn without tool call results
   * @param events the input of the events, added after the other input
   * @param propertyChanges the new value of the agent context {@code properties} entries that the
   *     gateway tool handlers return for the arrived process results, by key; each value replaces
   *     the whole entry. {@link AgentConversationTurnInputComposer#assemble} puts them in the input
   *     of the turn, and nothing is applied before
   */
  record Ready(
      AgentContext agentContext,
      DocumentHandling documentHandling,
      ToolCallBatch toolCallBatch,
      TurnInput userPrompt,
      TurnInput events,
      Map<String, Map<String, Object>> propertyChanges)
      implements CompositionResult {

    public Ready {
      if (!userPrompt.isEmpty() && !toolCallBatch.toolCalls().isEmpty()) {
        throw new IllegalArgumentException(
            "The next turn has either tool call results or a user prompt, not both");
      }
      propertyChanges = Map.copyOf(propertyChanges);
    }

    /** A next turn that changes no property of the agent context. */
    public Ready(
        AgentContext agentContext,
        DocumentHandling documentHandling,
        ToolCallBatch toolCallBatch,
        TurnInput userPrompt,
        TurnInput events) {
      this(agentContext, documentHandling, toolCallBatch, userPrompt, events, Map.of());
    }

    /** The next turn that answers the calls of the batch only. */
    public static Ready of(
        AgentContext agentContext, DocumentHandling documentHandling, ToolCallBatch toolCallBatch) {
      return new Ready(
          agentContext, documentHandling, toolCallBatch, TurnInput.empty(), TurnInput.empty());
    }

    public List<ToolCall> unansweredToolCalls() {
      return toolCallBatch.unanswered();
    }

    public Ready withResults(List<ToolCallBatch.Entry> entries) {
      return new Ready(
          agentContext,
          documentHandling,
          toolCallBatch.withEntries(entries),
          userPrompt,
          events,
          propertyChanges);
    }
  }
}
