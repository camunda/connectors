/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector;

import com.microsoft.graph.serviceclient.GraphServiceClient;
import io.camunda.connector.api.annotation.OutboundConnector;
import io.camunda.connector.api.outbound.OutboundConnectorContext;
import io.camunda.connector.api.outbound.OutboundConnectorFunction;
import io.camunda.connector.generator.java.annotation.ElementTemplate;
import io.camunda.connector.microsoft.common.auth.GraphServiceClientSupplier;
import io.camunda.connector.microsoft.common.auth.MicrosoftEntraConfiguration;
import io.camunda.connector.model.MSTeamsRequest;
import io.camunda.connector.operation.OperationFactory;

@OutboundConnector(
    name = "MS Teams",
    inputVariables = {"authenticationConfiguration", "authentication", "data"},
    type = "io.camunda:connector-microsoft-teams:1")
@ElementTemplate(
    engineVersion = "^8.11",
    id = "io.camunda.connectors.MSTeams.v1",
    name = "Microsoft Teams Outbound Connector",
    description = "Create, update, and send a message to your Microsoft Teams",
    keywords = {
      "create chat",
      "get chat by ID",
      "list chats",
      "list chat members",
      "send message in chat",
      "list messages in chat",
      "create channel",
      "get channel",
      "list channels",
      "send message to channel",
      "list channel messages",
      "list message replies",
      "list members",
      "chat",
      "messaging",
      "team",
      "channel",
      "notification"
    },
    inputDataClass = MSTeamsRequest.class,
    configurations = {MicrosoftEntraConfiguration.class},
    version = 11,
    updatePaths =
        @ElementTemplate.UpdatePath(
            beforeVersion = 11,
            changes =
                "Fixes documents not reaching the connector with versions 9 and 10 of this"
                    + " template (https://github.com/camunda/connectors/issues/10618)."
                    + " If your process uses one of these versions, update it and redeploy."),
    propertyGroups = {
      @ElementTemplate.PropertyGroup(id = "operation", label = "Operation"),
      @ElementTemplate.PropertyGroup(id = "authentication", label = "Authentication"),
      @ElementTemplate.PropertyGroup(id = "data", label = "Data")
    },
    documentationRef =
        "https://docs.camunda.io/docs/8.10/components/connectors/out-of-the-box-connectors/microsoft-teams/",
    icon = "icon.svg")
public class MSTeamsFunction implements OutboundConnectorFunction {

  private final GraphServiceClientSupplier graphSupplier;

  public MSTeamsFunction() {
    this(new GraphServiceClientSupplier());
  }

  public MSTeamsFunction(final GraphServiceClientSupplier graphSupplier) {
    this.graphSupplier = graphSupplier;
  }

  @Override
  public Object execute(OutboundConnectorContext context) {
    var msTeamsRequest = context.bindVariables(MSTeamsRequest.class);

    GraphServiceClient graphServiceClient =
        graphSupplier.buildAndGetGraphServiceClient(msTeamsRequest.authentication());

    OperationFactory operationFactory = new OperationFactory();

    return operationFactory.getService(msTeamsRequest.data()).invoke(graphServiceClient);
  }
}
