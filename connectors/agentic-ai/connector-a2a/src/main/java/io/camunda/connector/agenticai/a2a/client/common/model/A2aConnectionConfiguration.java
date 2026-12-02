/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.model;

import io.camunda.connector.agenticai.a2a.client.common.model.auth.Authentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.NoAuthentication;
import io.camunda.connector.agenticai.common.validation.HttpUrl;
import io.camunda.connector.api.annotation.FEEL;
import io.camunda.connector.generator.java.annotation.FeelMode;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record A2aConnectionConfiguration(
    @NotBlank
        @HttpUrl
        @FEEL
        @TemplateProperty(
            group = "connection",
            label = "A2A server URL",
            description = "The base URL of the A2A server.",
            type = TemplateProperty.PropertyType.String,
            feel = FeelMode.optional)
        String url,
    @FEEL
        @TemplateProperty(
            group = "connection",
            label = "Agent card location",
            description =
                "Optional path to the agent card endpoint relative to the base server URL, defaults to <code>.well-known/agent-card.json</code>.",
            type = TemplateProperty.PropertyType.String,
            feel = FeelMode.optional,
            optional = true)
        String agentCardLocation,
    @FEEL
        @TemplateProperty(
            group = "connection",
            label = "Authenticate Agent Card request",
            description =
                "Send the credentials when the Agent Card is fetched. Use this when a gateway protects the card.",
            type = TemplateProperty.PropertyType.Boolean,
            defaultValue = "false",
            defaultValueType = TemplateProperty.DefaultValueType.Boolean,
            optional = true)
        @Nullable Boolean authenticateAgentCardRequest,
    @FEEL
        @TemplateProperty(
            group = "connection",
            label = "Additional trusted hosts",
            description =
                "Hosts besides the server URL host that may receive credentials, as a list. Use this when the Agent Card declares an interface on another host.",
            tooltip =
                "The client sends credentials only to interfaces on the host of the server URL. For a split deployment, list the other hosts here, for example <code>[\"grpc.example.com\"]</code>.",
            feel = FeelMode.required,
            optional = true)
        @Nullable List<String> additionalTrustedHosts,
    @Valid @Nullable Authentication authentication) {

  public A2aConnectionConfiguration {
    if (authentication == null) {
      authentication = new NoAuthentication();
    }
  }

  public A2aConnectionConfiguration(String url, String agentCardLocation) {
    this(url, agentCardLocation, null, null, null);
  }

  public boolean authenticatesAgentCardRequest() {
    return Boolean.TRUE.equals(authenticateAgentCardRequest);
  }
}
