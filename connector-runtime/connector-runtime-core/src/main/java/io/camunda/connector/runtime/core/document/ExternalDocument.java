/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. Camunda licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.camunda.connector.runtime.core.document;

import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentLinkParameters;
import io.camunda.connector.api.document.DocumentMetadata;
import io.camunda.connector.api.document.DocumentReference;
import io.camunda.connector.api.error.ConnectorExceptionBuilder;
import io.camunda.connector.http.client.mapper.HttpResponse;
import io.camunda.connector.http.client.utils.HeadersHelper;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Map;
import java.util.function.Function;
import org.apache.hc.core5.http.HttpHeaders;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ExternalDocument implements Document {

  private final String url;
  private final String name;
  private transient @Nullable DocumentMetadata metadata;
  Function<String, HttpResponse<byte[]>> downloadDocument;
  private @Nullable HttpResponse<byte[]> result = null;

  private static final Logger LOGGER = LoggerFactory.getLogger(ExternalDocument.class);

  public ExternalDocument(
      String url, String name, Function<String, HttpResponse<byte[]>> downloadDocument) {
    this.url = url;
    this.name = name;
    this.downloadDocument = downloadDocument;
  }

  private HttpResponse<byte[]> getResult() {
    if (result == null) {
      HttpResponse<byte[]> downloaded = downloadDocument.apply(url);
      LOGGER.debug(
          "Downloading external document completed with status code: {}", downloaded.status());
      validateStatus(downloaded);
      this.result = downloaded;
    }
    return result;
  }

  private static void validateStatus(HttpResponse<byte[]> response) {
    int status = response.status();
    if (status >= 300 && status < 400) {
      String location =
          response.headers() != null
              ? HeadersHelper.getHeaderIgnoreCase(response.headers(), HttpHeaders.LOCATION)
              : null;
      String message =
          location != null && !location.isBlank()
              ? "External document download failed with HTTP "
                  + status
                  + " redirect to '"
                  + location
                  + "'. Redirects are not followed for external documents."
              : "External document download failed with HTTP "
                  + status
                  + ". Redirects and non-content 3xx responses are not supported for external"
                  + " documents.";
      throw new ConnectorExceptionBuilder()
          .errorCode(String.valueOf(status))
          .message(message)
          .build();
    }
  }

  @Override
  public DocumentMetadata metadata() {
    if (metadata != null) {
      return metadata;
    }
    var metadata =
        new DocumentMetadata() {
          @Override
          public String getContentType() {
            return HeadersHelper.getHeaderIgnoreCase(
                getResult().headers(), HttpHeaders.CONTENT_TYPE);
          }

          @Override
          public OffsetDateTime getExpiresAt() {
            return null;
          }

          @Override
          public Long getSize() {
            try {
              if (HeadersHelper.getHeaderIgnoreCase(
                      getResult().headers(), HttpHeaders.CONTENT_LENGTH)
                  instanceof String sizeStr) {
                return Long.parseLong(sizeStr);
              }
            } catch (NumberFormatException e) {
              LOGGER.debug("Could not parse content-length header, using the body length");
            }
            // The body is already downloaded, so its length is known even without the header.
            byte[] body = getResult().entity();
            return body != null ? body.length : -1L;
          }

          @Override
          public String getFileName() {
            return name != null
                ? name
                : HttpHeaderFilenameResolver.getFilename(getResult().headers());
          }

          @Override
          public String getProcessDefinitionId() {
            return "";
          }

          @Override
          public Long getProcessInstanceKey() {
            return 0L;
          }

          @Override
          public Map<String, Object> getCustomProperties() {
            return Map.of();
          }
        };
    this.metadata = metadata;
    return metadata;
  }

  @Override
  public String asBase64() {
    return Base64.getEncoder().encodeToString(asByteArray());
  }

  @Override
  public InputStream asInputStream() {
    HttpResponse<byte[]> response = getResult();
    byte[] resultBody = response.entity();
    if (resultBody == null) {
      throw new ConnectorExceptionBuilder()
          .errorCode(String.valueOf(response.status()))
          .message(
              "External document download returned no response body (HTTP status "
                  + response.status()
                  + ").")
          .build();
    }
    return new ByteArrayInputStream(resultBody);
  }

  @Override
  public byte[] asByteArray() {
    try (InputStream inputStream = asInputStream()) {
      return inputStream.readAllBytes();
    } catch (IOException e) {
      return null;
    }
  }

  @Override
  public DocumentReference reference() {
    return new DocumentReference.ExternalDocumentReference() {
      @Override
      public String url() {
        return url;
      }

      @Override
      public String name() {
        return name;
      }
    };
  }

  @Override
  public String generateLink(DocumentLinkParameters parameters) {
    return url;
  }
}
