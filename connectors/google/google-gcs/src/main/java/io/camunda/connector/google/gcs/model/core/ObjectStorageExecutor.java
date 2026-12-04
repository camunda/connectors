/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.google.gcs.model.core;

import com.google.auth.http.HttpTransportFactory;
import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.cloud.ReadChannel;
import com.google.cloud.http.HttpTransportOptions;
import com.google.cloud.storage.Blob;
import com.google.cloud.storage.BlobId;
import com.google.cloud.storage.BlobInfo;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageOptions;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentReturn;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.google.gcs.model.request.Authentication;
import io.camunda.connector.google.gcs.model.request.DownloadObject;
import io.camunda.connector.google.gcs.model.request.ObjectStorageOperation;
import io.camunda.connector.google.gcs.model.request.ObjectStorageRequest;
import io.camunda.connector.google.gcs.model.request.UploadObject;
import io.camunda.connector.google.gcs.model.response.DownloadResponse;
import io.camunda.connector.google.gcs.model.response.DownloadResponse.DocumentContent;
import io.camunda.connector.google.gcs.model.response.UploadResponse;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.google.supplier.util.GoogleHttpProxySupport;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ObjectStorageExecutor {

  private static final Logger log = LoggerFactory.getLogger(ObjectStorageExecutor.class);

  private final Function<DocumentCreationRequest, Document> createDocument;
  private final Authentication authentication;
  private final HttpTransportFactory transportFactory;

  public ObjectStorageExecutor(
      Authentication authentication, Function<DocumentCreationRequest, Document> createDocument) {
    this(authentication, createDocument, GoogleHttpProxySupport.environment());
  }

  ObjectStorageExecutor(
      Authentication authentication,
      Function<DocumentCreationRequest, Document> createDocument,
      ProxyConfiguration proxyConfiguration) {
    this.authentication = authentication;
    this.createDocument = createDocument;
    this.transportFactory = GoogleHttpProxySupport.transportFactory(proxyConfiguration);
  }

  public static ObjectStorageExecutor create(
      ObjectStorageRequest objectStorageRequest,
      Function<DocumentCreationRequest, Document> createDocument) {
    return new ObjectStorageExecutor(objectStorageRequest.getAuthentication(), createDocument);
  }

  public Object execute(
      ObjectStorageOperation objectStorageOperation, boolean useDocumentReturnFlow) {
    return switch (objectStorageOperation) {
      case DownloadObject downloadObject -> download(downloadObject, useDocumentReturnFlow);
      case UploadObject uploadObject -> upload(uploadObject);
    };
  }

  private UploadResponse upload(UploadObject uploadObject) {
    String fileName =
        Optional.ofNullable(uploadObject.fileName())
            .filter(name -> !name.isEmpty())
            .orElse(uploadObject.document().metadata().getFileName());

    BlobId blobId = BlobId.of(uploadObject.bucket(), fileName);
    BlobInfo blobInfo = BlobInfo.newBuilder(blobId).build();

    StorageOptions storageOptions =
        storageOptions().setProjectId(uploadObject.project()).setCredentials(getSAC()).build();

    try (Storage storage = storageOptions.getService()) {
      Blob blob = storage.createFrom(blobInfo, uploadObject.document().asInputStream());
      log.info(
          "GCS: Successfully uploaded file '{}' to bucket '{}' in project '{}'",
          fileName,
          uploadObject.bucket(),
          uploadObject.project());
      return new UploadResponse(blob.getBucket(), blob.getName());
    } catch (Exception exception) {
      log.error(
          "GCS: Failed to upload file {} to bucket {} in project {}",
          fileName,
          uploadObject.bucket(),
          uploadObject.project(),
          exception);
      throw new ConnectorException("Failed to upload file", exception);
    }
  }

  private Object download(DownloadObject downloadObject, boolean useDocumentReturnFlow) {
    if (useDocumentReturnFlow) {
      return newDownloadPath(downloadObject);
    } else {
      return legacyDownloadPath(downloadObject);
    }
  }

  private DocumentReturn<DownloadResponse> newDownloadPath(DownloadObject downloadObject) {
    StorageOptions storageOptions =
        storageOptions().setCredentials(getSAC()).setProjectId(downloadObject.project()).build();
    Storage storage = storageOptions.getService();
    try {
      BlobId blobId = BlobId.of(downloadObject.bucket(), downloadObject.fileName());
      Blob blob = storage.get(blobId);
      String contentType = blob != null ? blob.getContentType() : null;
      ReadChannel reader = storage.reader(blobId);
      // Ownership of `storage` transfers to GcsStorageClosingStream, which closes it when the
      // stream is closed. Everything above can throw (e.g. missing object) before that transfer,
      // so the catch below releases the client on any pre-transfer failure to avoid a leak.
      return DocumentReturn.of(
          new GcsStorageClosingStream(Channels.newInputStream(reader), storage),
          contentType,
          downloadObject.fileName(),
          (converted, choice) -> DownloadResponse.of(choice, converted));
    } catch (RuntimeException e) {
      try {
        storage.close();
      } catch (Exception closeError) {
        e.addSuppressed(closeError);
      }
      throw e;
    }
  }

  private DownloadResponse legacyDownloadPath(DownloadObject downloadObject) {
    StorageOptions storageOptions =
        storageOptions().setCredentials(getSAC()).setProjectId(downloadObject.project()).build();
    try (Storage storage = storageOptions.getService()) {
      BlobId blobId = BlobId.of(downloadObject.bucket(), downloadObject.fileName());
      if (downloadObject.asDocument()) {
        return downloadAsDocument(storage, blobId, downloadObject.fileName());
      } else {
        return downloadAsString(storage, blobId);
      }
    } catch (Exception e) {
      log.error(
          "GCS: Failed to download file {} from bucket {} in project {}",
          downloadObject.fileName(),
          downloadObject.bucket(),
          downloadObject.project(),
          e);
      throw new ConnectorException(e);
    }
  }

  private DownloadResponse downloadAsDocument(Storage storage, BlobId blobId, String filename) {
    try (ReadChannel reader = storage.reader(blobId)) {
      Blob blob = storage.get(blobId);
      Optional<String> contentTypeOpt = Optional.ofNullable(blob).map(Blob::getContentType);
      InputStream inputStream = Channels.newInputStream(reader);
      DocumentCreationRequest.BuilderFinalStep requestBuilder =
          DocumentCreationRequest.from(inputStream).fileName(filename);
      contentTypeOpt.ifPresent(requestBuilder::contentType);
      return this.createDocument.andThen(DocumentContent::new).apply(requestBuilder.build());
    }
  }

  private DownloadResponse downloadAsString(Storage storage, BlobId blobId) {
    ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
    storage.downloadTo(blobId, outputStream);
    return new DownloadResponse.StringContent(outputStream.toString(StandardCharsets.UTF_8));
  }

  /** Storage requests and the token request both go through the connector HTTP proxy. */
  StorageOptions.Builder storageOptions() {
    return StorageOptions.newBuilder()
        .setTransportOptions(
            HttpTransportOptions.newBuilder().setHttpTransportFactory(transportFactory).build());
  }

  ServiceAccountCredentials getSAC() {
    try {
      return ServiceAccountCredentials.fromStream(
          new ByteArrayInputStream(authentication.getJsonKey().getBytes(StandardCharsets.UTF_8)),
          transportFactory);
    } catch (IOException e) {
      log.error("Failed to parse service account credentials", e);
      throw new ConnectorInputException(
          "Authentication failed for provided service account credentials", e);
    }
  }
}
