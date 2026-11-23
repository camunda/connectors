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
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.UnsupportedDocumentReferenceException;
import io.camunda.connector.agenticai.aiagent.model.message.MessageId;
import io.camunda.connector.agenticai.aiagent.model.message.content.AgentDocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentFactory;
import java.util.ArrayList;
import java.util.List;

/**
 * The document flow of an agent instance that tracks its documents: a document becomes an {@link
 * AgentDocumentContent} block, which the model reads as a handle, and the document is registered in
 * the agent context. The documents of a tool result or an event are the ones the model reads as
 * handles, at any depth and also inside a typed record, whatever gateway tool handler manages the
 * result. No gateway tool handler extracts documents.
 */
final class TrackedDocumentFlow implements DocumentFlow {

  static final String EVENT_DOCUMENTS_PREAMBLE = "Documents attached to the event:";

  private final ObjectHandleRenderer objectHandleRenderer;
  private final ToolCallResultsInputBuilder toolCallResultsInputBuilder;
  private final DocumentExpander documentExpander;

  TrackedDocumentFlow(
      ObjectHandleRenderer objectHandleRenderer,
      ToolCallResultsInputBuilder toolCallResultsInputBuilder,
      DocumentExpander documentExpander) {
    this.objectHandleRenderer = objectHandleRenderer;
    this.toolCallResultsInputBuilder = toolCallResultsInputBuilder;
    this.documentExpander = documentExpander;
  }

  /**
   * The documents as blocks with the delivery of the user prompt: with the delivery content, the
   * content is added when the model is called.
   */
  @Override
  public MessageDocuments userPromptDocuments(UserPrompt userPrompt, MessageId messageId) {
    userPrompt.documents().stream()
        .filter(doc -> !AgentDocument.isSupported(doc))
        .findFirst()
        .ifPresent(doc -> {
          throw UnsupportedDocumentReferenceException.inUserPrompt(doc);
        });
    final var origin = AgentDocumentOrigin.userMessage(messageId);
    final var content = new ArrayList<Content>();
    final var documents = new ArrayList<AgentDocument>();
    for (var doc : userPrompt.documents()) {
      content.add(
          AgentDocumentContent.of(AgentDocumentId.of(doc))
              .withDelivery(userPrompt.documentDelivery()));
      documents.add(AgentDocument.of(doc, origin));
    }
    return new MessageDocuments(content, documents);
  }

  /** The preamble followed by a block for each document the model reads as a handle. */
  @Override
  public MessageDocuments eventDocuments(ToolCallResult event, MessageId messageId) {
    final var eventContent = event.content();
    final var eventDocuments =
        eventContent == null
            ? List.<Document>of()
            : ToolCallResultDocumentExtractor.renderedDocumentsIn(
                eventContent, objectHandleRenderer);
    if (eventDocuments.isEmpty()) {
      return new MessageDocuments(List.of(), List.of());
    }
    eventDocuments.stream()
        .filter(doc -> !AgentDocument.isSupported(doc))
        .findFirst()
        .ifPresent(doc -> {
          throw UnsupportedDocumentReferenceException.inEvent(doc);
        });
    final var content = new ArrayList<Content>();
    final var documents = new ArrayList<AgentDocument>();
    content.add(textContent(EVENT_DOCUMENTS_PREAMBLE));
    final var origin = AgentDocumentOrigin.event(messageId);
    for (var doc : eventDocuments) {
      documents.add(AgentDocument.of(doc, origin));
      content.add(AgentDocumentContent.of(AgentDocumentId.of(doc)));
    }
    return new MessageDocuments(content, documents);
  }

  /** The documents of the entry are the ones the model reads as handles. */
  @Override
  public ToolCallBatch.Entry processToolCallEntry(ToolCallResult result) {
    final var entry =
        ToolCallBatch.Entry.withRenderedDocuments(
            ToolCallResultContent.from(result), objectHandleRenderer);
    entry.requireCamundaDocuments();
    return entry;
  }

  /** The documents of the entry are the ones the model reads as handles. */
  @Override
  public ToolCallBatch.Entry runtimeToolCallEntry(
      ToolCallResultContent result, List<ToolCallEffect> effects) {
    final var entry =
        ToolCallBatch.Entry.withRenderedDocuments(result, objectHandleRenderer, effects);
    entry.requireCamundaDocuments();
    return entry;
  }

  @Override
  public TurnInput toolCallResultsInput(AgentContext agentContext, ToolCallBatch batch) {
    return toolCallResultsInputBuilder.inputWithDocumentHandles(agentContext.documents(), batch);
  }

  @Override
  public ConversationSnapshot expand(
      ConversationSnapshot window, AgentContext agentContext, DocumentFactory documentFactory) {
    return documentExpander.expand(window, agentContext.documents(), documentFactory);
  }
}
