/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.aiagent.model.message.content.TextContent.textContent;

import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolCallEffect;
import io.camunda.connector.agenticai.aiagent.conversation.AgentInput.UserPrompt;
import io.camunda.connector.agenticai.aiagent.document.DocumentExpander;
import io.camunda.connector.agenticai.aiagent.document.ObjectHandleRenderer;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.MessageId;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.AgentDocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ProviderContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ReasoningContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentFactory;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The document handling of an agent instance that tracks its documents: a document becomes an
 * {@link AgentDocumentContent} block, which the model reads as a handle, and the document is
 * registered in the agent context. The documents of a tool result or an event are the ones the
 * model reads as handles, at any depth and also inside a typed record, whatever gateway tool
 * handler manages the result. No gateway tool handler extracts documents.
 *
 * <p>Each way a document enters the conversation, the user prompt, an event, and the result of a
 * process tool or a runtime tool, ingests its documents with {@link AgentDocument#ingest}: the step
 * rejects a document that is not a Camunda document, and its agent documents are the ones the
 * stored blocks stand for and the input registers.
 */
final class TrackedDocumentHandling implements DocumentHandling {

  static final String EVENT_DOCUMENTS_PREAMBLE = "Documents attached to the event:";

  private final ObjectHandleRenderer objectHandleRenderer;
  private final DocumentExpander documentExpander;

  TrackedDocumentHandling(
      ObjectHandleRenderer objectHandleRenderer, DocumentExpander documentExpander) {
    this.objectHandleRenderer = objectHandleRenderer;
    this.documentExpander = documentExpander;
  }

  /** Every definition is supported: the instance accepts documents. */
  @Override
  public void requireSupportedDocumentParameters(List<ToolDefinition> definitions) {}

  /**
   * The documents as blocks with the delivery of the user prompt: with the delivery content, the
   * content is added when the model is called.
   */
  @Override
  public MessageDocuments userPromptDocuments(UserPrompt userPrompt, MessageId messageId) {
    final var documents =
        AgentDocument.ingest(userPrompt.documents(), AgentDocumentOrigin.userMessage(messageId));
    return new MessageDocuments(
        documents.stream()
            .<Content>map(document ->
                AgentDocumentContent.of(document.id()).withDelivery(userPrompt.documentDelivery()))
            .toList(),
        documents);
  }

  /** The preamble followed by a block for each document the model reads as a handle. */
  @Override
  public MessageDocuments eventDocuments(ToolCallResult event, MessageId messageId) {
    final var eventContent = event.content();
    final var documents =
        AgentDocument.ingest(
            eventContent == null ? List.of() : objectHandleRenderer.documentsIn(eventContent),
            AgentDocumentOrigin.event(messageId));
    if (documents.isEmpty()) {
      return new MessageDocuments(List.of(), List.of());
    }
    final var content = new ArrayList<Content>();
    content.add(textContent(EVENT_DOCUMENTS_PREAMBLE));
    documents.forEach(document -> content.add(AgentDocumentContent.of(document.id())));
    return new MessageDocuments(content, documents);
  }

  @Override
  public ToolCallBatch.Entry processToolCallResult(ToolCallResult result) {
    return entry(ToolCallResultContent.from(result), List.of());
  }

  /**
   * The effects are applied when the input of the turn is built, see {@link
   * ToolCallResultsInputBuilder}.
   */
  @Override
  public ToolCallBatch.Entry runtimeToolCallResult(
      ToolCallResultContent result, List<ToolCallEffect> effects) {
    return entry(result, effects);
  }

  /** None: the documents of the results are in the results, as handles. */
  @Override
  public Optional<UserMessage> documentMessage(List<Content> documentMessagePairs) {
    return Optional.empty();
  }

  @Override
  public ConversationSnapshot forModel(
      ConversationSnapshot window, AgentContext agentContext, DocumentFactory documentFactory) {
    return documentExpander.expand(window, agentContext.documents(), documentFactory);
  }

  @Override
  public List<Message> historyView(
      List<Message> messages, AgentContext agentContext, DocumentFactory documentFactory) {
    return messages.stream()
        .map(message -> historyView(message, agentContext.documents(), documentFactory))
        .toList();
  }

  private Message historyView(
      Message message, AgentDocuments documents, DocumentFactory documentFactory) {
    return switch (message) {
      case UserMessage userMessage ->
          userMessage.withContent(historyView(userMessage.content(), documents, documentFactory));
      case ToolCallResultMessage resultMessage ->
          resultMessage.withResults(
              resultMessage.results().stream()
                  .map(result ->
                      result.withContent(historyView(result.content(), documents, documentFactory)))
                  .toList());
      default -> message;
    };
  }

  /**
   * The content as the model reads it, with the document blocks. A document is its handle as an
   * object block of its own, the same handle the model gets. Where the document enters the
   * conversation the handle is followed by the document block; a document nested in an object is
   * replaced by its handle object, as the model gets it, and its documents follow the object, each
   * once. Text is shown as it is, also when it holds a handle.
   */
  private List<Content> historyView(
      List<Content> contents, AgentDocuments documents, DocumentFactory documentFactory) {
    final var view = new ArrayList<Content>();
    for (final var content : contents) {
      switch (content) {
        case DocumentContent documentContent ->
            addDocument(
                view,
                AgentDocumentHandle.of(documentContent.document()),
                documentContent.document());
        case AgentDocumentContent block ->
            addDocument(
                view,
                AgentDocumentHandle.of(documents, block.id()),
                documents
                    .find(block.id())
                    .map(found -> found.toDocument(documentFactory))
                    .orElse(null));
        case ObjectContent objectContent -> addObject(view, objectContent);
        case TextContent textContent -> view.add(textContent);
        case ReasoningContent reasoningContent -> view.add(reasoningContent);
        case ProviderContent providerContent -> view.add(providerContent);
      }
    }
    return List.copyOf(view);
  }

  private void addDocument(
      List<Content> view, AgentDocumentHandle handle, @Nullable Document document) {
    view.add(ObjectContent.objectContent(objectHandleRenderer.tree(handle)));
    if (document != null) {
      view.add(documentBlock(document));
    }
  }

  private void addObject(List<Content> view, ObjectContent objectContent) {
    final var rendered = objectHandleRenderer.render(objectContent.content());
    if (rendered.documents().isEmpty()) {
      view.add(objectContent);
      return;
    }
    view.add(ObjectContent.objectContent(rendered.tree()));
    final var shownIds = new HashSet<AgentDocumentId>();
    for (final var document : rendered.documents()) {
      if (shownIds.add(AgentDocumentId.of(document))) {
        view.add(documentBlock(document));
      }
    }
  }

  private static DocumentContent documentBlock(Document document) {
    return DocumentContent.documentContent(document);
  }

  /**
   * The entry of an arrived result: the result with every document that is its whole content as its
   * block, the documents the model reads as handles, ingested with the call as their origin, and
   * the effects. A document nested in an object stays a document.
   */
  private ToolCallBatch.Entry entry(ToolCallResultContent result, List<ToolCallEffect> effects) {
    final var documents =
        AgentDocument.ingest(
            documentsOf(result.content()),
            AgentDocumentOrigin.toolCall(result.name(), result.id()));
    return new ToolCallBatch.Entry(
        result.withDocumentsAsReferences(),
        new ArrivedResultDocuments(documents, List.of()),
        effects);
  }

  /**
   * The documents of content the way the model reads it: the document of a {@link DocumentContent}
   * block and every document that the renderer replaces with its handle in an {@link ObjectContent}
   * block, in order of appearance.
   */
  private List<Document> documentsOf(List<Content> content) {
    final var values = new ArrayList<Object>();
    for (final var block : content) {
      switch (block) {
        case DocumentContent documentContent -> values.add(documentContent.document());
        case ObjectContent objectContent -> values.add(objectContent.content());
        // only document and object blocks hold live documents
        case TextContent ignored -> {}
        case AgentDocumentContent ignored -> {}
        case ReasoningContent ignored -> {}
        case ProviderContent ignored -> {}
      }
    }
    return objectHandleRenderer.documentsIn(values);
  }
}
