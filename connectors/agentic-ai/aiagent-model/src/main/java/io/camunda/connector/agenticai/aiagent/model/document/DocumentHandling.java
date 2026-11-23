/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.document;

import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;

/**
 * How an agent instance handles the documents of its conversation, fixed when the instance is
 * created.
 */
public sealed interface DocumentHandling {

  /**
   * Whether a tool with this definition can be offered to an agent instance with this handling. An
   * instance that does not track its documents takes no document, so it cannot be offered a tool
   * with a {@link ToolDefinition#documentParameters() document parameter}; an instance that tracks
   * its documents can be offered every tool.
   */
  boolean canOffer(ToolDefinition definition);

  /**
   * The agent instance does not track its documents: a document is the {@code DocumentContent} it
   * entered the conversation with, and the model sees the XML tag format of the first release.
   */
  record Untracked() implements DocumentHandling {

    @Override
    public boolean canOffer(ToolDefinition definition) {
      return definition.documentParameters().isEmpty();
    }
  }

  /**
   * The agent instance tracks its documents: the conversation holds an {@code AgentDocumentContent}
   * for each of them and {@code documents} holds what the references stand for.
   *
   * @param documents the documents the agent knows
   */
  record Tracked(AgentDocuments documents) implements DocumentHandling {

    @Override
    public boolean canOffer(ToolDefinition definition) {
      return true;
    }
  }
}
