/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.box;

import io.camunda.connector.api.annotation.OutboundConnector;
import io.camunda.connector.api.outbound.OutboundConnectorContext;
import io.camunda.connector.api.outbound.OutboundConnectorFunction;
import io.camunda.connector.box.model.BoxCredentialConfiguration;
import io.camunda.connector.box.model.BoxRequest;
import io.camunda.connector.generator.java.annotation.ElementTemplate;

@OutboundConnector(
    name = "Box",
    inputVariables = {"boxCredential", "authentication", "operation", "documentReturnFormat"},
    type = "io.camunda:box:1")
@ElementTemplate(
    engineVersion = "^8.11",
    id = "io.camunda.connectors.box",
    name = "Box Outbound Connector",
    description = "Interact with the Box Document API",
    keywords = {
      "create folder",
      "delete folder",
      "upload file",
      "download file",
      "move file",
      "delete file",
      "search files",
      "file storage",
      "document management"
    },
    inputDataClass = BoxRequest.class,
    configurations = {BoxCredentialConfiguration.class},
    version = 8,
    updatePaths =
        @ElementTemplate.UpdatePath(
            beforeVersion = 8,
            changes =
                "Fixes documents not reaching the connector with versions 6 and 7 of this"
                    + " template (https://github.com/camunda/connectors/issues/10618)."
                    + " If your process uses one of these versions, update it and redeploy."),
    propertyGroups = {
      @ElementTemplate.PropertyGroup(id = "operation", label = "Operation"),
      @ElementTemplate.PropertyGroup(id = "authentication", label = "Authentication"),
    },
    documentationRef =
        "https://docs.camunda.io/docs/8.10/components/connectors/out-of-the-box-connectors/box/",
    icon = "icon.svg")
public class BoxFunction implements OutboundConnectorFunction {

  @Override
  public Object execute(OutboundConnectorContext context) {
    var request = context.bindVariables(BoxRequest.class);
    boolean useDocumentReturnFlow = context.readDocumentReturnFormat().isPresent();
    return BoxOperations.execute(request, context, useDocumentReturnFlow);
  }
}
