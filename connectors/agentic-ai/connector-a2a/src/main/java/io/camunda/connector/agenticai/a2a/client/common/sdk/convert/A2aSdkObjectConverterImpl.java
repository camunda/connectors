/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.convert;

import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aAgentCard;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aArtifact;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aMessage;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTask;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTaskStatus;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentSkill;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskState;
import org.a2aproject.sdk.spec.TaskStatus;
import org.apache.commons.collections4.CollectionUtils;
import org.jspecify.annotations.Nullable;

public class A2aSdkObjectConverterImpl implements A2aSdkObjectConverter {

  /** Protocol values without an entry, including unspecified ones, map to {@code unknown}. */
  private static final Map<TaskState, A2aTaskStatus.TaskState> TASK_STATES =
      new EnumMap<>(
          Map.of(
              TaskState.TASK_STATE_SUBMITTED, A2aTaskStatus.TaskState.SUBMITTED,
              TaskState.TASK_STATE_WORKING, A2aTaskStatus.TaskState.WORKING,
              TaskState.TASK_STATE_INPUT_REQUIRED, A2aTaskStatus.TaskState.INPUT_REQUIRED,
              TaskState.TASK_STATE_AUTH_REQUIRED, A2aTaskStatus.TaskState.AUTH_REQUIRED,
              TaskState.TASK_STATE_COMPLETED, A2aTaskStatus.TaskState.COMPLETED,
              TaskState.TASK_STATE_CANCELED, A2aTaskStatus.TaskState.CANCELED,
              TaskState.TASK_STATE_FAILED, A2aTaskStatus.TaskState.FAILED,
              TaskState.TASK_STATE_REJECTED, A2aTaskStatus.TaskState.REJECTED));

  private static final Map<Message.Role, A2aMessage.Role> ROLES =
      new EnumMap<>(
          Map.of(
              Message.Role.ROLE_USER, A2aMessage.Role.USER,
              Message.Role.ROLE_AGENT, A2aMessage.Role.AGENT));

  private final A2aPartConverter partConverter;

  public A2aSdkObjectConverterImpl(A2aPartConverter partConverter) {
    this.partConverter = partConverter;
  }

  @Override
  public A2aMessage convert(Message message) {
    return A2aMessage.builder()
        .role(mapEnum(ROLES, message.role(), A2aMessage.Role.UNKNOWN))
        .messageId(message.messageId())
        .contextId(message.contextId())
        .referenceTaskIds(message.referenceTaskIds())
        .taskId(message.taskId())
        .metadata(message.metadata())
        .extensions(message.extensions())
        .parts(partConverter.convert(message.parts()))
        .build();
  }

  @Override
  public A2aTask convert(Task task) {
    return A2aTask.builder()
        .id(task.id())
        .contextId(task.contextId())
        .status(convertStatus(task.status()))
        .metadata(task.metadata())
        .artifacts(convertArtifacts(task))
        .history(mapList(task.history(), this::convert))
        .build();
  }

  @Override
  public A2aAgentCard convert(AgentCard agentCard) {
    return A2aAgentCard.builder()
        .name(agentCard.name())
        .description(agentCard.description())
        .version(agentCard.version())
        .skills(mapList(agentCard.skills(), skill -> convertSkill(agentCard, skill)))
        .build();
  }

  private List<A2aArtifact> convertArtifacts(Task task) {
    return mapList(
        task.artifacts(),
        artifact ->
            A2aArtifact.builder()
                .artifactId(artifact.artifactId())
                .name(artifact.name())
                .description(artifact.description())
                .metadata(artifact.metadata())
                .extensions(artifact.extensions())
                .parts(partConverter.convert(artifact.parts()))
                .build());
  }

  private A2aTaskStatus convertStatus(TaskStatus status) {
    return A2aTaskStatus.builder()
        .state(mapEnum(TASK_STATES, status.state(), A2aTaskStatus.TaskState.UNKNOWN))
        .message(status.message() != null ? convert(status.message()) : null)
        .timestamp(status.timestamp())
        .build();
  }

  private static A2aAgentCard.AgentSkill convertSkill(AgentCard agentCard, AgentSkill skill) {
    return A2aAgentCard.AgentSkill.builder()
        .id(skill.id())
        .name(skill.name())
        .description(skill.description())
        .tags(skill.tags())
        .examples(skill.examples())
        .inputModes(
            CollectionUtils.isEmpty(skill.inputModes())
                ? agentCard.defaultInputModes()
                : skill.inputModes())
        .outputModes(
            CollectionUtils.isEmpty(skill.outputModes())
                ? agentCard.defaultOutputModes()
                : skill.outputModes())
        .build();
  }

  private static <S extends Enum<S>, T> T mapEnum(Map<S, T> table, @Nullable S value, T unknown) {
    return value == null ? unknown : table.getOrDefault(value, unknown);
  }

  private static <S, T> List<T> mapList(@Nullable List<S> source, Function<S, T> mapper) {
    return source == null ? List.of() : source.stream().map(mapper).toList();
  }
}
