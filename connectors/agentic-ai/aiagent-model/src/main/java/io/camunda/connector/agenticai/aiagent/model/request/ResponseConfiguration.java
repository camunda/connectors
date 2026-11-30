/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.request;

import org.jspecify.annotations.Nullable;

/** What the agent returns as its response. */
public interface ResponseConfiguration {

  /**
   * The format of the model response.
   *
   * @return the response format
   */
  ResponseFormatConfiguration format();

  /**
   * Whether the response includes the assistant message of the model.
   *
   * @return {@code true} to include the assistant message; {@code false} or {@code null} to leave
   *     it out
   */
  @Nullable Boolean includeAssistantMessage();
}
