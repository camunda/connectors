/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.outbound.model;

import io.camunda.connector.agenticai.a2a.client.common.model.A2aConnectionConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.A2aAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.NoAuthentication;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.Nullable;

public record A2aClientRequest(@Valid @NotNull A2aClientRequest.A2aRequestData data) {
  public record A2aRequestData(
      @Valid @NotNull A2aConnectionConfiguration connection,
      @Valid A2aAuthentication authentication,
      @Valid @NotNull A2aConnectorModeConfiguration connectorMode) {

    public A2aRequestData(
        A2aConnectionConfiguration connection,
        @Nullable A2aAuthentication authentication,
        A2aConnectorModeConfiguration connectorMode) {
      this.connection = connection;
      this.authentication = authentication == null ? new NoAuthentication() : authentication;
      this.connectorMode = connectorMode;
    }
  }
}
