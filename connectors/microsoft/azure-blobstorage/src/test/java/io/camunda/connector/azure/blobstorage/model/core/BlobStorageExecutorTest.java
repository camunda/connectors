/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.azure.blobstorage.model.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

import com.azure.core.http.rest.Response;
import com.azure.core.util.BinaryData;
import com.azure.core.util.Context;
import com.azure.storage.blob.BlobClient;
import com.azure.storage.blob.BlobContainerClient;
import com.azure.storage.blob.BlobContainerClientBuilder;
import com.azure.storage.blob.models.BlobDownloadContentResponse;
import com.azure.storage.blob.options.BlobParallelUploadOptions;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentReturn;
import io.camunda.connector.api.document.DocumentReturnChoice;
import io.camunda.connector.azure.blobstorage.model.request.BlobStorageOperation;
import io.camunda.connector.azure.blobstorage.model.request.DownloadBlob;
import io.camunda.connector.azure.blobstorage.model.request.UploadBlob;
import io.camunda.connector.azure.blobstorage.model.request.auth.SASAuthentication;
import io.camunda.connector.azure.blobstorage.model.response.DownloadResponse;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class BlobStorageExecutorTest {
  private static final String BODY = "{\"count\":42}";

  private final BlobClient blob = mock(BlobClient.class);

  private Object execute(BlobStorageOperation operation, boolean useDocumentReturn) {
    var executor =
        new BlobStorageExecutor(
            new SASAuthentication("unused", "https://example.invalid"),
            request -> {
              throw new AssertionError("Unexpected document upload");
            });
    var container = mock(BlobContainerClient.class);
    when(container.getBlobClient("report.json")).thenReturn(blob);
    try (var builders =
        mockConstruction(
            BlobContainerClientBuilder.class,
            withSettings().defaultAnswer(RETURNS_SELF),
            (builder, context) -> when(builder.buildClient()).thenReturn(container))) {
      return executor.execute(operation, useDocumentReturn);
    }
  }

  private Object download(boolean useDocumentReturn) {
    var response = mock(BlobDownloadContentResponse.class, RETURNS_DEEP_STUBS);
    when(blob.downloadContentWithResponse(any(), isNull(), isNull(), isNull()))
        .thenReturn(response);
    when(response.getValue()).thenReturn(BinaryData.fromString(BODY));
    when(response.getDeserializedHeaders().getContentType()).thenReturn("application/json");
    return execute(new DownloadBlob("reports", "report.json", false), useDocumentReturn);
  }

  @Test
  void uploadFallsBackToDocumentNameAndPreservesContentType() {
    var document = mock(Document.class, RETURNS_DEEP_STUBS);
    when(document.metadata().getFileName()).thenReturn("report.json");
    when(document.metadata().getContentType()).thenReturn("application/json");
    when(document.asInputStream()).thenReturn(InputStream.nullInputStream());
    doReturn(mock(Response.class))
        .when(blob)
        .uploadWithResponse(any(BlobParallelUploadOptions.class), any(), any());

    execute(new UploadBlob("reports", document, null, 30), false);

    var options = ArgumentCaptor.forClass(BlobParallelUploadOptions.class);
    verify(blob)
        .uploadWithResponse(options.capture(), eq(Duration.ofSeconds(30)), eq(Context.NONE));
    assertThat(options.getValue().getHeaders().getContentType()).isEqualTo("application/json");
  }

  @Test
  void legacyDownloadReturnsRawText() {
    assertThat(download(false)).isEqualTo(new DownloadResponse.StringContent(BODY));
  }

  @Test
  void documentReturnPreservesMetadataAndWrapsConvertedJson() throws IOException {
    var result = (DocumentReturn<?>) download(true);
    assertThat(result.payload().fileName()).isEqualTo("report.json");
    assertThat(result.payload().contentType()).isEqualTo("application/json");
    try (var stream = result.payload().stream()) {
      assertThat(stream).hasContent(BODY);
    }
    var json = Map.of("count", 42);
    assertThat(result.wrap().apply(json, DocumentReturnChoice.JSON))
        .isEqualTo(new DownloadResponse.JsonContent(json));
  }
}
