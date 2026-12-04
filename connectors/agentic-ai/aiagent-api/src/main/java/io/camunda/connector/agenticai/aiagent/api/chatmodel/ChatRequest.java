/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.chatmodel;

import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;

/**
 * What a {@link ChatModel} needs for one round-trip against a provider.
 *
 * <p>The snapshot holds the content as the model reads it: the agent expands the stored documents
 * of an agent instance that tracks its documents into the handles of the documents and, where a
 * document is delivered as content, the document, before it builds the request.
 */
public record ChatRequest(AgentExecutionContext executionContext, ConversationSnapshot snapshot) {}
