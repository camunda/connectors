/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk;

import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aMessage;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTask;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTaskStatus;

/**
 * One push notification of a remote agent. A 1.0 agent pushes each event on its own, as a task, a
 * message, a status update or an artifact update.
 */
public sealed interface A2aTaskNotification {

  /** The agent pushed a full task. */
  record TaskNotification(A2aTask task) implements A2aTaskNotification {}

  /** The agent pushed a message. */
  record MessageNotification(A2aMessage message) implements A2aTaskNotification {}

  /** The agent pushed a new status of a task, without its artifacts. */
  record StatusUpdateNotification(String taskId, String contextId, A2aTaskStatus status)
      implements A2aTaskNotification {}

  /** The agent pushed an artifact update. The webhook acknowledges it and drops it. */
  record ArtifactUpdateNotification(String taskId, String contextId)
      implements A2aTaskNotification {}
}
