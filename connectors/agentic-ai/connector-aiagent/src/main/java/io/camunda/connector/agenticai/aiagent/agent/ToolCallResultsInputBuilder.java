/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import io.camunda.connector.agenticai.aiagent.api.tool.ToolCallEffect;
import io.camunda.connector.agenticai.aiagent.document.DocumentMarkerCodec;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentIdCollisionException;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.document.ResponseDocumentSelection;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Builds the input of the turn that follows a batch of tool calls from its results, in call order.
 * It applies what the results ask of the agent after all calls ran: it returns the documents of the
 * results in the {@link TurnInput}, which {@link TurnInput#agentContextWithDocuments} registers, it
 * applies the effects of the results, and it returns the response documents that the results select
 * in the {@link TurnInput}, in call order, which {@link TurnInput#agentContextWithDocuments} adds
 * to the agent context. It is the one place that checks that an effect names a known document.
 *
 * <p>The entries hold the results as they are stored and the documents that the {@link
 * DocumentHandling} of the agent instance took from them when they arrived. For every document
 * whose content a result asks for, the builder appends the marker of the document with the delivery
 * {@code content} to that result ({@link DocumentMarkerCodec#contentMarker}); where the content
 * goes is decided when the model is called ({@link
 * io.camunda.connector.agenticai.aiagent.document.DocumentExpander}). A request always adds the
 * content, also when an earlier turn added it. The document handling adds the document message of
 * the batch ({@link DocumentHandling#documentMessage}).
 */
public class ToolCallResultsInputBuilder {

  private final DocumentMarkerCodec documentMarkerCodec;

  public ToolCallResultsInputBuilder(DocumentMarkerCodec documentMarkerCodec) {
    this.documentMarkerCodec = documentMarkerCodec;
  }

  /**
   * The input of the turn that follows the batch: the tool call result message and the document
   * message of the batch. The effects are applied in the order of the entries. An entry sees the
   * documents of the agent and its own documents only, never the ones of another entry. The
   * response documents are selected in call order.
   *
   * @param documents the documents of the agent as of the start of the batch
   * @param documentHandling the document handling of the agent instance, which gives the document
   *     message of the batch
   * @throws IllegalStateException if a call of the batch has no result
   * @throws IllegalArgumentException if an effect of a result names a document that is neither
   *     known to {@code documents} nor returned by the result
   * @throws AgentDocumentIdCollisionException if a document of a result that has an effect gets the
   *     id of a different document that the agent knows
   */
  public TurnInput toolCallResultsInput(
      AgentDocuments documents, ToolCallBatch batch, DocumentHandling documentHandling) {
    final var entries = batch.entriesInCallOrder();
    final var results = new ArrayList<ToolCallResultContent>();
    final var responseDocuments = new ArrayList<ResponseDocumentSelection>();
    for (final var entry : entries) {
      final var result = entry.result();
      if (entry.effects().isEmpty()) {
        results.add(result);
        continue;
      }
      final var known = documents.register(entry.documents().documents());
      final var contentRequests = new LinkedHashSet<AgentDocumentId>();
      for (final var effect : entry.effects()) {
        switch (effect) {
          case ToolCallEffect.AddDocumentContent add ->
              contentRequests.add(requireKnown(entry, known, add.id()));
          case ToolCallEffect.SelectResponseDocument select -> {
            requireKnown(entry, known, select.selection().agentDocumentId());
            responseDocuments.add(select.selection());
          }
        }
      }
      results.add(
          contentRequests.isEmpty()
              ? result
              : result.withContent(concat(result.content(), contentMarkers(contentRequests))));
    }

    final var messages = new ArrayList<Message>();
    messages.add(toolCallResultMessage(results));
    documentHandling
        .documentMessage(
            entries.stream()
                .flatMap(entry -> entry.documents().documentMessagePairs().stream())
                .toList())
        .ifPresent(messages::add);
    final var newDocuments =
        entries.stream().flatMap(entry -> entry.documents().documents().stream()).toList();
    return new TurnInput(messages, newDocuments, List.copyOf(responseDocuments));
  }

  /**
   * The blocks that end a result, the marker of each document whose content the result asks for.
   */
  private List<Content> contentMarkers(Collection<AgentDocumentId> requested) {
    return requested.stream()
        .<Content>map(id -> ObjectContent.objectContent(documentMarkerCodec.contentMarker(id)))
        .toList();
  }

  /**
   * The id of a document that an effect of the entry names.
   *
   * @throws IllegalArgumentException if {@code known} does not hold the document
   */
  private static AgentDocumentId requireKnown(
      ToolCallBatch.Entry entry, AgentDocuments known, AgentDocumentId id) {
    if (known.find(id).isEmpty()) {
      throw new IllegalArgumentException(
          "The runtime tool '%s' refers to the document '%s', which the agent does not know and the result does not return"
              .formatted(entry.result().name(), id));
    }
    return id;
  }

  private static List<Content> concat(List<Content> first, List<Content> second) {
    final var all = new ArrayList<>(first);
    all.addAll(second);
    return List.copyOf(all);
  }

  private static ToolCallResultMessage toolCallResultMessage(List<ToolCallResultContent> results) {
    return ToolCallResultMessage.builder()
        .results(results)
        .metadata(MessageMetadata.defaults())
        .build();
  }
}
