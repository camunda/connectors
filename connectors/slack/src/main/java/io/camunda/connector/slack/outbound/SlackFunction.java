/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.slack.outbound;

import com.slack.api.Slack;
import io.camunda.connector.api.annotation.OutboundConnector;
import io.camunda.connector.api.outbound.OutboundConnectorContext;
import io.camunda.connector.api.outbound.OutboundConnectorFunction;
import io.camunda.connector.generator.java.annotation.ElementTemplate;
import io.camunda.connector.slack.outbound.model.SlackTokenConfiguration;

@ElementTemplate(
    engineVersion = "^8.10",
    id = "io.camunda.connectors.Slack.v1",
    name = "Slack Outbound Connector",
    description = "Create a channel or send a message to a channel or user",
    keywords = {
      "post message",
      "create channel",
      "invite to channel",
      "add reaction",
      "pin message",
      "unpin message",
      "send message",
      "channel",
      "messaging",
      "chat",
      "notification"
    },
    inputDataClass = SlackRequest.class,
    configurations = {SlackTokenConfiguration.class},
<<<<<<< HEAD
    version = 14,
=======
    version = 15,
    updatePaths =
        @ElementTemplate.UpdatePath(
            beforeVersion = 14,
            changes =
                "Fixes documents not reaching the connector with versions 12 and 13 of this"
                    + " template (https://github.com/camunda/connectors/issues/10618)."
                    + " If your process uses one of these versions, update it and redeploy."),
>>>>>>> fac472b (feat(slack): add a notification text for "Message block" messages (#11299))
    defaultResultExpression =
        "{\n"
            + "  myResponse: response\n"
            + "  // Use FEEL to extract values depending on message\n"
            + "  // type, e.g.,: myMessage: response.message.text\n"
            + "}",
    propertyGroups = {
      @ElementTemplate.PropertyGroup(id = "operation", label = "Operation"),
      @ElementTemplate.PropertyGroup(id = "authentication", label = "Authentication"),
      @ElementTemplate.PropertyGroup(id = "message", label = "Message"),
      @ElementTemplate.PropertyGroup(id = "channel", label = "Channel"),
      @ElementTemplate.PropertyGroup(id = "invite", label = "Invite"),
      @ElementTemplate.PropertyGroup(id = "reaction", label = "Reaction"),
      @ElementTemplate.PropertyGroup(id = "pinMessage", label = "Pin Message"),
      @ElementTemplate.PropertyGroup(id = "unpinMessage", label = "Unpin Message")
    },
    documentationRef =
        "https://docs.camunda.io/docs/components/connectors/out-of-the-box-connectors/slack/?slack=outbound",
    icon = "icon.svg")
@OutboundConnector(
    name = "Slack Outbound",
    inputVariables = {"slackCredential", "token", "baseUrl", "method", "data"},
    type = "io.camunda:slack:1")
public class SlackFunction implements OutboundConnectorFunction {

  private final Slack slack;

  public SlackFunction() {
    this(Slack.getInstance());
  }

  public SlackFunction(final Slack slack) {
    this.slack = slack;
  }

  @Override
  public Object execute(OutboundConnectorContext context) throws Exception {
    final var slackRequest = context.bindVariables(SlackRequest.class);
    return slackRequest.invoke(slack);
  }
}
