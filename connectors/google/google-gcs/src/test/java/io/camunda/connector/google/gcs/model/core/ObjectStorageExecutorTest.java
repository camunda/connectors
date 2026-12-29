/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.google.gcs.model.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.cloud.ReadChannel;
import com.google.cloud.storage.BlobId;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageOptions;
import io.camunda.connector.api.document.DocumentReturn;
import io.camunda.connector.google.gcs.model.request.Authentication;
import io.camunda.connector.google.gcs.model.request.DownloadObject;
import io.camunda.connector.google.gcs.model.response.DownloadResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class ObjectStorageExecutorTest {
  private final Storage storage = mock(Storage.class);
  private final BlobId id = BlobId.of("bucket", "file.txt");

  private Object download(boolean useDocumentReturn) {
    var auth = new Authentication();
    auth.setJsonKey("{}");
    var executor =
        new ObjectStorageExecutor(
            auth,
            request -> {
              throw new AssertionError();
            });
    var builder = mock(StorageOptions.Builder.class, RETURNS_SELF);
    var options = mock(StorageOptions.class);
    when(builder.build()).thenReturn(options);
    when(options.getService()).thenReturn(storage);
    try (var credentials = mockStatic(ServiceAccountCredentials.class);
        var factories = mockStatic(StorageOptions.class)) {
      credentials
          .when(() -> ServiceAccountCredentials.fromStream(any()))
          .thenReturn(mock(ServiceAccountCredentials.class));
      factories.when(StorageOptions::newBuilder).thenReturn(builder);
      return executor.execute(
          new DownloadObject("project", "bucket", "file.txt", false), useDocumentReturn);
    }
  }

  @Test
  void legacyDownloadReturnsTextAndReleasesClientImmediately() throws Exception {
    doAnswer(
            call -> {
              call.getArgument(1, OutputStream.class)
                  .write("hello".getBytes(StandardCharsets.UTF_8));
              return null;
            })
        .when(storage)
        .downloadTo(eq(id), any(OutputStream.class));
    assertThat(download(false)).isEqualTo(new DownloadResponse.StringContent("hello"));
    verify(storage).close();
  }

  @Test
  void clientStaysOpenUntilConsumerClosesPayload() throws Exception {
    var reader = mock(ReadChannel.class);
    when(storage.reader(id)).thenReturn(reader);
    var result = (DocumentReturn<?>) download(true);
    try (var stream = result.payload().stream()) {
      verify(storage, never()).close();
      assertThat(result.payload().fileName()).isEqualTo("file.txt");
    }
    verify(reader).close();
    verify(storage).close();
  }

  @Test
  void failedOpenReleasesClientWithoutMaskingOriginalFailure() throws Exception {
    var failure = new IllegalStateException("Reader unavailable");
    var closeFailure = new IOException("Close failed");
    when(storage.reader(id)).thenThrow(failure);
    doThrow(closeFailure).when(storage).close();

    assertThatThrownBy(() -> download(true)).isSameAs(failure).hasSuppressedException(closeFailure);
    verify(storage).close();
  }
}
