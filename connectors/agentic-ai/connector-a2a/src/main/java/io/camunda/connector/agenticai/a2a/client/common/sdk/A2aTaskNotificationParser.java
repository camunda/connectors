/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk;

import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTask;

/** Parses the payload of a push notification that a remote agent sends to a webhook. */
public interface A2aTaskNotificationParser {

  /**
   * Parses the payload into a task.
   *
   * @throws IllegalArgumentException if the payload is not a task
   */
  A2aTask parse(byte[] payload);
}
