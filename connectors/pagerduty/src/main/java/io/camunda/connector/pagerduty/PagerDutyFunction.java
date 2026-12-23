/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.pagerduty;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.api.annotation.OutboundConnector;
import io.camunda.connector.api.outbound.OutboundConnectorContext;
import io.camunda.connector.api.outbound.OutboundConnectorFunction;
import io.camunda.connector.generator.java.annotation.ElementTemplate;
import io.camunda.connector.http.client.client.HttpClient;
import io.camunda.connector.http.client.client.apache.CustomApacheHttpClient;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import io.camunda.connector.pagerduty.model.PagerDutyCredentialConfiguration;
import io.camunda.connector.pagerduty.model.PagerDutyRegion;
import io.camunda.connector.pagerduty.model.PagerDutyRequest;
import java.util.function.Function;

@OutboundConnector(
    name = "PagerDuty",
    inputVariables = {"pagerDutyCredential", "pagerDutyAuthentication", "operation"},
    type = "io.camunda:pagerduty:1")
@ElementTemplate(
    engineVersion = "^8.11",
    id = "io.camunda.connectors.PagerDuty.v1",
    name = "PagerDuty Outbound Connector",
    description = "Create, update and find PagerDuty incidents, and find who is on call",
    keywords = {"PagerDuty", "incident", "on-call", "alert", "page", "IT operations", "responder"},
    inputDataClass = PagerDutyRequest.class,
    configurations = {PagerDutyCredentialConfiguration.class},
    version = 1,
    propertyGroups = {
      @ElementTemplate.PropertyGroup(id = "operation", label = "Operation"),
      @ElementTemplate.PropertyGroup(id = "authentication", label = "Authentication"),
    },
    documentationRef =
        "https://docs.camunda.io/docs/8.11/components/connectors/out-of-the-box-connectors/pagerduty/",
    icon = "icon.svg")
public class PagerDutyFunction implements OutboundConnectorFunction {

  private final PagerDutyClient client;
  private final Function<PagerDutyRegion, String> baseUrls;

  public PagerDutyFunction() {
    this(PagerDutyRegion::baseUrl);
  }

  /**
   * Sends every call to the base URL that {@code baseUrls} returns for the region, for tests that
   * stand in for the PagerDuty API.
   */
  public PagerDutyFunction(Function<PagerDutyRegion, String> baseUrls) {
    this(new CustomApacheHttpClient(), ConnectorsObjectMapperSupplier.getCopy(), baseUrls);
  }

  PagerDutyFunction(
      HttpClient httpClient,
      ObjectMapper objectMapper,
      Function<PagerDutyRegion, String> baseUrls) {
    this.client = new PagerDutyClient(httpClient, objectMapper);
    this.baseUrls = baseUrls;
  }

  @Override
  public Object execute(OutboundConnectorContext context) {
    PagerDutyRequest request = context.bindVariables(PagerDutyRequest.class);
    return client.execute(baseUrls.apply(request.region()), request.apiKey(), request.operation());
  }
}
