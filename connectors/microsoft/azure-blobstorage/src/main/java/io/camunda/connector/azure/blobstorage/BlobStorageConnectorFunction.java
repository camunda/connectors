/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.azure.blobstorage;

import io.camunda.connector.api.annotation.OutboundConnector;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.outbound.OutboundConnectorContext;
import io.camunda.connector.api.outbound.OutboundConnectorFunction;
import io.camunda.connector.azure.blobstorage.model.core.BlobStorageExecutor;
import io.camunda.connector.azure.blobstorage.model.request.BlobStorageRequest;
import io.camunda.connector.azure.blobstorage.model.request.auth.AzureBlobStorageConfiguration;
import io.camunda.connector.generator.java.annotation.ElementTemplate;
import java.util.function.Function;

@OutboundConnector(
    name = "Azure Blob Storage",
    inputVariables = {
      "authenticationConfiguration",
      "authentication",
      "operationDiscriminator",
      "operation",
      "additionalProperties",
      "documentReturnFormat"
    },
    type = "io.camunda:azure-blobstorage:1")
@ElementTemplate(
    engineVersion = "^8.11",
    id = "io.camunda.connectors.azure.blobstorage.v1",
    name = "Azure Blob Storage Outbound Connector",
    description = "Upload and download files from Azure Blob Storage.",
    inputDataClass = BlobStorageRequest.class,
    configurations = {AzureBlobStorageConfiguration.class},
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
      @ElementTemplate.PropertyGroup(id = "additionalProperties", label = "Additional properties")
    },
    keywords = {
      "download file from azure blob storage",
      "upload file to azure blob storage",
      "download blob",
      "upload blob",
      "download file",
      "upload file",
      "blob storage",
      "file storage",
      "cloud storage"
    },
    documentationRef =
        "https://docs.camunda.io/docs/8.10/components/connectors/out-of-the-box-connectors/azure-blob-storage/",
    icon = "icon.svg")
public class BlobStorageConnectorFunction implements OutboundConnectorFunction {

  @Override
  public Object execute(OutboundConnectorContext context) {
    Function<DocumentCreationRequest, Document> createDocument = context::create;
    BlobStorageRequest blobStorageRequest = context.bindVariables(BlobStorageRequest.class);
    boolean useDocumentReturnFlow = context.readDocumentReturnFormat().isPresent();
    return BlobStorageExecutor.create(blobStorageRequest, createDocument)
        .execute(blobStorageRequest.getOperation(), useDocumentReturnFlow);
  }
}
