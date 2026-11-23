/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentIdCollisionException;
import io.camunda.connector.agenticai.aiagent.model.document.ResponseDocumentSelection;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import java.util.ArrayList;
import java.util.List;

/**
 * Input messages of the next turn, ready to be applied to the conversation.
 *
 * @param documents the documents that enter the conversation with the messages, in order, to be
 *     registered in the documents of the agent context; empty for an agent instance that does not
 *     track its documents
 * @param responseDocuments the response documents the tool call results select, in call order
 */
public record TurnInput(
    List<Message> messages,
    List<AgentDocument> documents,
    List<ResponseDocumentSelection> responseDocuments) {

  public TurnInput {
    messages = List.copyOf(messages);
    documents = List.copyOf(documents);
    responseDocuments = List.copyOf(responseDocuments);
  }

  public TurnInput(List<Message> messages, List<AgentDocument> documents) {
    this(messages, documents, List.of());
  }

  public TurnInput(List<Message> messages) {
    this(messages, List.of());
  }

  public static TurnInput empty() {
    return new TurnInput(List.of());
  }

  /**
   * The input applied to an agent context: what a turn starts with.
   *
   * @param agentContext the agent context the turn continues with
   * @param messages the input messages of the turn
   */
  public record Applied(AgentContext agentContext, List<Message> messages) {

    public Applied {
      messages = List.copyOf(messages);
    }
  }

  /**
   * The input applied to {@code agentContext}: the agent context with the response documents
   * selected, in order, and the documents of this input registered, and the messages of this input.
   * A turn starts with both, so a caller never takes the messages without the documents they bring.
   * The context depends on {@code agentContext} and the input only. When a job runs again, the
   * document ids, the order of registration and the origins of tool-call documents are the same.
   * The ids of user and event messages are new, so the origins of their documents differ.
   *
   * @throws AgentDocumentIdCollisionException if a document gets the id of a different document the
   *     context already holds, or of another document of this input
   */
  public Applied applyTo(AgentContext agentContext) {
    var updated = agentContext;
    for (final var selection : responseDocuments) {
      updated = updated.withResponseDocument(selection);
    }
    if (!documents.isEmpty()) {
      updated = updated.withDocuments(updated.documents().register(documents));
    }
    return new Applied(updated, messages);
  }

  public boolean isEmpty() {
    return messages.isEmpty();
  }

  /** This input followed by {@code next}. */
  public TurnInput followedBy(TurnInput next) {
    final var allMessages = new ArrayList<>(messages);
    allMessages.addAll(next.messages());
    final var allDocuments = new ArrayList<>(documents);
    allDocuments.addAll(next.documents());
    final var allResponseDocuments = new ArrayList<>(responseDocuments);
    allResponseDocuments.addAll(next.responseDocuments());
    return new TurnInput(allMessages, allDocuments, allResponseDocuments);
  }
}
