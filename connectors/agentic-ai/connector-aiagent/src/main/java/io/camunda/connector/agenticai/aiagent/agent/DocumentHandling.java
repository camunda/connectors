/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolCallEffect;
import io.camunda.connector.agenticai.aiagent.conversation.AgentInput.UserPrompt;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentIdCollisionException;
import io.camunda.connector.agenticai.aiagent.model.document.UnsupportedDocumentReferenceException;
import io.camunda.connector.agenticai.aiagent.model.message.MessageId;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.error.ConnectorException;
import java.util.List;

/**
 * How the steps of a job treat the documents of the agent instance: the content that documents
 * become in the input of a turn, the documents that enter the agent context with it, and the
 * messages the model gets. The {@link DocumentHandlingResolver} resolves it once per job from
 * whether the instance {@link AgentContext#tracksDocuments() tracks its documents}; the steps call
 * it and never decide on the handling themselves.
 *
 * <p>An instance that tracks its documents shows the model a handle for each document and registers
 * the documents in its agent context; it accepts Camunda documents only. An instance that does not
 * track its documents keeps each document as content next to its XML tag, as in the first release,
 * and registers none.
 *
 * <p>The handling holds no documents of the agent.
 */
public sealed interface DocumentHandling
    permits TrackedDocumentHandling, UntrackedDocumentHandling {

  /**
   * The content a message gets for its documents, and the documents that enter the agent context
   * with the message.
   *
   * @param documents empty for an agent instance that does not track its documents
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
   * parameter} takes a document, which only an agent instance that tracks its documents accepts.
   *
   * @throws ConnectorException with the code {@code DOCUMENT_PARAMETER_NOT_SUPPORTED} for the first
   *     definition with a document parameter if the instance does not track its documents
   */
  void requireSupportedDocumentParameters(List<ToolDefinition> definitions);

  /**
   * The documents of the user prompt for its user message: the handle blocks with the delivery of
   * the prompt and the documents to register, or the documents as content.
   *
   * @param messageId the id of the user message, the origin of the documents
   * @throws UnsupportedDocumentReferenceException if the instance tracks its documents and a
   *     document of the prompt is not a Camunda document
   */
  MessageDocuments userPromptDocuments(UserPrompt userPrompt, MessageId messageId);

  /**
   * The documents of an event for its user message, after a preamble, or no content when the event
   * holds no document.
   *
   * @param event the event, a tool call result without id and name
   * @param messageId the id of the user message, the origin of the documents
   * @throws UnsupportedDocumentReferenceException if the instance tracks its documents and a
   *     document of the event is not a Camunda document
   */
  MessageDocuments eventDocuments(ToolCallResult event, MessageId messageId);

  /**
   * The entry of a result of a process tool call, also of a call that an event cancelled.
   *
   * @throws UnsupportedDocumentReferenceException if the instance tracks its documents and a
   *     document of the result is not a Camunda document
   */
  ToolCallBatch.Entry processToolCallEntry(ToolCallResult result);

  /**
   * The entry of a result of a runtime tool call, with the effects the result asks of the agent.
   *
   * @throws UnsupportedDocumentReferenceException if the instance tracks its documents and a
   *     document of the result is not a Camunda document
   */
  ToolCallBatch.Entry runtimeToolCallEntry(
      ToolCallResultContent result, List<ToolCallEffect> effects);

  /**
   * The input of the turn that follows the batch, built from its results in call order (see {@link
   * ToolCallResultsInputBuilder}).
   *
   * @param agentContext the agent context as of the start of the batch
   * @throws IllegalStateException if a call of the batch has no result
   * @throws IllegalArgumentException if an effect of a result names a document that is neither
   *     known to {@code agentContext} nor returned by the result, or if the instance does not track
   *     its documents and a result has an effect
   * @throws AgentDocumentIdCollisionException if the instance tracks its documents and a document
   *     of a result that has an effect gets the id of a different document that the agent knows
   */
  TurnInput toolCallResultsInput(AgentContext agentContext, ToolCallBatch batch);

  /**
   * The snapshot the model is called with: the messages of the window with their document blocks
   * expanded with the documents of {@code agentContext} for an instance that tracks its documents
   * (see {@link io.camunda.connector.agenticai.aiagent.document.DocumentExpander}), and the window
   * as it is for one that does not.
   *
   * @param documentFactory the document factory of the job, which restores the documents in the
   *     document store of the physical tenant of the job
   */
  ConversationSnapshot forModel(
      ConversationSnapshot window, AgentContext agentContext, DocumentFactory documentFactory);
}
