/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model;

/**
 * The names of the agent instance features. An agent instance gets its features when it is created
 * and keeps them, see {@link AgentContext#features()}.
 */
public final class AgentFeatures {

  /**
   * Offers the runtime tools (see {@code RuntimeTool}) and reserves their names against the tools
   * of the process. An instance created without it offers no runtime tool and checks no tool name
   * against runtime tool names.
   */
  public static final String RUNTIME_TOOLS = "runtimeTools";

  /**
   * Keeps the documents of the conversation in the agent documents of the agent context, shows the
   * model a handle for each of them and offers the tools of the agent that work with the documents.
   * An instance created without it keeps the document handling it was created with.
   */
  public static final String DOCUMENTS = "documents";

  private AgentFeatures() {}
}
