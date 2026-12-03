/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.inbound.polling;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.a2a.client.common.A2aAgentCardFetcher;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkClientFactory;
import io.camunda.connector.agenticai.a2a.client.inbound.polling.model.A2aPollingRequest;
import io.camunda.connector.agenticai.a2a.client.inbound.polling.service.A2aPollingExecutorService;
import io.camunda.connector.agenticai.a2a.client.inbound.polling.task.A2aPollingProcessInstancesFetcherTask;
import io.camunda.connector.api.annotation.InboundConnector;
import io.camunda.connector.api.inbound.InboundConnectorExecutable;
import io.camunda.connector.api.inbound.InboundIntermediateConnectorContext;
import io.camunda.connector.generator.java.annotation.BpmnType;
import io.camunda.connector.generator.java.annotation.ElementTemplate;
import org.jspecify.annotations.Nullable;

@ElementTemplate(
    id = "io.camunda.connectors.agenticai.a2a.client.polling.v0",
    version = 1,
    name = "A2A Client Polling Connector",
    description =
        "Agent-to-Agent (A2A) polling inbound connector. Supports polling asynchronous tasks, but can also directly correlate messages and synchronously completed tasks.",
    documentationRef =
        "https://docs.camunda.io/docs/8.10/components/early-access/alpha/a2a-client/a2a-client-polling-connector/",
    icon = "a2a-client.svg",
    engineVersion = "^8.9",
    category = @ElementTemplate.Category(id = "aiTools", name = "AI Tools"),
    inputDataClass = A2aPollingRequest.class,
    defaultResultExpression = "={response: result}",
    propertyGroups = {
      @ElementTemplate.PropertyGroup(id = "connection", label = "Connection"),
      @ElementTemplate.PropertyGroup(id = "authentication", label = "Authentication"),
      @ElementTemplate.PropertyGroup(id = "agentCard", label = "Agent card", openByDefault = false),
      @ElementTemplate.PropertyGroup(id = "clientResponse", label = "Client Response"),
      @ElementTemplate.PropertyGroup(id = "options", label = "Options", openByDefault = false),
      @ElementTemplate.PropertyGroup(id = "polling", label = "Polling", openByDefault = false),
    },
    elementTypes = {
      @ElementTemplate.ConnectorElementType(
          appliesTo = {BpmnType.INTERMEDIATE_THROW_EVENT, BpmnType.INTERMEDIATE_CATCH_EVENT},
          elementType = BpmnType.INTERMEDIATE_CATCH_EVENT,
          templateIdOverride = "io.camunda.connectors.agenticai.a2a.client.polling.intermediate.v0",
          templateNameOverride = "A2A Client Polling Intermediate Catch Event Connector"),
      @ElementTemplate.ConnectorElementType(
          appliesTo = {BpmnType.RECEIVE_TASK},
          elementType = BpmnType.RECEIVE_TASK,
          templateIdOverride = "io.camunda.connectors.agenticai.a2a.client.polling.receive.v0",
          templateNameOverride = "A2A Client Polling Receive Task Connector"),
    })
@InboundConnector(name = "A2A Polling Connector", type = "io.camunda.agenticai:a2aclient:polling:1")
public class A2aClientPollingExecutable
    implements InboundConnectorExecutable<InboundIntermediateConnectorContext> {

  private final A2aPollingExecutorService executorService;
  private final A2aAgentCardFetcher agentCardFetcher;
  private final A2aSdkClientFactory clientFactory;
  private final ObjectMapper objectMapper;

  private @Nullable A2aPollingProcessInstancesFetcherTask processInstancesFetcherTask;

  public A2aClientPollingExecutable(
      final A2aPollingExecutorService executorService,
      final A2aAgentCardFetcher agentCardFetcher,
      final A2aSdkClientFactory clientFactory,
      final ObjectMapper objectMapper) {
    this.executorService = executorService;
    this.agentCardFetcher = agentCardFetcher;
    this.clientFactory = clientFactory;
    this.objectMapper = objectMapper;
  }

  @Override
  public void activate(final InboundIntermediateConnectorContext context) {
    processInstancesFetcherTask =
        new A2aPollingProcessInstancesFetcherTask(
            context, executorService, agentCardFetcher, clientFactory, objectMapper);
    processInstancesFetcherTask.start();
  }

  @Override
  public void deactivate() {
    if (processInstancesFetcherTask != null) {
      processInstancesFetcherTask.stop();
    }
  }
}
