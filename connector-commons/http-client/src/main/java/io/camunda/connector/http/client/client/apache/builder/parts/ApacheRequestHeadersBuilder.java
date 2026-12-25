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
package io.camunda.connector.http.client.client.apache.builder.parts;

import static java.util.function.Predicate.not;
import static org.apache.hc.core5.http.ContentType.APPLICATION_JSON;
import static org.apache.hc.core5.http.ContentType.MULTIPART_FORM_DATA;
import static org.apache.hc.core5.http.HttpHeaders.CONTENT_TYPE;

import io.camunda.connector.http.client.model.HttpClientRequest;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.support.ClassicRequestBuilder;

public class ApacheRequestHeadersBuilder implements ApacheRequestPartBuilder {

  @Override
  public void build(ClassicRequestBuilder builder, HttpClientRequest request) {
    var headers = sanitizedHeaders(request);

    var hasContentTypeHeader =
        headers.entrySet().stream().anyMatch(e -> e.getKey().equalsIgnoreCase(CONTENT_TYPE));
    if (request.getMethod().supportsBody && request.hasBody() && !hasContentTypeHeader) {
      // default content type
      builder.addHeader(CONTENT_TYPE, APPLICATION_JSON.getMimeType());
    }
    headers.entrySet().stream()
        .filter(not(isMultipartContentTypeProvidedByEntity(request)))
        .forEach(e -> builder.addHeader(e.getKey(), e.getValue()));
  }

  /**
   * Filters out a multipart/form-data Content-Type header when the entity should supply it instead.
   *
   * <p>Without a boundary, keeping the caller's header prevents Apache HttpClient from adding the
   * generated boundary. For map bodies handled by {@link DocumentAwareMultipartEntityBuilder}, we
   * also defer to the entity when the caller's header declares a charset so the wire header stays
   * consistent with the UTF-8 multipart body while preserving any custom boundary.
   */
  private Predicate<Map.Entry<String, String>> isMultipartContentTypeProvidedByEntity(
      HttpClientRequest request) {
    boolean hasMapMultipartBody =
        request.getMethod().supportsBody
            && request.hasBody()
            && request.getBody() instanceof Map<?, ?>;
    return e -> {
      if (e.getKey() == null
          || !e.getKey().equalsIgnoreCase(CONTENT_TYPE)
          || e.getValue() == null) {
        return false;
      }
      ContentType parsed;
      try {
        parsed = ContentType.parse(e.getValue());
      } catch (IllegalArgumentException ex) {
        return false;
      }
      if (parsed == null
          || !parsed.getMimeType().equalsIgnoreCase(MULTIPART_FORM_DATA.getMimeType())) {
        return false;
      }
      String boundary = parsed.getParameter("boundary");
      boolean hasBoundary = boundary != null && !boundary.isBlank();
      if (hasMapMultipartBody) {
        return !hasBoundary || parsed.getCharset() != null;
      }
      return !hasBoundary;
    };
  }

  /** Remove the content type header if it is {@code null}. */
  private Map<String, String> sanitizedHeaders(HttpClientRequest request) {
    var headers = request.getHeaders().map(HashMap::new).orElse(new HashMap<>());
    headers.entrySet().stream()
        .filter(entry ->
            Objects.isNull(entry.getValue()) && Objects.equals(entry.getKey(), CONTENT_TYPE))
        .findFirst()
        .ifPresent(entry -> headers.remove(entry.getKey()));
    return headers;
  }
}
