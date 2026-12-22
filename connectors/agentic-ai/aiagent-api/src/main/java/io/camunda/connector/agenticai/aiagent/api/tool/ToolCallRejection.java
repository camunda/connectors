/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.tool;

/**
 * The rejection of one tool call.
 *
 * @param toolCallId the {@code id} of the rejected tool call
 * @param reason the rejection text of the tool call, which is its tool call result for the model
 */
public record ToolCallRejection(String toolCallId, String reason) {}
