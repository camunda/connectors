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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentMetadata;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.HttpEntity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class DocumentAwareMultipartEntityBuilderTest {

  @ParameterizedTest
  @ValueSource(strings = {"Grüße 日本", "Français été", "مرحبا", "中文", "😀"})
  void shouldEncodeScalarAndListTextAsUtf8_whenBuildingMultipart(String value) throws IOException {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("scalar", value);
    body.put("items", List.of(value, "second"));
    ContentType inputType = ContentType.parse("multipart/form-data; boundary=test-boundary");

    HttpEntity entity = new DocumentAwareMultipartEntityBuilder(body, inputType).build();

    ContentType actualType = ContentType.parse(entity.getContentType());
    assertThat(actualType.getMimeType()).isEqualTo(ContentType.MULTIPART_FORM_DATA.getMimeType());
    assertThat(actualType.getParameter("boundary")).isEqualTo("test-boundary");
    assertThat(actualType.getCharset()).isNull();

    ByteArrayOutputStream output = new ByteArrayOutputStream();
    entity.writeTo(output);

    String expected =
        "--test-boundary\r\n"
            + "Content-Disposition: form-data; name=\"scalar\"\r\n\r\n"
            + value
            + "\r\n--test-boundary\r\n"
            + "Content-Disposition: form-data; name=\"items\"\r\n\r\n"
            + value
            + "\r\n--test-boundary\r\n"
            + "Content-Disposition: form-data; name=\"items\"\r\n\r\n"
            + "second\r\n--test-boundary--\r\n";

    assertThat(output.toByteArray()).isEqualTo(expected.getBytes(StandardCharsets.UTF_8));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "multipart/form-data",
        "multipart/form-data; charset=ISO-8859-1",
        "multipart/form-data; charset=UTF-8"
      })
  void shouldOmitCharsetOnGeneratedOuterContentType_whenNoBoundaryProvided(String headerValue)
      throws IOException {
    String value = "Grüße 日本";
    HttpEntity entity =
        new DocumentAwareMultipartEntityBuilder(
                Map.of("language_code", value), ContentType.parse(headerValue))
            .build();

    ContentType actualType = ContentType.parse(entity.getContentType());
    String boundary = actualType.getParameter("boundary");
    assertThat(actualType.getMimeType()).isEqualTo(ContentType.MULTIPART_FORM_DATA.getMimeType());
    assertThat(boundary).isNotBlank();
    assertThat(actualType.getCharset()).isNull();

    ByteArrayOutputStream output = new ByteArrayOutputStream();
    entity.writeTo(output);

    String expected =
        "--"
            + boundary
            + "\r\nContent-Disposition: form-data; name=\"language_code\"\r\n\r\n"
            + value
            + "\r\n--"
            + boundary
            + "--\r\n";
    assertThat(output.toByteArray()).isEqualTo(expected.getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void shouldPreserveScalarConversionAndIgnoreNulls_whenBuildingMultipart() throws IOException {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("number", 42);
    body.put("flag", true);
    body.put("empty", "");
    body.put("map", Map.of("city", "東京"));
    body.put("ignored", null);

    HttpEntity entity =
        new DocumentAwareMultipartEntityBuilder(
                body, ContentType.parse("multipart/form-data; boundary=test-boundary"))
            .build();

    ByteArrayOutputStream output = new ByteArrayOutputStream();
    entity.writeTo(output);

    String expected =
        "--test-boundary\r\n"
            + "Content-Disposition: form-data; name=\"number\"\r\n\r\n"
            + "42\r\n--test-boundary\r\n"
            + "Content-Disposition: form-data; name=\"flag\"\r\n\r\n"
            + "true\r\n--test-boundary\r\n"
            + "Content-Disposition: form-data; name=\"empty\"\r\n\r\n"
            + "\r\n--test-boundary\r\n"
            + "Content-Disposition: form-data; name=\"map\"\r\n\r\n"
            + "{city=東京}\r\n--test-boundary--\r\n";

    assertThat(output.toByteArray()).isEqualTo(expected.getBytes(StandardCharsets.UTF_8));

    Map<String, Object> allNullBody = new LinkedHashMap<>();
    allNullBody.put("ignored", null);
    HttpEntity emptyEntity =
        new DocumentAwareMultipartEntityBuilder(allNullBody, ContentType.MULTIPART_FORM_DATA)
            .build();
    ContentType emptyType = ContentType.parse(emptyEntity.getContentType());
    assertThat(emptyType.getMimeType()).isEqualTo(ContentType.MULTIPART_FORM_DATA.getMimeType());
    assertThat(emptyType.getParameter("boundary")).isNotBlank();
    assertThat(emptyType.getCharset()).isNull();
  }

  @Test
  void shouldPreserveDocumentParts_whenMixedWithUtf8Text() throws IOException {
    byte[] rawBytes = new byte[] {0x00, (byte) 0xFF, (byte) 0x80, 0x41};
    Document scalarDoc = mockDocument("report.bin", "application/octet-stream", rawBytes);
    Document listDoc = mockDocument("extra.bin", "application/octet-stream", rawBytes);

    Map<String, Object> body = new LinkedHashMap<>();
    body.put("file", scalarDoc);
    body.put("label", "Grüße 日本");
    body.put("mixed", List.of("مرحبا", listDoc));

    HttpEntity entity =
        new DocumentAwareMultipartEntityBuilder(
                body, ContentType.parse("multipart/form-data; boundary=test-boundary"))
            .build();

    ByteArrayOutputStream output = new ByteArrayOutputStream();
    entity.writeTo(output);

    ByteArrayOutputStream expected = new ByteArrayOutputStream();
    expected.write(
        ("--test-boundary\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"report.bin\"\r\n"
                + "Content-Type: application/octet-stream\r\n\r\n")
            .getBytes(StandardCharsets.UTF_8));
    expected.write(rawBytes);
    expected.write(
        ("\r\n--test-boundary\r\n"
                + "Content-Disposition: form-data; name=\"label\"\r\n\r\n"
                + "Grüße 日本"
                + "\r\n--test-boundary\r\n"
                + "Content-Disposition: form-data; name=\"mixed\"\r\n\r\n"
                + "مرحبا"
                + "\r\n--test-boundary\r\n"
                + "Content-Disposition: form-data; name=\"mixed\"; filename=\"extra.bin\"\r\n"
                + "Content-Type: application/octet-stream\r\n\r\n")
            .getBytes(StandardCharsets.UTF_8));
    expected.write(rawBytes);
    expected.write("\r\n--test-boundary--\r\n".getBytes(StandardCharsets.UTF_8));

    assertThat(output.toByteArray()).isEqualTo(expected.toByteArray());
  }

  private Document mockDocument(String fileName, String contentType, byte[] content) {
    DocumentMetadata metadata = mock(DocumentMetadata.class);
    when(metadata.getFileName()).thenReturn(fileName);
    when(metadata.getContentType()).thenReturn(contentType);

    Document document = mock(Document.class);
    when(document.metadata()).thenReturn(metadata);
    when(document.asInputStream()).thenAnswer(invocation -> new ByteArrayInputStream(content));
    return document;
  }
}
