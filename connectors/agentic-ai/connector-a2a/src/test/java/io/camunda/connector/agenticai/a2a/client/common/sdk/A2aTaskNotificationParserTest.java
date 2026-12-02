/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aTextPart;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTaskStatus;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aPartConverterImpl;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aSdkObjectConverterImpl;
import io.camunda.connector.api.document.DocumentFactory;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.a2aproject.sdk.jsonrpc.common.json.JsonUtil;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskState;
import org.a2aproject.sdk.spec.TaskStatus;
import org.a2aproject.sdk.spec.TextPart;
import org.junit.jupiter.api.Test;

class A2aTaskNotificationParserTest {

  private final A2aTaskNotificationParser parser =
      new A2aTaskNotificationParserImpl(
          new A2aSdkObjectConverterImpl(new A2aPartConverterImpl(mock(DocumentFactory.class))));

  @Test
  void parsesWrappedTaskNotification() throws Exception {
    Task task =
        Task.builder()
            .id("task-1")
            .contextId("ctx-1")
            .status(
                new TaskStatus(
                    TaskState.TASK_STATE_COMPLETED,
                    Message.builder()
                        .messageId("msg-1")
                        .contextId("ctx-1")
                        .role(Message.Role.ROLE_AGENT)
                        .parts(List.of(new TextPart("Done", null)))
                        .build(),
                    null))
            .build();
    String json = JsonUtil.toJsonStreamingEvent(task);

    var result =
        ((A2aTaskNotification.TaskNotification) parser.parse(json.getBytes(StandardCharsets.UTF_8)))
            .task();

    assertThat(json).contains("\"task\"");
    assertThat(result.id()).isEqualTo("task-1");
    assertThat(result.contextId()).isEqualTo("ctx-1");
    assertThat(result.status().state()).isEqualTo(A2aTaskStatus.TaskState.COMPLETED);
    assertThat(result.status().message().contents())
        .singleElement()
        .isInstanceOfSatisfying(
            A2aTextPart.class, part -> assertThat(part.text()).isEqualTo("Done"));
  }

  @Test
  void ignoresTimelineFieldsOfALaterProtocolVersionInTaskPush() {
    String body =
        "{\"task\":{\"id\":\"t1\",\"contextId\":\"c1\",\"status\":{\"state\":\"TASK_STATE_SUBMITTED\",\"timestamp\":\"2026-12-01T14:37:39.818Z\"},\"timeline\":[{\"message\":{\"messageId\":\"m\",\"role\":\"ROLE_USER\",\"parts\":[{\"text\":\"x\"}]},\"generation\":\"1\"}],\"metadata\":{},\"generation\":\"1\"}}";
    assertThat(parser.parse(body.getBytes(StandardCharsets.UTF_8))).isNotNull();
  }

  @Test
  void ignoresGenerationFieldOfALaterProtocolVersionInStatusPush() {
    String body =
        "{\"statusUpdate\":{\"taskId\":\"t1\",\"contextId\":\"c1\",\"status\":{\"state\":\"TASK_STATE_COMPLETED\",\"timestamp\":\"2026-12-01T14:37:40.819Z\"},\"generation\":\"4\"}}";
    assertThat(parser.parse(body.getBytes(StandardCharsets.UTF_8))).isNotNull();
  }

  @Test
  void rejectsInvalidJson() {
    assertThatThrownBy(() -> parser.parse("invalid json".getBytes(StandardCharsets.UTF_8)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void parsesAMessageNotification() throws Exception {
    Message message =
        Message.builder()
            .messageId("msg-1")
            .contextId("ctx-1")
            .role(Message.Role.ROLE_AGENT)
            .parts(List.of(new TextPart("Hi", null)))
            .build();
    String json = JsonUtil.toJsonStreamingEvent(message);

    var result = parser.parse(json.getBytes(StandardCharsets.UTF_8));

    assertThat(result)
        .isInstanceOfSatisfying(
            A2aTaskNotification.MessageNotification.class,
            n -> assertThat(n.message().messageId()).isEqualTo("msg-1"));
  }

  /** The payload that a 1.0 agent of a2a-python pushes for a status change. */
  @Test
  void parsesTheStatusUpdateOfARealAgent() {
    final var json =
        """
        {"statusUpdate":{"taskId":"t-1","contextId":"c-1","status":{"state":"TASK_STATE_WORKING","timestamp":"2026-12-01T13:11:25.620357Z"}}}
        """;

    var result = parser.parse(json.getBytes(StandardCharsets.UTF_8));

    assertThat(result)
        .isInstanceOfSatisfying(
            A2aTaskNotification.StatusUpdateNotification.class,
            n -> {
              assertThat(n.taskId()).isEqualTo("t-1");
              assertThat(n.contextId()).isEqualTo("c-1");
              assertThat(n.status().state()).isEqualTo(A2aTaskStatus.TaskState.WORKING);
            });
  }

  /** The first payload that a 1.0 agent of a2a-python pushes: a submitted task with history. */
  @Test
  void parsesTheSubmittedTaskOfARealAgent() {
    final var json =
        """
        {"task":{"id":"t-1","contextId":"c-1","status":{"state":"TASK_STATE_SUBMITTED"},"history":[{"messageId":"m-1","contextId":"c-1","taskId":"t-1","role":"ROLE_USER","parts":[{"text":"tck-long-running hello","metadata":{}}],"metadata":{}}]}}
        """;

    var result = parser.parse(json.getBytes(StandardCharsets.UTF_8));

    assertThat(result)
        .isInstanceOfSatisfying(
            A2aTaskNotification.TaskNotification.class,
            n ->
                assertThat(n.task().status().state()).isEqualTo(A2aTaskStatus.TaskState.SUBMITTED));
  }

  @Test
  void parsesAnArtifactUpdate() {
    final var json =
        """
        {"artifactUpdate":{"taskId":"t-1","contextId":"c-1","artifact":{"artifactId":"a-1","parts":[{"text":"chunk"}]}}}
        """;

    var result = parser.parse(json.getBytes(StandardCharsets.UTF_8));

    assertThat(result)
        .isInstanceOfSatisfying(
            A2aTaskNotification.ArtifactUpdateNotification.class,
            n -> assertThat(n.taskId()).isEqualTo("t-1"));
  }
}
