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
import io.camunda.connector.agenticai.aiagent.document.DocumentMarkerCodec;
import io.camunda.connector.agenticai.aiagent.document.DocumentReferenceXmlTag;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.MessageId;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ProviderContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ReasoningContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.tool.DocumentParameter;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistry;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.document.DocumentReference;
import io.camunda.connector.api.error.ConnectorException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The document handling of an agent instance that does not track its documents, the behavior of the
 * first release: a document is the {@link DocumentContent} it entered the conversation with, next
 * to its XML tag, and no document is registered. The documents of a process tool result, a runtime
 * tool result and an event are found at any depth and also inside a typed record ({@link
 * DocumentMarkerCodec#documents}), of every kind, without a content check. In the result of a tool
 * that a gateway tool handler manages, only the Camunda documents count: a reference of another
 * kind stays reference JSON in the result, because a remote server names it, not the process.
 */
final class UntrackedDocumentHandling implements DocumentHandling {

  static final String EVENT_DOCUMENTS_PREAMBLE =
      "Documents extracted from event data (<doc /> tag + content pair):";

  static final String TOOL_CALL_DOCUMENTS_PREAMBLE =
      "Documents extracted from tool calls (<doc /> tag + content pair):";

  private final DocumentMarkerCodec documentMarkerCodec;
  private final GatewayToolHandlerRegistry gatewayToolHandlers;

  UntrackedDocumentHandling(
      DocumentMarkerCodec documentMarkerCodec, GatewayToolHandlerRegistry gatewayToolHandlers) {
    this.documentMarkerCodec = documentMarkerCodec;
    this.gatewayToolHandlers = gatewayToolHandlers;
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

  /** A document tag followed by the document, for every document of the tool call. */
  private static List<Content> documentPairs(
      @Nullable String toolCallId, @Nullable String toolCallName, List<Document> documents) {
    final var content = new ArrayList<Content>();
    for (var doc : documents) {
      content.add(textContent(DocumentReferenceXmlTag.from(doc, toolCallId, toolCallName).toXml()));
      content.add(DocumentContent.documentContent(doc));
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
   * content of each document it holds, when it holds one.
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
    final var eventDocuments = documentsOf(Content.blocksOf(event.content()));
    if (!eventDocuments.isEmpty()) {
      content.add(textContent(EVENT_DOCUMENTS_PREAMBLE));
      content.addAll(documentPairs(event.id(), event.name(), eventDocuments));
    }
    return new MessageDocuments(content, List.of());
  }

  /**
   * The result as it arrived, with the tag and the document of each document it holds. For a tool
   * that a gateway tool handler manages, only the Camunda documents count.
   */
  @Override
  public ToolCallBatch.Entry processToolCallEntry(
      AgentContext agentContext, ToolCallResult result) {
    final var content = ToolCallResultContent.from(result);
    final var documents = documentsOf(content.content());
    final var name = result.name();
    final var managed =
        name != null
            && agentContext
                .toolDefinition(name)
                .flatMap(gatewayToolHandlers::handlerForToolDefinition)
                .isPresent();
    return entry(
        content,
        managed ? documents.stream().filter(AgentDocument::isSupported).toList() : documents);
  }

  /**
   * The result as it arrived, with the tag and the document of each document it holds. An effect
   * names a document by its id, which this handling does not register, so it accepts none.
   */
  @Override
  public ToolCallBatch.Entry runtimeToolCallEntry(
      ToolCallResultContent result, List<ToolCallEffect> effects) {
    if (!effects.isEmpty()) {
      throw new IllegalArgumentException(
          "The runtime tool '%s' refers to a document by its id, which an agent instance that does not track its documents does not support"
              .formatted(result.name()));
    }
    return entry(result, documentsOf(result.content()));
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

  /**
   * The documents of the blocks, in order of appearance: the document of a {@link DocumentContent}
   * block and the documents in an {@link ObjectContent} block, of every kind. A document that
   * occurs more than once is kept at its first occurrence, by its reference.
   */
  private List<Document> documentsOf(List<Content> blocks) {
    final var documents = new ArrayList<Document>();
    for (final var block : blocks) {
      switch (block) {
        case DocumentContent documentContent -> documents.add(documentContent.document());
        case ObjectContent objectContent ->
            documents.addAll(documentMarkerCodec.documents(objectContent.content()));
        // only document and object blocks hold live documents
        case TextContent ignored -> {}
        case ReasoningContent ignored -> {}
        case ProviderContent ignored -> {}
      }
    }
    final var seen = new HashSet<DocumentReference>();
    return documents.stream().filter(document -> seen.add(document.reference())).toList();
  }

  /** The entry of an arrived result, without effects: the instance supports none. */
  private static ToolCallBatch.Entry entry(ToolCallResultContent result, List<Document> documents) {
    return new ToolCallBatch.Entry(
        result,
        new ArrivedResultDocuments(List.of(), documentPairs(result.id(), result.name(), documents)),
        List.of());
  }
}
