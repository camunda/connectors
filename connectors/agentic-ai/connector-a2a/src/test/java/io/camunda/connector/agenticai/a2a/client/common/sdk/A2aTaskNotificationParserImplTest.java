/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTaskStatus;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aPartConverterImpl;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aSdkObjectConverterImpl;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class A2aTaskNotificationParserImplTest {

  private final A2aTaskNotificationParser parser =
      new A2aTaskNotificationParserImpl(new A2aSdkObjectConverterImpl(new A2aPartConverterImpl()));

  private static byte[] bytes(String json) {
    return json.getBytes(StandardCharsets.UTF_8);
  }

  @Test
  void parsesWrappedTask() {
    final var task =
        parser.parse(
            bytes(
                """
                {"task": {"id": "task-1", "contextId": "ctx-1",
                  "status": {"state": "TASK_STATE_WORKING"}}}
                """));

    assertThat(task.id()).isEqualTo("task-1");
    assertThat(task.contextId()).isEqualTo("ctx-1");
    assertThat(task.status().state()).isEqualTo(A2aTaskStatus.TaskState.WORKING);
  }

  @Test
  void parsesBareTask() {
    final var task =
        parser.parse(
            bytes(
                """
                {"id": "task-2", "contextId": "ctx-2",
                  "status": {"state": "TASK_STATE_COMPLETED"}}
                """));

    assertThat(task.id()).isEqualTo("task-2");
    assertThat(task.status().state()).isEqualTo(A2aTaskStatus.TaskState.COMPLETED);
  }

  @Test
  void rejectsStatusUpdateEvent() {
    assertThatThrownBy(() ->
            parser.parse(
                bytes(
                    """
                    {"statusUpdate": {"taskId": "task-3", "contextId": "ctx-3",
                      "status": {"state": "TASK_STATE_WORKING"}}}
                    """)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Unsupported A2A push notification payload");
  }

  @Test
  void rejectsInvalidJson() {
    assertThatThrownBy(() -> parser.parse(bytes("not json")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Could not parse A2A push notification payload");
  }

  @Test
  void rejectsEmptyPayload() {
    assertThatThrownBy(() -> parser.parse(bytes("")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Could not parse A2A push notification payload");
  }
}
