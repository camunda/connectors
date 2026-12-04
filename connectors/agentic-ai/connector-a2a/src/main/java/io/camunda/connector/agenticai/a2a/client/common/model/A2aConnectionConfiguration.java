/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.model;

import io.camunda.connector.agenticai.common.validation.HttpUrl;
import io.camunda.connector.api.annotation.FEEL;
import io.camunda.connector.generator.java.annotation.FeelMode;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.hostvalidator.VerifiedHost;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record A2aConnectionConfiguration(
    @NotBlank
        @HttpUrl
        @VerifiedHost(isUri = true)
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
            label = "Additional trusted hosts",
            description = "Warning: These hosts may receive your credentials.",
            tooltip =
                "The client sends requests and credentials only to the host of the server URL. Use this when the Agent Card declares an interface on another host, for example <code>[\"grpc.example.com\"]</code>.",
            feel = FeelMode.required,
            optional = true)
        @Nullable List<@VerifiedHost String> additionalTrustedHosts) {

  public A2aConnectionConfiguration(String url, String agentCardLocation) {
    this(url, agentCardLocation, null);
  }
}
