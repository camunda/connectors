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
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.message.MessageId;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.tool.DocumentParameter;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.error.ConnectorException;
import java.util.ArrayList;
import java.util.List;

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

  private final ToolCallResultDocumentExtractor documentExtractor;
  private final ToolCallResultsInputBuilder toolCallResultsInputBuilder;

  UntrackedDocumentHandling(
      ToolCallResultDocumentExtractor documentExtractor,
      ToolCallResultsInputBuilder toolCallResultsInputBuilder) {
    this.documentExtractor = documentExtractor;
    this.toolCallResultsInputBuilder = toolCallResultsInputBuilder;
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

  /** The documents as content. */
  @Override
  public MessageDocuments userPromptDocuments(UserPrompt userPrompt, MessageId messageId) {
    return new MessageDocuments(
        userPrompt.documents().stream().<Content>map(DocumentContent::documentContent).toList(),
        List.of());
  }

  /** The preamble followed by the tag and the content of each document the extractor finds. */
  @Override
  public MessageDocuments eventDocuments(ToolCallResult event, MessageId messageId) {
    final var eventDocuments = documentExtractor.extractDocuments(List.of(event));
    if (eventDocuments.isEmpty()) {
      return new MessageDocuments(List.of(), List.of());
    }
    final var content = new ArrayList<Content>();
    content.add(textContent(EVENT_DOCUMENTS_PREAMBLE));
    content.addAll(ToolCallResultsInputBuilder.documentPairs(eventDocuments));
    return new MessageDocuments(content, List.of());
  }

  /** The documents of the entry are the ones its gateway tool handler or the walker extracts. */
  @Override
  public ToolCallBatch.Entry processToolCallEntry(ToolCallResult result) {
    return ToolCallBatch.Entry.from(result, documentExtractor);
  }

  /** The documents of the entry are the ones the generic walker finds. */
  @Override
  public ToolCallBatch.Entry runtimeToolCallEntry(
      ToolCallResultContent result, List<ToolCallEffect> effects) {
    return ToolCallBatch.Entry.from(result, effects);
  }

  @Override
  public TurnInput toolCallResultsInput(AgentContext agentContext, ToolCallBatch batch) {
    return toolCallResultsInputBuilder.inputWithDocumentMessage(batch);
  }

  @Override
  public ConversationSnapshot forModel(
      ConversationSnapshot window, AgentContext agentContext, DocumentFactory documentFactory) {
    return window;
  }
}
