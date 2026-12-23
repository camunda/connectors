/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.common.jsonschema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonSchemaLimitsTest {

  private static final String SUBJECT = "The schema";

  /**
   * A schema with {@code depth} nested JSON objects: array schemas whose items are array schemas.
   */
  private static Map<String, Object> nestedItems(int depth) {
    Map<String, Object> schema = Map.of("type", "string");
    for (int level = 1; level < depth; level++) {
      schema = Map.of("type", "array", "items", schema);
    }
    return schema;
  }

  /**
   * A schema with {@code depth} nested JSON objects: objects whose property is an object. Each
   * level counts twice, for the schema and for its {@code properties}.
   */
  private static Map<String, Object> nestedProperties(int depth) {
    final var even = depth % 2 == 0;
    Map<String, Object> schema =
        even ? Map.of("type", "object", "properties", Map.of()) : Map.of("type", "string");
    for (int level = even ? 2 : 1; level < depth; level += 2) {
      schema = Map.of("type", "object", "properties", Map.of("child", schema));
    }
    return schema;
  }

  @Test
  void acceptsASchemaWithinTheLimits() {
    final var schema =
        Map.<String, Object>of(
            "type",
            "object",
            "properties",
            Map.of("name", Map.of("type", "string")),
            "required",
            List.of("name"));

    assertThatCode(() -> JsonSchemaLimits.requireWithinLimits(SUBJECT, schema))
        .doesNotThrowAnyException();
  }

  @Test
  void acceptsASchemaAtTheDepthLimit() {
    assertThatCode(() -> JsonSchemaLimits.requireWithinLimits(SUBJECT, nestedItems(64)))
        .doesNotThrowAnyException();
  }

  @Test
  void rejectsASchemaNestedDeeperThanTheLimit() {
    assertThatThrownBy(() -> JsonSchemaLimits.requireWithinLimits(SUBJECT, nestedProperties(65)))
        .isInstanceOfSatisfying(
            IllegalArgumentException.class,
            e ->
                assertThat(e.getMessage())
                    .isEqualTo(
                        "The schema is nested deeper than 64 levels. Reduce the nesting of the schema."));
  }

  @Test
  void countsArraysTowardsTheDepth() {
    final var schema = Map.<String, Object>of("anyOf", List.of(nestedItems(63)));

    assertThatThrownBy(() -> JsonSchemaLimits.requireWithinLimits(SUBJECT, schema))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsAVeryDeepSchemaWithTheLimitError() {
    assertThatThrownBy(() -> JsonSchemaLimits.requireWithinLimits(SUBJECT, nestedItems(2000)))
        .isInstanceOfSatisfying(
            IllegalArgumentException.class,
            e ->
                assertThat(e.getMessage())
                    .isEqualTo(
                        "The schema is nested deeper than 64 levels. Reduce the nesting of the schema."));
  }

  /** A schema of {@code bytes} bytes as JSON. */
  private static Map<String, Object> schemaOfSize(int bytes) {
    final var overhead = "{\"type\":\"string\",\"description\":\"\"}".length();
    return Map.of("type", "string", "description", "a".repeat(bytes - overhead));
  }

  @Test
  void acceptsASchemaAtTheSizeLimit() {
    assertThatCode(() -> JsonSchemaLimits.requireWithinLimits(SUBJECT, schemaOfSize(262_144)))
        .doesNotThrowAnyException();
  }

  @Test
  void rejectsASchemaLargerThanTheLimit() {
    assertThatThrownBy(() -> JsonSchemaLimits.requireWithinLimits(SUBJECT, schemaOfSize(262_145)))
        .isInstanceOfSatisfying(
            IllegalArgumentException.class,
            e ->
                assertThat(e.getMessage())
                    .isEqualTo(
                        "The schema is larger than the limit of 262144 bytes as JSON. Reduce the size of the schema."));
  }

  @Test
  void rejectsASchemaThatSharesSubSchemasWithoutSerializingItCompletely() {
    Map<String, Object> schema = Map.of("type", "string");
    for (int level = 1; level < 40; level++) {
      schema = Map.of("first", schema, "second", schema);
    }
    final var sharing = schema;

    assertTimeoutPreemptively(
        Duration.ofSeconds(5),
        () ->
            assertThatThrownBy(() -> JsonSchemaLimits.requireWithinLimits(SUBJECT, sharing))
                .isInstanceOfSatisfying(
                    IllegalArgumentException.class,
                    e ->
                        assertThat(e.getMessage())
                            .isEqualTo(
                                "The schema is larger than the limit of 262144 bytes as JSON. Reduce the size of the schema.")));
  }

  @Test
  void acceptsAJavaTimeValueInASchemaWithinTheLimits() {
    final var schema =
        Map.<String, Object>of(
            "type",
            "string",
            "default",
            LocalDate.of(2026, 12, 2),
            "enum",
            List.of(Duration.ofMinutes(5), OffsetDateTime.parse("2026-12-02T10:15:30+01:00")));

    assertThatCode(() -> JsonSchemaLimits.requireWithinLimits(SUBJECT, schema))
        .doesNotThrowAnyException();
  }

  @Test
  void rejectsASchemaWithJavaTimeValuesThatIsLargerThanTheLimit() {
    final var schema =
        Map.<String, Object>of(
            "default", LocalDate.of(2026, 12, 2), "description", "a".repeat(262_144));

    assertThatThrownBy(() -> JsonSchemaLimits.requireWithinLimits(SUBJECT, schema))
        .isInstanceOfSatisfying(
            IllegalArgumentException.class,
            e ->
                assertThat(e.getMessage())
                    .isEqualTo(
                        "The schema is larger than the limit of 262144 bytes as JSON. Reduce the size of the schema."));
  }
}
