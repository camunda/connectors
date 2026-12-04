/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.outbound.model;

import io.camunda.connector.agenticai.a2a.client.common.model.A2aConnectionConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.A2aAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.ApiKeyAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.BasicAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.BearerAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.NoAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.OAuthAuthentication;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyCondition;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.Nullable;

public record A2aClientRequest(@Valid @NotNull A2aClientRequest.A2aRequestData data) {
  public record A2aRequestData(
      @Valid @NotNull A2aConnectionConfiguration connection,
      @Valid A2aAuthentication authentication,
      @TemplateProperty(
              group = "authentication",
              label = "Authenticate Agent Card request",
              tooltip =
                  "Send the credentials also with the Agent Card request. Enable this when the remote agent does not publish its Agent Card publicly.",
              type = PropertyType.Boolean,
              optional = true,
              condition =
                  @PropertyCondition(
                      property = "data.authentication.type",
                      oneOf = {
                        BasicAuthentication.TYPE,
                        BearerAuthentication.TYPE,
                        ApiKeyAuthentication.TYPE,
                        OAuthAuthentication.TYPE
                      }))
          @Nullable Boolean authenticateAgentCardRequest,
      @Valid @NotNull A2aConnectorModeConfiguration connectorMode) {

    public A2aRequestData(
        A2aConnectionConfiguration connection,
        @Nullable A2aAuthentication authentication,
        @Nullable Boolean authenticateAgentCardRequest,
        A2aConnectorModeConfiguration connectorMode) {
      this.connection = connection;
      this.authentication = authentication == null ? new NoAuthentication() : authentication;
      this.authenticateAgentCardRequest = authenticateAgentCardRequest;
      this.connectorMode = connectorMode;
    }

    /** The authentication of the Agent Card request: none, unless the user enables it. */
    public A2aAuthentication agentCardAuthentication() {
      return Boolean.TRUE.equals(authenticateAgentCardRequest)
          ? authentication
          : new NoAuthentication();
    }
  }
}
