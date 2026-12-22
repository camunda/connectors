/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agentinstance;

import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.api.document.Document;

/**
 * A document that a tool call got in its arguments, and the handle that stands for it in the
 * arguments.
 *
 * @param handle the handle of the document
 * @param document the document, a Camunda document
 */
public record ToolCallArgumentDocument(AgentDocumentHandle handle, Document document) {}
