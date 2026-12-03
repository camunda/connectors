/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.outbound;

import io.camunda.connector.agenticai.a2a.client.common.A2aConstants;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aClientResponse;
import io.camunda.connector.agenticai.a2a.client.outbound.model.A2aClientRequest;
import io.camunda.connector.agenticai.common.tool.GatewayToolConstants;
import io.camunda.connector.api.annotation.OutboundConnector;
import io.camunda.connector.api.outbound.OutboundConnectorContext;
import io.camunda.connector.api.outbound.OutboundConnectorFunction;
import io.camunda.connector.generator.java.annotation.ElementTemplate;
import io.camunda.connector.generator.java.annotation.TemplateProperty;

@OutboundConnector(
    name = "A2A Client",
    inputVariables = {"data"},
    type = "io.camunda.agenticai:a2aclient:1")
@ElementTemplate(
    id = "io.camunda.connectors.agenticai.a2a.client.v1",
    name = "A2A Client",
    description =
        "Agent-to-Agent (A2A) client, enabling discovering remote agents' Agent Cards as well as sending messages to remote agents.",
    documentationRef =
        "https://docs.camunda.io/docs/8.10/components/early-access/alpha/a2a-client/a2a-client-connector/",
    engineVersion = "^8.9",
    version = 1,
    category = @ElementTemplate.Category(id = "aiTools", name = "AI Tools"),
    inputDataClass = A2aClientRequest.class,
    defaultResultVariable = "toolCallResult",
    propertyGroups = {
      @ElementTemplate.PropertyGroup(
          id = "connection",
          label = "HTTP Connection",
          tooltip =
              "Configure the HTTP connection to the remote A2A server for retrieving the Agent Card."),
      @ElementTemplate.PropertyGroup(
          id = "authentication",
          label = "Authentication",
          tooltip =
              "Configure how the client authenticates to the remote A2A server. The configuration applies to every call, on all transports."),
      @ElementTemplate.PropertyGroup(
          id = "connectorMode",
          label = "Connector mode",
          tooltip =
              "Select how this connector is used. When the connector is used as an AI agent tool, select the <code>AI Agent tool</code> mode."),
      @ElementTemplate.PropertyGroup(id = "operation", label = "Operation"),
      @ElementTemplate.PropertyGroup(
          id = "response",
          label = "Response",
          tooltip =
              "How the final response of the remote agent reaches the process, and how much of the task history it includes."),
      @ElementTemplate.PropertyGroup(
          id = "conversation",
          label = "Conversation",
          tooltip = "Continue an earlier task or conversation with the remote agent.",
          openByDefault = false),
      @ElementTemplate.PropertyGroup(
          id = "webhook",
          label = "Webhook callback",
          tooltip =
              "Replace the callback address and the credentials that the runtime derives from the Webhook ID.",
          openByDefault = false),
      @ElementTemplate.PropertyGroup(
          id = "agentCard",
          label = "Agent card",
          tooltip = "How the client fetches and trusts the Agent Card of the remote agent.",
          openByDefault = false)
    },
    extensionProperties = {
      @ElementTemplate.ExtensionProperty(
          name = GatewayToolConstants.GATEWAY_TYPE_EXTENSION,
          value = A2aConstants.A2A_GATEWAY_TYPE,
          condition =
              @TemplateProperty.PropertyCondition(
                  property = "data.connectorMode.type",
                  equals = "aiAgentTool"))
    },
    icon = "a2a-client.svg")
public class A2aClientOutboundConnectorFunction implements OutboundConnectorFunction {

  private final A2aClientRequestHandler handler;

  public A2aClientOutboundConnectorFunction(A2aClientRequestHandler handler) {
    this.handler = handler;
  }

  @Override
  public A2aClientResponse execute(OutboundConnectorContext context) {
    final A2aClientRequest request = context.bindVariables(A2aClientRequest.class);
    return handler.handle(request);
  }
}
