/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.aiagent.model.message.content.TextContent.textContent;

import io.camunda.connector.agenticai.aiagent.agentinstance.ToolCallArgumentDocument;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolCallEffect;
import io.camunda.connector.agenticai.aiagent.conversation.AgentInput.UserPrompt;
import io.camunda.connector.agenticai.aiagent.document.DocumentReferenceXmlTag;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.MessageId;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.tool.DocumentParameter;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.error.ConnectorException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The document handling of an agent instance that does not track its documents, the behavior of the
 * first release: a document is the {@link DocumentContent} it entered the conversation with, next
 * to its XML tag, and no document is registered. The documents of a process tool result are the
 * ones its gateway tool handler extracts, or the generic walker finds when it has none (see {@link
 * ToolCallResultDocumentExtractor}).
 */
final class UntrackedDocumentHandling implements DocumentHandling {

  static final String EVENT_DOCUMENTS_PREAMBLE =
      "Documents extracted from event data (<doc /> tag + content pair):";

  static final String TOOL_CALL_DOCUMENTS_PREAMBLE =
      "Documents extracted from tool calls (<doc /> tag + content pair):";

  private final ToolCallResultDocumentExtractor documentExtractor;

  UntrackedDocumentHandling(ToolCallResultDocumentExtractor documentExtractor) {
    this.documentExtractor = documentExtractor;
  }

  /** No definition may have a document parameter: the instance accepts no document. */
  @Override
  public void requireSupportedDocumentParameters(List<ToolDefinition> definitions) {
    definitions.stream()
        .filter(definition -> !definition.documentParameters().isEmpty())
        .findFirst()
        .ifPresent(definition -> {
          throw new ConnectorException(
              AgentErrorCodes.ERROR_CODE_DOCUMENT_PARAMETER_NOT_SUPPORTED,
              "Invalid tool '%s'. %s takes a document, which requires an agent instance with document reference support."
                  .formatted(
                      definition.name(),
                      documentTaker(definition.documentParameters().getFirst())));
        });
  }

  /**
   * The tool parameter that holds the document parameter, or the tool when the input schema is an
   * array and has no named parameter.
   */
  private static String documentTaker(DocumentParameter documentParameter) {
    return documentParameter.path().getFirst() instanceof DocumentParameter.Step.Property(var name)
        ? "Parameter '%s'".formatted(name)
        : "The tool";
  }

  /** A document tag followed by the document, for every document of every group. */
  static List<Content> documentPairs(
      List<ToolCallResultDocumentExtractor.ToolCallDocuments> documentGroups) {
    final var content = new ArrayList<Content>();
    for (var group : documentGroups) {
      for (var doc : group.documents()) {
        content.add(
            textContent(
                DocumentReferenceXmlTag.from(doc, group.toolCallId(), group.toolCallName())
                    .toXml()));
        content.add(DocumentContent.documentContent(doc));
      }
    }
    return content;
  }

  /** The documents as content. */
  @Override
  public MessageDocuments userPromptDocuments(UserPrompt userPrompt, MessageId messageId) {
    return new MessageDocuments(
        userPrompt.documents().stream().<Content>map(DocumentContent::documentContent).toList(),
        List.of());
  }

  /**
   * The text or the object of the event as it arrived, followed by the preamble and the tag and the
   * content of each document the extractor finds, when it finds one.
   */
  @Override
  public MessageDocuments eventContent(ToolCallResult event, MessageId messageId) {
    final var content = new ArrayList<Content>();
    content.add(
        switch (Objects.requireNonNull(
            event.content(), "The content of an event must not be empty")) {
          case String text -> textContent(text);
          case Object object -> ObjectContent.objectContent(object);
        });
    final var eventDocuments = documentExtractor.extractDocuments(List.of(event));
    if (!eventDocuments.isEmpty()) {
      content.add(textContent(EVENT_DOCUMENTS_PREAMBLE));
      content.addAll(documentPairs(eventDocuments));
    }
    return new MessageDocuments(content, List.of());
  }

  /**
   * The result as it arrived, with the tag and the document of each document its gateway tool
   * handler or the walker extracts.
   */
  @Override
  public ToolCallBatch.Entry processToolCallEntry(ToolCallResult result) {
    final var documents =
        documentExtractor.extractDocuments(List.of(result)).stream()
            .flatMap(group -> group.documents().stream())
            .toList();
    return entry(ToolCallResultContent.from(result), documents);
  }

  /**
   * The result as it arrived, with the tag and the document of each document the walker finds. An
   * effect names a document by its id, which this handling does not register, so it accepts none.
   */
  @Override
  public ToolCallBatch.Entry runtimeToolCallEntry(
      ToolCallResultContent result, List<ToolCallEffect> effects) {
    if (!effects.isEmpty()) {
      throw new IllegalArgumentException(
          "The runtime tool '%s' refers to a document by its id, which an agent instance that does not track its documents does not support"
              .formatted(result.name()));
    }
    return entry(result, ToolCallResultDocumentExtractor.documentsOf(result.content()));
  }

  /**
   * The preamble followed by the pairs, none without pairs. {@link
   * UserMessage#METADATA_TOOL_CALL_DOCUMENTS} marks it for the message window.
   */
  @Override
  public Optional<UserMessage> documentMessage(List<Content> documentMessagePairs) {
    if (documentMessagePairs.isEmpty()) {
      return Optional.empty();
    }
    final var content = new ArrayList<Content>();
    content.add(textContent(TOOL_CALL_DOCUMENTS_PREAMBLE));
    content.addAll(documentMessagePairs);
    final var metadata = new HashMap<>(MessageMetadata.defaults());
    metadata.put(UserMessage.METADATA_TOOL_CALL_DOCUMENTS, true);
    return Optional.of(UserMessage.builder().content(content).metadata(metadata).build());
  }

  /** The window as it is: its documents are content already. */
  @Override
  public ConversationSnapshot forModel(
      ConversationSnapshot window, AgentContext agentContext, DocumentFactory documentFactory) {
    return window;
  }

  /** The messages as they are stored. */
  @Override
  public List<Message> historyView(
      List<Message> messages, AgentContext agentContext, DocumentFactory documentFactory) {
    return List.copyOf(messages);
  }

  /** No call has an argument document: the instance does not know its documents. */
  @Override
  public Map<String, List<ToolCallArgumentDocument>> argumentDocuments(
      List<ToolCall> toolCalls, AgentContext agentContext, DocumentFactory documentFactory) {
    return Map.of();
  }

  /** The entry of an arrived result, without effects: the instance supports none. */
  private static ToolCallBatch.Entry entry(ToolCallResultContent result, List<Document> documents) {
    return new ToolCallBatch.Entry(
        result,
        new ArrivedResultDocuments(
            List.of(),
            documents.isEmpty()
                ? List.of()
                : documentPairs(
                    List.of(
                        new ToolCallResultDocumentExtractor.ToolCallDocuments(
                            result.id(), result.name(), documents)))),
        List.of());
  }
}
