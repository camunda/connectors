/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.model.result;

import com.fasterxml.jackson.annotation.JsonGetter;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;
import io.camunda.connector.agenticai.common.annotation.AgenticAiRecord;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Projection of the A2A agent card. Skills without own input or output modes carry the default
 * modes of the card.
 */
@AgenticAiRecord
@JsonDeserialize(builder = A2aAgentCard.A2aAgentCardJacksonProxyBuilder.class)
public record A2aAgentCard(
    String name,
    String description,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<AgentInterface> supportedInterfaces,
    @Nullable AgentProvider provider,
    @Nullable String version,
    @Nullable String documentationUrl,
    @Nullable AgentCapabilities capabilities,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, A2aSecurityScheme> securitySchemes,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<SecurityRequirement> securityRequirements,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> defaultInputModes,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> defaultOutputModes,
    List<AgentSkill> skills,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<AgentCardSignature> signatures,
    @Nullable String iconUrl)
    implements A2aResult {

  public static final String AGENT_CARD = "agentCard";

  @Override
  @JsonGetter
  public String kind() {
    return AGENT_CARD;
  }

  @AgenticAiRecord
  @JsonDeserialize(builder = AgentSkill.AgentSkillJacksonProxyBuilder.class)
  public record AgentSkill(
      String id,
      String name,
      String description,
      List<String> tags,
      List<String> examples,
      List<String> inputModes,
      List<String> outputModes,
      @JsonInclude(JsonInclude.Include.NON_EMPTY) List<SecurityRequirement> securityRequirements) {

    public static A2aAgentCardAgentSkillBuilder builder() {
      return A2aAgentCardAgentSkillBuilder.builder();
    }

    @JsonPOJOBuilder(withPrefix = "")
    public static class AgentSkillJacksonProxyBuilder extends A2aAgentCardAgentSkillBuilder {}
  }

  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record AgentInterface(
      String url, String protocolBinding, @Nullable String tenant, String protocolVersion) {}

  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record AgentProvider(String organization, String url) {}

  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record AgentCapabilities(
      boolean streaming,
      boolean pushNotifications,
      boolean extendedAgentCard,
      @Nullable List<AgentExtension> extensions) {}

  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record AgentExtension(
      String uri,
      @Nullable String description,
      boolean required,
      @Nullable Map<String, Object> params) {}

  /** Maps each security scheme name to the scopes that the requirement needs. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record SecurityRequirement(Map<String, StringList> schemes) {}

  /** The A2A 1.0 {@code StringList} wrapper, serialized as {@code {"list": [...]}}. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record StringList(List<String> list) {}

  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record AgentCardSignature(
      @JsonProperty("protected") String protectedHeader,
      String signature,
      @Nullable Map<String, Object> header) {}

  public static A2aAgentCardBuilder builder() {
    return A2aAgentCardBuilder.builder();
  }

  @JsonPOJOBuilder(withPrefix = "")
  public static class A2aAgentCardJacksonProxyBuilder extends A2aAgentCardBuilder {}
}
