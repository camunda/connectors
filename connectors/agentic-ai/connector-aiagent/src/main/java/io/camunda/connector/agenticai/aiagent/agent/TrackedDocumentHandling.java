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
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.message.MessageId;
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
import java.util.List;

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
  private final ToolCallResultsInputBuilder toolCallResultsInputBuilder;
  private final DocumentExpander documentExpander;

  TrackedDocumentHandling(
      ObjectHandleRenderer objectHandleRenderer,
      ToolCallResultsInputBuilder toolCallResultsInputBuilder,
      DocumentExpander documentExpander) {
    this.objectHandleRenderer = objectHandleRenderer;
    this.toolCallResultsInputBuilder = toolCallResultsInputBuilder;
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
  public ToolCallBatch.Entry processToolCallEntry(ToolCallResult result) {
    return toolCallEntry(ToolCallResultContent.from(result), List.of());
  }

  @Override
  public ToolCallBatch.Entry runtimeToolCallEntry(
      ToolCallResultContent result, List<ToolCallEffect> effects) {
    return toolCallEntry(result, effects);
  }

  @Override
  public TurnInput toolCallResultsInput(AgentContext agentContext, ToolCallBatch batch) {
    return toolCallResultsInputBuilder.inputWithDocumentHandles(agentContext.documents(), batch);
  }

  @Override
  public ConversationSnapshot forModel(
      ConversationSnapshot window, AgentContext agentContext, DocumentFactory documentFactory) {
    return documentExpander.expand(window, agentContext.documents(), documentFactory);
  }

  /**
   * The entry of a tool call result: the documents the model reads as handles, ingested with the
   * call as their origin, and the result with every document that is its whole content as its
   * block. A document nested in an object stays a document.
   */
  private ToolCallBatch.Entry toolCallEntry(
      ToolCallResultContent result, List<ToolCallEffect> effects) {
    final var documents =
        AgentDocument.ingest(
            documentsOf(result.content()),
            AgentDocumentOrigin.toolCall(result.name(), result.id()));
    return new ToolCallBatch.Entry(
        result.withDocumentsAsReferences(), documents, List.of(), effects);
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
