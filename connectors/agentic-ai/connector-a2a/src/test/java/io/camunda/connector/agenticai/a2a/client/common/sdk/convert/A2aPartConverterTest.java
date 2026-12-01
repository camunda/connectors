/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */

package io.camunda.connector.agenticai.a2a.client.common.sdk.convert;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aDataPart;
import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aDocumentPart;
import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aTextPart;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import java.util.List;
import java.util.Map;
import org.a2aproject.sdk.spec.DataPart;
import org.a2aproject.sdk.spec.FilePart;
import org.a2aproject.sdk.spec.FileWithBytes;
import org.a2aproject.sdk.spec.FileWithUri;
import org.a2aproject.sdk.spec.Part;
import org.a2aproject.sdk.spec.TextPart;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;

class A2aPartConverterTest {

  private final DocumentFactory documentFactory =
      new DocumentFactoryImpl(InMemoryDocumentStore.INSTANCE);
  private final A2aPartConverterImpl converter = new A2aPartConverterImpl(documentFactory);

  @ParameterizedTest
  @NullAndEmptySource
  void convertNullOrEmptyPartsReturnsEmptyList(List<Part<?>> parts) {
    assertThat(converter.convert(parts)).isEmpty();
  }

  @Test
  void convertTextPartToA2aTextPart() {
    TextPart textPart = new TextPart("Hello, world!", null);

    var result = converter.convert(textPart);

    assertThat(result).isInstanceOf(A2aTextPart.class);
    assertThat(((A2aTextPart) result).text()).isEqualTo("Hello, world!");
    assertThat(result.metadata()).isNull();
  }

  @Test
  void convertTextPartWithMetadataPreservesMetadata() {
    Map<String, Object> metadata = Map.of("key", "value", "num", 42);
    TextPart textPart = new TextPart("Hello, world!", metadata);

    var result = converter.convert(List.of(textPart));

    assertThat(result)
        .satisfiesExactly(content -> {
          assertThat(content).isInstanceOf(A2aTextPart.class);
          assertThat(content.metadata()).isEqualTo(metadata);
        });
  }

  @Test
  void convertDataPartToA2aDataPart() {
    Map<String, Object> data = Map.of("field1", "value1", "field2", 123);
    DataPart dataPart = new DataPart(data, null);

    var result = converter.convert(dataPart);

    assertThat(result).isInstanceOf(A2aDataPart.class);
    assertThat(((A2aDataPart) result).content()).isEqualTo(data);
    assertThat(result.metadata()).isNull();
  }

  @Test
  void convertDataPartWithMetadataPreservesMetadata() {
    Map<String, Object> data = Map.of("field1", "value1");
    Map<String, Object> metadata = Map.of("source", "test");
    DataPart dataPart = new DataPart(data, metadata);

    var result = converter.convert(List.of(dataPart));

    assertThat(result)
        .satisfiesExactly(content -> {
          assertThat(content).isInstanceOf(A2aDataPart.class);
          assertThat(content.metadata()).isEqualTo(metadata);
        });
  }

  @Test
  void convertMultiplePartsOfDifferentTypes() {
    TextPart textPart1 = new TextPart("First text", null);
    Map<String, Object> data = Map.of("key", "value");
    DataPart dataPart = new DataPart(data, null);
    TextPart textPart2 = new TextPart("Second text", null);

    var result = converter.convert(List.of(textPart1, dataPart, textPart2));

    assertThat(result)
        .satisfiesExactly(
            first -> {
              assertThat(first).isInstanceOf(A2aTextPart.class);
              assertThat(((A2aTextPart) first).text()).isEqualTo("First text");
            },
            second -> {
              assertThat(second).isInstanceOf(A2aDataPart.class);
              assertThat(((A2aDataPart) second).content()).isEqualTo(data);
            },
            third -> {
              assertThat(third).isInstanceOf(A2aTextPart.class);
              assertThat(((A2aTextPart) third).text()).isEqualTo("Second text");
            });
  }

  @Test
  void convertsARawPartIntoADocumentWithMediaTypeAndFileName() {
    final var raw = "hello".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    final var filePart =
        new FilePart(
            new FileWithBytes(
                "text/plain", "hello.txt", java.util.Base64.getEncoder().encodeToString(raw)),
            Map.of("source", "agent"));

    final var result = converter.convert(filePart);

    assertThat(result).isInstanceOf(A2aDocumentPart.class);
    final var documentPart = (A2aDocumentPart) result;
    assertThat(documentPart.document().asByteArray()).isEqualTo(raw);
    assertThat(documentPart.document().metadata().getContentType()).isEqualTo("text/plain");
    assertThat(documentPart.document().metadata().getFileName()).isEqualTo("hello.txt");
    assertThat(documentPart.metadata()).containsEntry("source", "agent");
  }

  @Test
  void passesAUrlPartThroughAsAUrl() {
    final var filePart =
        new FilePart(
            new FileWithUri(
                "application/pdf", "report.pdf", "https://agent.example.com/report.pdf"),
            null);

    final var result = converter.convert(filePart);

    assertThat(result).isInstanceOf(A2aDataPart.class);
    assertThat(((A2aDataPart) result).content())
        .isEqualTo(
            Map.of(
                "url", "https://agent.example.com/report.pdf",
                "filename", "report.pdf",
                "mediaType", "application/pdf"));
  }
}
