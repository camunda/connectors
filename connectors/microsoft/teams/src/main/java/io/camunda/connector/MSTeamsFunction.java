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
import io.camunda.connector.model.MSTeamsRequest;
import io.camunda.connector.operation.OperationFactory;

@OutboundConnector(
    name = "MS Teams",
    inputVariables = {"authentication", "data"},
    type = "io.camunda:connector-microsoft-teams:1")
@ElementTemplate(
    engineVersion = "^8.10",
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
<<<<<<< HEAD
    version = 9,
=======
    configurations = {MicrosoftEntraConfiguration.class},
    version = 11,
>>>>>>> 925203b (fix(element-template-generator): read document composer helpers by bare name (#11362))
    propertyGroups = {
      @ElementTemplate.PropertyGroup(id = "operation", label = "Operation"),
      @ElementTemplate.PropertyGroup(id = "authentication", label = "Authentication"),
      @ElementTemplate.PropertyGroup(id = "data", label = "Data")
    },
    documentationRef =
        "https://docs.camunda.io/docs/components/connectors/out-of-the-box-connectors/microsoft-teams/",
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
