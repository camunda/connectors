/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.document;

import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.agenticai.aiagent.model.document.DocumentContentCapabilities.MediaTypePattern;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class DocumentContentCapabilitiesTest {

  @Nested
  class NormalizeMimeType {

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(
        strings = {
          "   ",
          "foo_bar",
          "text/",
          "/plain",
          "text/plain/extra",
          ";;;",
          "text/plain;",
          "text/plain; charset=",
          "text/plain; charset=bogus-charset-xyz",
          "text/plain; =utf-8"
        })
    void returnsNullForAbsentOrMalformedContentTypes(String rawContentType) {
      assertThat(DocumentContentCapabilities.normalizeMimeType(rawContentType)).isNull();
    }

    @ParameterizedTest
    @ValueSource(
        strings = {
          "image/png",
          "IMAGE/PNG",
          "  Image/Png  ",
          "image/png; charset=UTF-8",
          "image/png; charset=\"utf-8\""
        })
    void stripsParametersAndNormalizesToLowercase(String rawContentType) {
      assertThat(DocumentContentCapabilities.normalizeMimeType(rawContentType))
          .isEqualTo("image/png");
    }
  }

  @Nested
  class DefaultCapabilities {

    private final DocumentContentCapabilities defaults = DocumentContentCapabilities.defaults();

    @ParameterizedTest
    @ValueSource(
        strings = {
          "image/jpeg",
          "image/png",
          "image/gif",
          "image/webp",
          "IMAGE/PNG; charset=UTF-8"
        })
    void classifiesStandardImageTypesAsImage(String contentType) {
      assertThat(defaults.classify(contentType)).contains(DocumentContentKind.IMAGE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"application/pdf", "APPLICATION/PDF"})
    void classifiesPdfAsPdf(String contentType) {
      assertThat(defaults.classify(contentType)).contains(DocumentContentKind.PDF);
    }

    @ParameterizedTest
    @ValueSource(
        strings = {
          "text/plain",
          "text/csv",
          "text/x-custom",
          "application/json",
          "application/xml",
          "application/yaml",
          "application/x-yaml",
          "application/problem+json",
          "application/atom+xml",
          "application/vnd.oai.openapi+yaml",
          "application/json; charset=UTF-8"
        })
    void classifiesStandardTextTypesAsText(String contentType) {
      assertThat(defaults.classify(contentType)).contains(DocumentContentKind.TEXT);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(
        strings = {
          "application/zip",
          "application/octet-stream",
          "application/msword",
          "image/tiff",
          "audio/mpeg",
          "video/mp4",
          "application/+json",
          "foo_bar"
        })
    void doesNotMatchUnsupportedContentTypes(String contentType) {
      assertThat(defaults.classify(contentType)).isEmpty();
    }

    @Test
    void everySampleMimeTypeMatchesItsDeclaredCapabilities() {
      assertThat(defaults.sampleMimeTypes())
          .isNotEmpty()
          .allSatisfy(mime -> assertThat(defaults.classify(mime)).isPresent());
    }
  }

  @Nested
  class WideningAndPrecedence {

    @Test
    void customProviderCanWidenDefaultsWithNewKindsAndPatterns() {
      final var audio = DocumentContentKind.of("audio");
      final var capabilities =
          DocumentContentCapabilities.defaults().toBuilder()
              .allow(audio, 25L * 1024 * 1024, MediaTypePattern.typeWildcard("audio"))
              .build();

      assertThat(capabilities.classify("audio/mpeg")).contains(audio);
      assertThat(capabilities.capability(audio))
          .get()
          .extracting(DocumentContentCapabilities.KindCapability::maxSizeBytes)
          .isEqualTo(25L * 1024 * 1024);
      assertThat(capabilities.classify("application/pdf")).contains(DocumentContentKind.PDF);
      assertThat(capabilities.sampleMimeTypes()).contains("audio/x-sample");
    }

    @Test
    void preservesDeclarationOrderWhenTwoKindsMatchTheSameMimeType() {
      final var csvKind = DocumentContentKind.of("csv");
      final var capabilities =
          DocumentContentCapabilities.builder()
              .allow(csvKind, 1024L, MediaTypePattern.exact("text/csv"))
              .allow(
                  DocumentContentKind.TEXT,
                  4096L,
                  DocumentContentCapabilities.STANDARD_TEXT_MEDIA_TYPES)
              .build();

      assertThat(capabilities.classify("text/csv")).contains(csvKind);
      assertThat(capabilities.classify("text/plain")).contains(DocumentContentKind.TEXT);
    }

    @Test
    void kindNormalizesAndValidatesIdentifier() {
      assertThat(DocumentContentKind.of("  Audio-Clip  ").value()).isEqualTo("audio-clip");
      assertThatThrownBy(() -> DocumentContentKind.of("   "))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> DocumentContentKind.of("1invalid"))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Nested
  class OperatorLimits {

    @Test
    void lowersProviderLimitWhenOperatorLimitIsTighter() {
      final var effective =
          DocumentContentCapabilities.defaults()
              .withOperatorLimits(Map.of(DocumentContentKind.PDF, 1024L));

      assertThat(effective.capability(DocumentContentKind.PDF))
          .get()
          .extracting(DocumentContentCapabilities.KindCapability::maxSizeBytes)
          .isEqualTo(1024L);
      assertThat(effective.capability(DocumentContentKind.IMAGE))
          .get()
          .extracting(DocumentContentCapabilities.KindCapability::maxSizeBytes)
          .isEqualTo(DocumentContentCapabilities.DEFAULT_IMAGE_MAX_SIZE_BYTES);
    }

    @Test
    void neverRaisesProviderLimitAboveWhatProviderDeclared() {
      final long higherThanDefault = DocumentContentCapabilities.DEFAULT_IMAGE_MAX_SIZE_BYTES * 10;

      final var effective =
          DocumentContentCapabilities.defaults()
              .withOperatorLimits(Map.of(DocumentContentKind.IMAGE, higherThanDefault));

      assertThat(effective.capability(DocumentContentKind.IMAGE))
          .get()
          .extracting(DocumentContentCapabilities.KindCapability::maxSizeBytes)
          .isEqualTo(DocumentContentCapabilities.DEFAULT_IMAGE_MAX_SIZE_BYTES);
    }

    @Test
    void ignoresOperatorLimitsForKindsTheProviderDoesNotDeclare() {
      final var effective =
          DocumentContentCapabilities.defaults()
              .withOperatorLimits(Map.of(DocumentContentKind.OFFICE, 1024L));

      assertThat(effective).isEqualTo(DocumentContentCapabilities.defaults());
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, -1L, -1024L})
    void rejectsNonPositiveOperatorLimits(long invalidLimit) {
      assertThatThrownBy(() ->
              DocumentContentCapabilities.defaults()
                  .withOperatorLimits(Map.of(DocumentContentKind.TEXT, invalidLimit)))
          .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsNullOperatorLimitsMap() {
      assertThatThrownBy(
              () -> DocumentContentCapabilities.defaults().withOperatorLimits(castToNonNull(null)))
          .isInstanceOf(NullPointerException.class);
    }
  }
}
