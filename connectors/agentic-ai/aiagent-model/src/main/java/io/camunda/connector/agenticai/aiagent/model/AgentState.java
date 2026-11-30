/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model;

/** The lifecycle state of an agent, see {@link AgentContext#state()}. */
public enum AgentState {
  /** The agent has not loaded its tool definitions yet. */
  INITIALIZING,
  /** The agent waits for the results of the tool discovery tool calls. */
  TOOL_DISCOVERY,
  /** The agent has its tool definitions and handles requests. */
  READY
}
