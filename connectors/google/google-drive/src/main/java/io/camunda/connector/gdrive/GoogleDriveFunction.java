/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.gdrive;

import io.camunda.connector.api.annotation.OutboundConnector;
import io.camunda.connector.api.outbound.OutboundConnectorContext;
import io.camunda.connector.api.outbound.OutboundConnectorFunction;
import io.camunda.connector.gdrive.mapper.DocumentMapper;
import io.camunda.connector.gdrive.model.request.GoogleDriveRequest;
import io.camunda.connector.gdrive.supliers.GoogleDocsServiceSupplier;
import io.camunda.connector.generator.java.annotation.ElementTemplate;
import io.camunda.google.GoogleApiErrors;
import io.camunda.google.model.GoogleCredentialConfiguration;
import io.camunda.google.supplier.GoogleDriveServiceSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@ElementTemplate(
    engineVersion = "^8.11",
    id = "io.camunda.connectors.GoogleDrive.v1",
    name = "Google Drive Outbound Connector",
    description = "Manage Google Drive files and folders",
    keywords = {
      "create file",
      "create file from template",
      "create folder",
      "upload file",
      "download file",
      "file storage",
      "document management"
    },
    inputDataClass = GoogleDriveRequest.class,
    version = 11,
    updatePaths =
        @ElementTemplate.UpdatePath(
            beforeVersion = 11,
            changes =
                "Fixes documents not reaching the connector with versions 9 and 10 of this"
                    + " template (https://github.com/camunda/connectors/issues/10618)."
                    + " If your process uses one of these versions, update it and redeploy."),
    configurations = {GoogleCredentialConfiguration.class},
    propertyGroups = {
      @ElementTemplate.PropertyGroup(id = "operation", label = "Select operation"),
      @ElementTemplate.PropertyGroup(id = "authentication", label = "Authentication"),
      @ElementTemplate.PropertyGroup(id = "operationDetails", label = "Operation details"),
    },
    documentationRef =
        "https://docs.camunda.io/docs/8.10/components/connectors/out-of-the-box-connectors/googledrive/",
    icon = "icon.svg")
@OutboundConnector(
    name = "Google Docs",
    inputVariables = {"authentication", "googleCredential", "resource", "documentReturnFormat"},
    type = "io.camunda:google-drive:1")
public class GoogleDriveFunction implements OutboundConnectorFunction {
  private static final Logger LOGGER = LoggerFactory.getLogger(GoogleDriveFunction.class);

  private final GoogleDriveService service;

  public GoogleDriveFunction() {
    this(new GoogleDriveService());
  }

  public GoogleDriveFunction(final GoogleDriveService service) {
    this.service = service;
  }

  @Override
  public Object execute(final OutboundConnectorContext context) {

    var request = context.bindVariables(GoogleDriveRequest.class);
    service.setDocumentMapper(new DocumentMapper(context));
    boolean useDocumentReturnFlow = context.readDocumentReturnFormat().isPresent();

    return executeConnector(request, useDocumentReturnFlow);
  }

  private Object executeConnector(
      final GoogleDriveRequest request, final boolean useDocumentReturnFlow) {
    LOGGER.debug("Executing my connector with request {}", request);

    GoogleDriveClient drive =
        new GoogleDriveClient(
            GoogleDriveServiceSupplier.createDriveClientInstance(request.getAuthentication()),
            GoogleDocsServiceSupplier.createDocsClientInstance(request.getAuthentication()));

    try {
      return service.execute(drive, request.getResource(), useDocumentReturnFlow);
    } catch (RuntimeException e) {
      throw GoogleApiErrors.translate(e);
    }
  }
}
