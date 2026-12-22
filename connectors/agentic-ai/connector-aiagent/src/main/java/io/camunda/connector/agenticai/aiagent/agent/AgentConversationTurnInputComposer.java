/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import io.camunda.connector.agenticai.aiagent.conversation.AgentInput;
import io.camunda.connector.agenticai.aiagent.conversation.PreviousConversation;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentIdCollisionException;

/**
 * Composes the input of the next conversation turn from the history and the current invocation, in
 * two steps around the local tool calls, whose results it does not produce: {@link #resolve} and
 * {@link #assemble}.
 */
public interface AgentConversationTurnInputComposer {

  /**
   * Resolves the next turn. When the previous turn has tool calls, the results of its process tool
   * calls must all have arrived (or the missing ones be cancelled by an interrupting event), else
   * the result is {@link CompositionResult.Deferred}. Once they are complete, the gateway tool
   * handlers are asked for the new state of their own properties entry with the arrived results,
   * before the cancelled results are added; a {@link CompositionResult.Deferred} asks them nothing.
   *
   * @param documentHandling the document handling of the agent instance, which turns the documents
   *     of the user prompt, the events and the tool call results into the input; a {@link
   *     CompositionResult.Ready} carries it to {@link #assemble}
   */
  CompositionResult resolve(
      AgentConfiguration configuration,
      AgentContext agentContext,
      DocumentHandling documentHandling,
      PreviousConversation previousConversation,
      AgentInput agentInput);

  /**
   * Assembles the input of the next turn: the tool call results of the batch in call order, or the
   * user prompt, followed by the event messages.
   *
   * <p>The changes of the agent the input asks for are not in the agent context of {@code ready}:
   * {@link TurnInput#agentContextWithDocuments} adds the documents of the input to an agent
   * context, and sets the properties that the gateway tool handlers changed from the arrived
   * process results.
   *
   * @throws IllegalStateException if a call of the batch has no result
   * @throws IllegalArgumentException if an effect of a result names a document that is neither
   *     known to the agent nor returned by the result
   * @throws AgentDocumentIdCollisionException if a document of a result that has an effect gets the
   *     id of a different document that the agent knows
   */
  TurnInput assemble(CompositionResult.Ready ready);
}
