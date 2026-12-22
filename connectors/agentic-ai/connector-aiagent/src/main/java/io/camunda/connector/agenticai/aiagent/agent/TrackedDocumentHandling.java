/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import io.camunda.connector.agenticai.aiagent.agentinstance.HistoryDocumentBlock;
import io.camunda.connector.agenticai.aiagent.agentinstance.ToolCallArgumentDocument;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolCallEffect;
import io.camunda.connector.agenticai.aiagent.conversation.AgentInput.UserPrompt;
import io.camunda.connector.agenticai.aiagent.document.DocumentExpander;
import io.camunda.connector.agenticai.aiagent.document.DocumentMarkerCodec;
import io.camunda.connector.agenticai.aiagent.document.DocumentRestorer;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentMarker;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.MessageId;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ProviderContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ReasoningContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.api.document.DocumentFactory;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The document handling of an agent instance that tracks its documents: a document is stored as the
 * {@link AgentDocumentMarker} of its agent document at its place in the data, which the model reads
 * as a handle, and the document is registered in the agent context. The documents of a tool result
 * or an event are found at any depth and also inside a typed record, whatever gateway tool handler
 * manages the result. No gateway tool handler extracts documents.
 *
 * <p>Each way a document enters the conversation, the user prompt, an event, and the result of a
 * process tool or a runtime tool, marks it with {@link DocumentMarkerCodec#mark}, which ingests the
 * documents with {@link AgentDocument#ingest}: the step rejects a document that is not a Camunda
 * document, and its agent documents are the ones the markers stand for and the input registers.
 */
final class TrackedDocumentHandling implements DocumentHandling {

  private final DocumentMarkerCodec documentMarkerCodec;
  private final DocumentExpander documentExpander;

  TrackedDocumentHandling(
      DocumentMarkerCodec documentMarkerCodec, DocumentExpander documentExpander) {
    this.documentMarkerCodec = documentMarkerCodec;
    this.documentExpander = documentExpander;
  }

  /** Every definition is supported: the instance accepts documents. */
  @Override
  public void requireSupportedDocumentParameters(List<ToolDefinition> definitions) {}

  /**
   * One block per document of the prompt, at its first occurrence: its marker with the delivery of
   * the user prompt. With the delivery content, the content is added when the model is called.
   */
  @Override
  public MessageDocuments userPromptDocuments(UserPrompt userPrompt, MessageId messageId) {
    final var marked =
        documentMarkerCodec.mark(
            userPrompt.documents(),
            AgentDocumentOrigin.userMessage(messageId),
            userPrompt.documentDelivery());
    final var seen = new HashSet<Object>();
    final var content =
        ((List<?>) marked.tree())
            .stream().filter(seen::add).<Content>map(ObjectContent::objectContent).toList();
    return new MessageDocuments(content, marked.documents());
  }

  /**
   * The blocks of the content of the event ({@link Content#blocksOf}) with every document as its
   * marker: text is a text block, an object is an object block with its documents as markers, and a
   * document is an object block that is its marker.
   */
  @Override
  public MessageDocuments eventContent(ToolCallResult event, MessageId messageId) {
    return markedBlocks(Content.blocksOf(event.content()), AgentDocumentOrigin.event(messageId));
  }

  @Override
  public ToolCallBatch.Entry processToolCallEntry(ToolCallResult result) {
    return entry(ToolCallResultContent.from(result), List.of());
  }

  /**
   * The effects are applied when the input of the turn is built, see {@link
   * ToolCallResultsInputBuilder}.
   */
  @Override
  public ToolCallBatch.Entry runtimeToolCallEntry(
      ToolCallResultContent result, List<ToolCallEffect> effects) {
    return entry(result, effects);
  }

  /** None: the documents of the results are in the results, as markers. */
  @Override
  public Optional<UserMessage> documentMessage(List<Content> documentMessagePairs) {
    return Optional.empty();
  }

  /**
   * The window with its markers expanded with the documents of {@code agentContext}, see {@link
   * DocumentExpander}.
   */
  @Override
  public ConversationSnapshot forModel(
      ConversationSnapshot window, AgentContext agentContext, DocumentFactory documentFactory) {
    return documentExpander.expand(window, agentContext, documentFactory);
  }

  /**
   * Every marker that is the whole object of a block becomes its handle object; an object with
   * markers becomes the object with the handle objects in place; a literal becomes the object it
   * wraps. In an item, each block that holds handles is followed by the document blocks of its
   * documents, one per document, in the order of their first handle in that block. A handle whose
   * id the agent does not know is the id-only handle and has no document block. Only a handle that
   * the view writes for a marker is followed by a document block: a handle in incoming data, such
   * as a handle that the model puts in a tool argument that is not a document parameter and that
   * the tool returns, is data and shows as it arrived, without a document block, also when the
   * agent knows its id.
   *
   * <p>A document block is a {@link HistoryDocumentBlock}: it carries the handle that the model
   * read and what the model got of the document in its message. The content of a document goes next
   * to its handle, or after the tool results, as the expansion for the model decides ({@link
   * DocumentExpander#contentNextToHandle}). A document that the model got as a handle only has the
   * delivery {@code REFERENCE}, also where the content follows in a derived message. The view of a
   * stored message does not depend on where the expansion puts the content: a document block is the
   * card of its document, also where the model reads only the handle. The derived messages of the
   * expansion ({@link DocumentExpander#withDerivedMessages}) follow their tool call result message,
   * with their own view, and show the content that the model reads after the tool results.
   */
  @Override
  public List<Message> historyView(
      List<Message> messages, AgentContext agentContext, DocumentFactory documentFactory) {
    final var restorer = new DocumentRestorer(documentFactory);
    return documentExpander.withDerivedMessages(messages).stream()
        .map(message -> historyView(message, agentContext.documents(), restorer))
        .toList();
  }

  private Message historyView(
      Message message, AgentDocuments documents, DocumentRestorer restorer) {
    return switch (message) {
      case UserMessage userMessage ->
          userMessage.withContent(historyView(message, userMessage.content(), documents, restorer));
      case ToolCallResultMessage resultMessage ->
          resultMessage.withResults(
              resultMessage.results().stream()
                  .map(result ->
                      result.withContent(
                          historyView(message, result.content(), documents, restorer)))
                  .toList());
      default -> message;
    };
  }

  /**
   * The content as the history shows it. A block that is a marker is the handle object of its
   * document, followed by its document block when the agent knows the document. An object with
   * markers is the object with the handle objects in place, followed by the document blocks of the
   * documents the agent knows, one per document, in the order of their first handle in the object.
   * Text is shown as it is, also when it holds a handle.
   *
   * @param message the message that holds the item, which decides where the content goes
   */
  private List<Content> historyView(
      Message message,
      List<Content> contents,
      AgentDocuments documents,
      DocumentRestorer restorer) {
    final var markers = new ArrayList<AgentDocumentMarker>();
    contents.stream()
        .filter(ObjectContent.class::isInstance)
        .forEach(content ->
            markers.addAll(
                documentMarkerCodec
                    .render(((ObjectContent) content).content(), documents)
                    .markers()));
    final var withContent = Set.copyOf(DocumentExpander.contentNextToHandle(message, markers));
    final var view = new ArrayList<Content>();
    for (final var content : contents) {
      switch (content) {
        case ObjectContent objectContent -> {
          final var rendered = documentMarkerCodec.render(objectContent.content(), documents);
          if (rendered.markers().isEmpty()) {
            view.add(new ObjectContent(rendered.tree(), objectContent.metadata()));
            continue;
          }
          final var topLevelMarker = AgentDocumentMarker.from(objectContent.content());
          view.add(
              ObjectContent.objectContent(
                  topLevelMarker.isPresent()
                      ? documentMarkerCodec.tree(
                          AgentDocumentHandle.of(documents, topLevelMarker.get().id()))
                      : rendered.tree()));
          final var shownIds = new LinkedHashSet<AgentDocumentId>();
          rendered.markers().forEach(marker -> shownIds.add(marker.id()));
          shownIds.forEach(id ->
              restorer
                  .restore(documents, id)
                  .map(document ->
                      HistoryDocumentBlock.documentBlock(
                          document,
                          AgentDocumentHandle.of(documents, id),
                          withContent.contains(id)
                              ? HistoryDocumentBlock.Delivery.CONTENT
                              : HistoryDocumentBlock.Delivery.REFERENCE))
                  .ifPresent(view::add));
        }
        case DocumentContent documentContent -> view.add(documentContent);
        case TextContent textContent -> view.add(textContent);
        case ReasoningContent reasoningContent -> view.add(reasoningContent);
        case ProviderContent providerContent -> view.add(providerContent);
      }
    }
    return List.copyOf(view);
  }

  /**
   * The documents that the arguments of each admitted call name by handle, see {@link
   * AgentDocumentHandle#idsIn}.
   */
  @Override
  public Map<String, List<ToolCallArgumentDocument>> argumentDocuments(
      List<ToolCall> toolCalls, AgentContext agentContext, DocumentFactory documentFactory) {
    final var restorer = new DocumentRestorer(documentFactory);
    final var documents = agentContext.documents();
    final var argumentDocuments = new LinkedHashMap<String, List<ToolCallArgumentDocument>>();
    for (final var toolCall : toolCalls) {
      if (toolCall.rejection() != null) {
        continue;
      }
      final var forCall =
          AgentDocumentHandle.idsIn(toolCall.arguments()).stream()
              .flatMap(id ->
                  restorer
                      .restore(documents, id)
                      .map(document ->
                          new ToolCallArgumentDocument(
                              AgentDocumentHandle.of(documents, id), document))
                      .stream())
              .toList();
      if (!forCall.isEmpty()) {
        argumentDocuments.putIfAbsent(toolCall.id(), forCall);
      }
    }
    return Map.copyOf(argumentDocuments);
  }

  /**
   * The entry of an arrived result: the result with its blocks marked ({@link #markedBlocks}), the
   * agent documents of its documents, ingested with the call as their origin, and the effects.
   */
  private ToolCallBatch.Entry entry(ToolCallResultContent result, List<ToolCallEffect> effects) {
    final var marked =
        markedBlocks(result.content(), AgentDocumentOrigin.toolCall(result.name(), result.id()));
    return new ToolCallBatch.Entry(
        result.withContent(marked.content()),
        new ArrivedResultDocuments(marked.documents(), List.of()),
        effects);
  }

  /**
   * The blocks with every document of their document and object blocks as its marker, a document
   * block as an object block that is its marker, and the agent documents of the documents, ingested
   * with {@code origin}.
   */
  private MessageDocuments markedBlocks(List<Content> blocks, AgentDocumentOrigin origin) {
    final var values = new ArrayList<Object>();
    for (final var block : blocks) {
      switch (block) {
        case DocumentContent documentContent -> values.add(documentContent.document());
        case ObjectContent objectContent -> values.add(objectContent.content());
        // only document and object blocks hold documents or data
        case TextContent ignored -> {}
        case ReasoningContent ignored -> {}
        case ProviderContent ignored -> {}
      }
    }
    final var marked = documentMarkerCodec.mark(values, origin, DocumentDelivery.REFERENCE);
    final var markedValues = ((List<?>) marked.tree()).iterator();
    final var content = new ArrayList<Content>();
    for (final var block : blocks) {
      content.add(
          switch (block) {
            case DocumentContent documentContent ->
                new ObjectContent(markedValues.next(), documentContent.metadata());
            case ObjectContent objectContent ->
                new ObjectContent(markedValues.next(), objectContent.metadata());
            case TextContent textContent -> textContent;
            case ReasoningContent reasoningContent -> reasoningContent;
            case ProviderContent providerContent -> providerContent;
          });
    }
    return new MessageDocuments(content, marked.documents());
  }
}
