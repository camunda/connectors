/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.azure.blobstorage.model.core;

import com.azure.core.http.HttpClient;
import com.azure.core.http.ProxyOptions;
import com.azure.core.http.rest.Response;
import com.azure.core.util.BinaryData;
import com.azure.core.util.Context;
import com.azure.core.util.HttpClientOptions;
import com.azure.identity.ClientSecretCredential;
import com.azure.identity.ClientSecretCredentialBuilder;
import com.azure.storage.blob.BlobClient;
import com.azure.storage.blob.BlobContainerClient;
import com.azure.storage.blob.BlobContainerClientBuilder;
import com.azure.storage.blob.models.BlobDownloadContentResponse;
import com.azure.storage.blob.models.BlobHttpHeaders;
import com.azure.storage.blob.models.BlockBlobItem;
import com.azure.storage.blob.models.DownloadRetryOptions;
import com.azure.storage.blob.options.BlobParallelUploadOptions;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentReturn;
import io.camunda.connector.azure.blobstorage.model.request.BlobStorageOperation;
import io.camunda.connector.azure.blobstorage.model.request.BlobStorageRequest;
import io.camunda.connector.azure.blobstorage.model.request.DownloadBlob;
import io.camunda.connector.azure.blobstorage.model.request.UploadBlob;
import io.camunda.connector.azure.blobstorage.model.request.auth.Authentication;
import io.camunda.connector.azure.blobstorage.model.request.auth.OAuthAuthentication;
import io.camunda.connector.azure.blobstorage.model.request.auth.SASAuthentication;
import io.camunda.connector.azure.blobstorage.model.response.DownloadResponse;
import io.camunda.connector.azure.blobstorage.model.response.DownloadResponse.DocumentContent;
import io.camunda.connector.azure.blobstorage.model.response.UploadResponse;
import io.camunda.connector.http.client.proxy.EnvironmentProxyConfiguration;
import io.camunda.connector.http.client.proxy.NonProxyHosts;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class BlobStorageExecutor {

  private static final Logger log = LoggerFactory.getLogger(BlobStorageExecutor.class);

  /**
   * Built once: an executor is created per execution, and every Azure HTTP client holds its own
   * connection pool. The PLAIN variables take precedence, the Netty client cannot use a proxy
   * served over TLS.
   */
  private static final ProxiedHttpClients ENVIRONMENT_HTTP_CLIENTS =
      new ProxiedHttpClients(EnvironmentProxyConfiguration.withPlainProxySupport());

  private final Function<DocumentCreationRequest, Document> createDocument;
  private final Authentication authentication;
  private final ProxiedHttpClients httpClients;

  public BlobStorageExecutor(
      Authentication authentication, Function<DocumentCreationRequest, Document> createDocument) {
    this(authentication, createDocument, ENVIRONMENT_HTTP_CLIENTS);
  }

  BlobStorageExecutor(
      Authentication authentication,
      Function<DocumentCreationRequest, Document> createDocument,
      ProxyConfiguration proxyConfiguration) {
    this(authentication, createDocument, new ProxiedHttpClients(proxyConfiguration));
  }

  private BlobStorageExecutor(
      Authentication authentication,
      Function<DocumentCreationRequest, Document> createDocument,
      ProxiedHttpClients httpClients) {
    this.authentication = authentication;
    this.createDocument = createDocument;
    this.httpClients = httpClients;
  }

  public static BlobStorageExecutor create(
      BlobStorageRequest blobStorageRequest,
      Function<DocumentCreationRequest, Document> createDocument) {
    return new BlobStorageExecutor(blobStorageRequest.getAuthentication(), createDocument);
  }

  public Object execute(BlobStorageOperation blobStorageOperation, boolean useDocumentReturnFlow) {
    return switch (blobStorageOperation) {
      case DownloadBlob downloadBlob -> download(downloadBlob, useDocumentReturnFlow);
      case UploadBlob uploadBlob -> upload(uploadBlob);
    };
  }

  private UploadResponse upload(UploadBlob uploadBlob) {
    BlobContainerClient blobContainerClient = getClient(uploadBlob.container());

    String fileName =
        uploadBlob.fileName() != null && !uploadBlob.fileName().isEmpty()
            ? uploadBlob.fileName()
            : uploadBlob.document().metadata().getFileName();

    BlobClient blobClient = blobContainerClient.getBlobClient(fileName);

    BlobHttpHeaders headers =
        new BlobHttpHeaders().setContentType(uploadBlob.document().metadata().getContentType());
    BlobParallelUploadOptions options =
        new BlobParallelUploadOptions(uploadBlob.document().asInputStream()).setHeaders(headers);

    Response<BlockBlobItem> response =
        blobClient.uploadWithResponse(
            options, Duration.ofSeconds(uploadBlob.timeout()), Context.NONE);

    log.debug(
        "Upload of file {} to container {} finished with status code: {}",
        fileName,
        blobClient.getContainerName(),
        response.getStatusCode());
    return new UploadResponse(
        blobClient.getContainerName(), blobClient.getBlobName(), blobClient.getBlobUrl());
  }

  private Object download(DownloadBlob downloadBlob, boolean useDocumentReturnFlow) {
    BlobContainerClient blobContainerClient = getClient(downloadBlob.container());
    DownloadRetryOptions options = new DownloadRetryOptions().setMaxRetryRequests(3);

    BlobClient blobClient = blobContainerClient.getBlobClient(downloadBlob.fileName());
    BlobDownloadContentResponse contentResponse =
        blobClient.downloadContentWithResponse(options, null, null, null);

    BinaryData content = contentResponse.getValue();

    log.debug(
        "Download of file {} from container {} finished with status code: {}",
        blobClient.getBlobName(),
        blobClient.getContainerName(),
        contentResponse.getStatusCode());

    if (useDocumentReturnFlow) {
      String contentType = contentResponse.getDeserializedHeaders().getContentType();
      return DocumentReturn.of(
          content.toBytes(),
          contentType,
          downloadBlob.fileName(),
          (converted, choice) -> DownloadResponse.of(choice, converted));
    } else {
      return legacyDownloadPath(downloadBlob, contentResponse, content);
    }
  }

  private DownloadResponse legacyDownloadPath(
      DownloadBlob downloadBlob, BlobDownloadContentResponse contentResponse, BinaryData content) {
    if (downloadBlob.asFile()) {
      return this.createDocument
          .andThen(DocumentContent::new)
          .apply(
              DocumentCreationRequest.from(content.toBytes())
                  .contentType(contentResponse.getDeserializedHeaders().getContentType())
                  .fileName(downloadBlob.fileName())
                  .build());
    } else {
      return new DownloadResponse.StringContent(content.toString());
    }
  }

  BlobContainerClient getClient(String container) {
    return switch (authentication) {
      case SASAuthentication sasAuthentication -> {
        var builder =
            new BlobContainerClientBuilder()
                .endpoint(sasAuthentication.SASUrl())
                .sasToken(sasAuthentication.SASToken())
                .containerName(container);
        httpClients.forUrl(sasAuthentication.SASUrl()).ifPresent(builder::httpClient);
        yield builder.buildClient();
      }
      case OAuthAuthentication oAuthAuthentication -> {
        // the Entra ID token request goes through the proxy as well
        var credentialBuilder =
            new ClientSecretCredentialBuilder()
                .tenantId(oAuthAuthentication.tenantId())
                .clientId(oAuthAuthentication.clientId())
                .clientSecret(oAuthAuthentication.clientSecret());
        httpClients
            .forUrl(ProxiedHttpClients.ENTRA_ID_AUTHORITY)
            .ifPresent(credentialBuilder::httpClient);
        ClientSecretCredential credential = credentialBuilder.build();
        var builder =
            new BlobContainerClientBuilder()
                .endpoint(oAuthAuthentication.accountUrl())
                .credential(credential)
                .containerName(container);
        httpClients.forUrl(oAuthAuthentication.accountUrl()).ifPresent(builder::httpClient);
        yield builder.buildClient();
      }
    };
  }

  /**
   * The Azure SDK does not read the {@code CONNECTOR_HTTP(S)_PROXY_*} variables, so the connector
   * proxy is set on its HTTP client, one per target scheme. Each client is built once, as it holds
   * its own connection pool. Empty when no proxy is configured for the scheme: the SDK keeps its
   * default client.
   */
  static final class ProxiedHttpClients {
    // the default authority of ClientSecretCredential
    static final String ENTRA_ID_AUTHORITY = "https://login.microsoftonline.com/";

    private final ProxyConfiguration proxyConfiguration;
    private final Map<String, Optional<HttpClient>> clients = new ConcurrentHashMap<>();

    ProxiedHttpClients(ProxyConfiguration proxyConfiguration) {
      this.proxyConfiguration = proxyConfiguration;
    }

    Optional<HttpClient> forUrl(String url) {
      String scheme = null;
      String host = null;
      try {
        URI uri = url == null ? null : URI.create(url.trim());
        if (uri != null) {
          scheme = uri.getScheme();
          host = uri.getHost();
        }
      } catch (IllegalArgumentException ignored) {
        // the SDK rejects the URL itself
      }
      // matched here rather than by azure-core, whose parser reads suffix wildcards differently
      if (host != null && NonProxyHosts.isNonProxyHost(host)) {
        return Optional.empty();
      }
      return forScheme(scheme == null ? ProxyConfiguration.SCHEME_HTTPS : scheme);
    }

    Optional<HttpClient> forScheme(String scheme) {
      return clients.computeIfAbsent(scheme.toLowerCase(Locale.ROOT), this::build);
    }

    private Optional<HttpClient> build(String scheme) {
      return proxyConfiguration
          .getProxyDetails(scheme)
          .map(details -> {
            var proxy =
                new ProxyOptions(
                    ProxyOptions.Type.HTTP, new InetSocketAddress(details.host(), details.port()));
            if (details.hasCredentials()) {
              proxy.setCredentials(details.user(), details.password());
            }
            return HttpClient.createDefault(new HttpClientOptions().setProxyOptions(proxy));
          });
    }
  }
}
