/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import io.camunda.connector.agenticai.aiagent.agentinstance.ToolCallArgumentDocument;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolCallEffect;
import io.camunda.connector.agenticai.aiagent.conversation.AgentInput.UserPrompt;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentFeatures;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.UnsupportedDocumentReferenceException;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.MessageId;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.error.ConnectorException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * How the documents of the agent instance are treated: the content that documents become in the
 * input of a turn, the documents that enter the agent context with it, and the messages the model
 * gets. It differs for an instance that tracks its documents (the {@link AgentFeatures#DOCUMENTS}
 * feature) and an instance that does not.
 *
 * <p>The handling holds no documents of the agent.
 */
public sealed interface DocumentHandling
    permits TrackedDocumentHandling, UntrackedDocumentHandling {

  /**
   * The content a message gets for its documents, and the documents that enter the agent context
   * with the message.
   *
   * @param documents the documents to register in the agent context
   */
  record MessageDocuments(List<Content> content, List<AgentDocument> documents) {

    public MessageDocuments {
      content = List.copyOf(content);
      documents = List.copyOf(documents);
    }
  }

  /**
   * Checks the definitions of the tools offered to the model in a job, the tools of the process and
   * the enabled runtime tools. A tool with a {@link ToolDefinition#documentParameters() document
   * parameter} takes a document.
   *
   * @throws ConnectorException with the code {@code DOCUMENT_PARAMETER_NOT_SUPPORTED} for the first
   *     definition with a document parameter if the handling accepts no documents
   */
  void requireSupportedDocumentParameters(List<ToolDefinition> definitions);

  /**
   * The content the user message gets for the documents of the user prompt, and the documents to
   * register.
   *
   * @param messageId the id of the user message, the origin of the documents
   * @throws UnsupportedDocumentReferenceException if the handling does not accept a document of the
   *     prompt
   */
  MessageDocuments userPromptDocuments(UserPrompt userPrompt, MessageId messageId);

  /**
   * The content of the user message of an event, and the documents to register.
   *
   * @param event the event, a tool call result without id and name, whose content is not empty: not
   *     null, not blank text, not an empty collection and not an empty map
   * @param messageId the id of the user message, the origin of the documents
   * @throws UnsupportedDocumentReferenceException if the handling does not accept a document of the
   *     event
   */
  MessageDocuments eventContent(ToolCallResult event, MessageId messageId);

  /**
   * The entry of a result of a process tool call, also of a call that an event cancelled, when it
   * arrives: its stored form and its documents, without effects.
   *
   * @param result the result as the process returned it, after the transformation of its gateway
   *     tool handler
   * @throws UnsupportedDocumentReferenceException if the handling does not accept a document of the
   *     result
   */
  ToolCallBatch.Entry processToolCallEntry(ToolCallResult result);

  /**
   * The entry of a result of a runtime tool call, when it arrives: its stored form, its documents
   * and its effects, after the check of the effects.
   *
   * @param effects what the result asks of the agent besides its content
   * @throws UnsupportedDocumentReferenceException if the handling does not accept a document of the
   *     result
   * @throws IllegalArgumentException if the handling does not accept an effect of {@code effects}
   */
  ToolCallBatch.Entry runtimeToolCallEntry(
      ToolCallResultContent result, List<ToolCallEffect> effects);

  /**
   * The user message that follows the tool call result message of a batch with the documents of its
   * results, or none.
   *
   * @param documentMessagePairs the {@link ArrivedResultDocuments#documentMessagePairs() pairs} of
   *     the results of the batch, in call order
   */
  Optional<UserMessage> documentMessage(List<Content> documentMessagePairs);

  /**
   * The snapshot the model is called with: the messages of the window with their documents as the
   * model reads them.
   *
   * @param agentContext the agent context with the documents of the window registered
   * @param documentFactory the document factory of the job, which restores the documents in the
   *     document store of the physical tenant of the job
   */
  ConversationSnapshot forModel(
      ConversationSnapshot window, AgentContext agentContext, DocumentFactory documentFactory);

  /**
   * The history view of the results that arrived in a job that ends in a deferred completion: the
   * results of the {@link #historyView} of one tool call result message with {@code results},
   * against {@code agentContext} with {@code documents} registered in memory, in the order of
   * {@code results}. The view of each result equals the result item that the start of the turn
   * writes for it, with one known limit (ADR 022): a Camunda document that is new in the batch and
   * that two results return with different metadata shows the metadata of its own result here,
   * while the start of the turn shows the metadata of the first result in call order. The messages
   * the handling adds for the history are written only at the start of the turn.
   *
   * @param results the arrived results in their stored form, in call order
   * @param documents the documents of the arrived results, in call order
   * @param agentContext the agent context of the job, which the documents are registered in
   * @param documentFactory the document factory of the job, which restores the documents in the
   *     document store of the physical tenant of the job
   */
  default List<ToolCallResultContent> historyViewOfArrivedResults(
      List<ToolCallResultContent> results,
      List<AgentDocument> documents,
      AgentContext agentContext,
      DocumentFactory documentFactory) {
    final var view =
        historyView(
            List.of(ToolCallResultMessage.builder().results(results).build()),
            agentContext.withDocuments(agentContext.documents().register(documents)),
            documentFactory);
    return view.stream()
        .filter(ToolCallResultMessage.class::isInstance)
        .map(ToolCallResultMessage.class::cast)
        .flatMap(message -> message.results().stream())
        .toList();
  }

  /**
   * The history view of messages: what the agent instance history shows for each message, in the
   * order of {@code messages}, with the messages the handling adds for the history. A view message
   * keeps the id of its message and a view result the id of its result. The view of a message
   * depends only on the message and the documents of the agent, never on the model or the other
   * messages.
   *
   * @param agentContext the agent context with the documents of the messages registered
   * @param documentFactory the document factory of the job, which restores the documents in the
   *     document store of the physical tenant of the job
   */
  List<Message> historyView(
      List<Message> messages, AgentContext agentContext, DocumentFactory documentFactory);

  /**
   * The documents that tool calls got in their arguments, for the agent instance history: for each
   * call that is not rejected, the documents that the agent knows and whose handles the arguments
   * hold, at any depth, each once, in the order of their first handle. A call without such a
   * document has no entry. A handle with an id that the agent does not know names no document. A
   * handling that accepts no documents returns no entry for any call.
   *
   * @param toolCalls the tool calls, with their rejection if the call was rejected
   * @param agentContext the agent context with the documents that the arguments name
   * @param documentFactory the document factory of the job, which restores the documents in the
   *     document store of the physical tenant of the job
   * @return the argument documents by the id of the tool call
   */
  Map<String, List<ToolCallArgumentDocument>> argumentDocuments(
      List<ToolCall> toolCalls, AgentContext agentContext, DocumentFactory documentFactory);
}
