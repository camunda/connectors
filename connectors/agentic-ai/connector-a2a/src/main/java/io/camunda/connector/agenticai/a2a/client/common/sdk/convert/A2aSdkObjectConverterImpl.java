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
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aSecurityScheme;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTask;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTaskStatus;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.a2aproject.sdk.spec.APIKeySecurityScheme;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentSkill;
import org.a2aproject.sdk.spec.AuthorizationCodeOAuthFlow;
import org.a2aproject.sdk.spec.ClientCredentialsOAuthFlow;
import org.a2aproject.sdk.spec.DeviceCodeOAuthFlow;
import org.a2aproject.sdk.spec.HTTPAuthSecurityScheme;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.MutualTLSSecurityScheme;
import org.a2aproject.sdk.spec.OAuth2SecurityScheme;
import org.a2aproject.sdk.spec.OAuthFlows;
import org.a2aproject.sdk.spec.OpenIdConnectSecurityScheme;
import org.a2aproject.sdk.spec.SecurityRequirement;
import org.a2aproject.sdk.spec.SecurityScheme;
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
        .supportedInterfaces(
            mapList(
                agentCard.supportedInterfaces(),
                i ->
                    new A2aAgentCard.AgentInterface(
                        i.url(), i.protocolBinding(), i.tenant(), i.protocolVersion())))
        .provider(
            agentCard.provider() == null
                ? null
                : new A2aAgentCard.AgentProvider(
                    agentCard.provider().organization(), agentCard.provider().url()))
        .version(agentCard.version())
        .documentationUrl(agentCard.documentationUrl())
        .capabilities(convertCapabilities(agentCard.capabilities()))
        .securitySchemes(convertSecuritySchemes(agentCard.securitySchemes()))
        .securityRequirements(
            mapList(agentCard.securityRequirements(), A2aSdkObjectConverterImpl::convert))
        .defaultInputModes(agentCard.defaultInputModes())
        .defaultOutputModes(agentCard.defaultOutputModes())
        .skills(mapList(agentCard.skills(), skill -> convertSkill(agentCard, skill)))
        .signatures(
            mapList(
                agentCard.signatures(),
                s ->
                    new A2aAgentCard.AgentCardSignature(
                        s.protectedHeader(), s.signature(), s.header())))
        .iconUrl(agentCard.iconUrl())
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
        .securityRequirements(
            mapList(skill.securityRequirements(), A2aSdkObjectConverterImpl::convert))
        .build();
  }

  private static A2aAgentCard.@Nullable AgentCapabilities convertCapabilities(
      @Nullable AgentCapabilities capabilities) {
    if (capabilities == null) {
      return null;
    }
    return new A2aAgentCard.AgentCapabilities(
        capabilities.streaming(),
        capabilities.pushNotifications(),
        capabilities.extendedAgentCard(),
        mapList(
            capabilities.extensions(),
            e ->
                new A2aAgentCard.AgentExtension(
                    e.uri(), e.description(), e.required(), e.params())));
  }

  private static A2aAgentCard.SecurityRequirement convert(SecurityRequirement requirement) {
    final var schemes = new LinkedHashMap<String, A2aAgentCard.StringList>();
    requirement
        .schemes()
        .forEach((name, scopes) -> schemes.put(name, new A2aAgentCard.StringList(scopes)));
    return new A2aAgentCard.SecurityRequirement(schemes);
  }

  private static Map<String, A2aSecurityScheme> convertSecuritySchemes(
      @Nullable Map<String, SecurityScheme> schemes) {
    final var result = new LinkedHashMap<String, A2aSecurityScheme>();
    if (schemes != null) {
      schemes.forEach((name, scheme) -> result.put(name, convert(scheme)));
    }
    return result;
  }

  private static A2aSecurityScheme convert(SecurityScheme scheme) {
    return switch (scheme) {
      case HTTPAuthSecurityScheme http ->
          new A2aSecurityScheme.HttpAuth(http.scheme(), http.bearerFormat(), http.description());
      case APIKeySecurityScheme apiKey ->
          new A2aSecurityScheme.ApiKey(
              apiKey.location().asString(), apiKey.name(), apiKey.description());
      case OAuth2SecurityScheme oauth2 ->
          new A2aSecurityScheme.OAuth2(
              convert(oauth2.flows()), oauth2.oauth2MetadataUrl(), oauth2.description());
      case OpenIdConnectSecurityScheme oidc ->
          new A2aSecurityScheme.OpenIdConnect(oidc.openIdConnectUrl(), oidc.description());
      case MutualTLSSecurityScheme mtls -> new A2aSecurityScheme.MutualTls(mtls.description());
    };
  }

  private static A2aSecurityScheme.OAuthFlows convert(OAuthFlows flows) {
    final AuthorizationCodeOAuthFlow code = flows.authorizationCode();
    final ClientCredentialsOAuthFlow client = flows.clientCredentials();
    final DeviceCodeOAuthFlow device = flows.deviceCode();
    return new A2aSecurityScheme.OAuthFlows(
        code == null
            ? null
            : new A2aSecurityScheme.AuthorizationCodeFlow(
                code.authorizationUrl(),
                code.tokenUrl(),
                code.refreshUrl(),
                code.scopes(),
                code.pkceRequired()),
        client == null
            ? null
            : new A2aSecurityScheme.ClientCredentialsFlow(
                client.tokenUrl(), client.refreshUrl(), client.scopes()),
        device == null
            ? null
            : new A2aSecurityScheme.DeviceCodeFlow(
                device.deviceAuthorizationUrl(),
                device.tokenUrl(),
                device.refreshUrl(),
                device.scopes()));
  }

  private static <S extends Enum<S>, T> T mapEnum(Map<S, T> table, @Nullable S value, T unknown) {
    final T mapped = value == null ? null : table.get(value);
    return mapped == null ? unknown : mapped;
  }

  private static <S, T> List<T> mapList(@Nullable List<S> source, Function<S, T> mapper) {
    return source == null ? List.of() : source.stream().map(mapper).toList();
  }
}
