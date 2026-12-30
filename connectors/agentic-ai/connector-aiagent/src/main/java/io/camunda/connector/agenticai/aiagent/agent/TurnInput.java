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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Input messages of the next turn, ready to be applied to the conversation.
 *
 * @param documents the documents that enter the conversation with the messages, in order, to be
 *     registered in the documents of the agent context; empty for an agent instance that does not
 *     track its documents
 * @param responseDocuments the response documents the tool call results select, in call order
 * @param properties the new value of each entry of the agent context {@code properties} that the
 *     input changes, by key; the entries of the gateway tool handlers, which update their state
 *     from the tool call results. Each value replaces the whole entry.
 */
public record TurnInput(
    List<Message> messages,
    List<AgentDocument> documents,
    List<ResponseDocumentSelection> responseDocuments,
    Map<String, Map<String, Object>> properties) {

  public TurnInput {
    messages = List.copyOf(messages);
    documents = List.copyOf(documents);
    responseDocuments = List.copyOf(responseDocuments);
    properties = Collections.unmodifiableMap(new LinkedHashMap<>(properties));
  }

  public TurnInput(
      List<Message> messages,
      List<AgentDocument> documents,
      List<ResponseDocumentSelection> responseDocuments) {
    this(messages, documents, responseDocuments, Map.of());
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
   * The agent context with the documents of this input registered, its response documents selected,
   * in order, and the entries of its properties set, in order.
   *
   * @throws AgentDocumentIdCollisionException if a document gets the id of a different document the
   *     context already holds, or of another document of this input
   */
  public AgentContext agentContextWithDocuments(AgentContext agentContext) {
    var updated = agentContext;
    for (final var selection : responseDocuments) {
      updated = updated.withResponseDocument(selection);
    }
    if (!documents.isEmpty()) {
      updated = updated.withDocuments(updated.documents().register(documents));
    }
    for (final var property : properties.entrySet()) {
      updated = updated.withProperty(property.getKey(), property.getValue());
    }
    return updated;
  }

  /** This input with the given property changes, which win over the ones it has on the same key. */
  public TurnInput withProperties(Map<String, Map<String, Object>> changes) {
    final var merged = new LinkedHashMap<>(properties);
    merged.putAll(changes);
    return new TurnInput(messages, documents, responseDocuments, merged);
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
    return new TurnInput(allMessages, allDocuments, allResponseDocuments, properties)
        .withProperties(next.properties());
  }
}
