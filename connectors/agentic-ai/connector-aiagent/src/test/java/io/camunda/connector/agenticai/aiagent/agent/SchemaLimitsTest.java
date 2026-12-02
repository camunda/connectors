/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.api.error.ConnectorException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SchemaLimitsTest {

  private static final String ERROR_CODE = "SCHEMA_INVALID";
  private static final String SUBJECT = "The schema";

  /** A schema with {@code depth} nested JSON objects: arrays whose items are arrays. */
  static Map<String, Object> nestedItems(int depth) {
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
  static Map<String, Object> nestedProperties(int depth) {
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

    assertThatCode(() -> SchemaLimits.requireWithinLimits(ERROR_CODE, SUBJECT, schema))
        .doesNotThrowAnyException();
  }

  @Test
  void acceptsASchemaAtTheDepthLimit() {
    assertThatCode(() -> SchemaLimits.requireWithinLimits(ERROR_CODE, SUBJECT, nestedItems(1000)))
        .doesNotThrowAnyException();
  }

  @Test
  void rejectsASchemaNestedDeeperThanTheLimit() {
    assertThatThrownBy(
            () -> SchemaLimits.requireWithinLimits(ERROR_CODE, SUBJECT, nestedProperties(1001)))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e -> {
              assertThat(e.getErrorCode()).isEqualTo(ERROR_CODE);
              assertThat(e.getMessage())
                  .isEqualTo(
                      "The schema is nested deeper than 1000 levels. Reduce the nesting of the schema.");
            });
  }

  @Test
  void rejectsAVeryDeepSchemaWithTheLimitError() {
    assertThatThrownBy(
            () -> SchemaLimits.requireWithinLimits(ERROR_CODE, SUBJECT, nestedItems(2000)))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e -> {
              assertThat(e.getErrorCode()).isEqualTo(ERROR_CODE);
              assertThat(e.getMessage())
                  .isEqualTo(
                      "The schema is nested deeper than 1000 levels. Reduce the nesting of the schema.");
            });
  }

  @Test
  void rejectsASchemaLargerThanTheLimit() {
    final var schema = Map.<String, Object>of("type", "string", "description", "a".repeat(262_144));

    assertThatThrownBy(() -> SchemaLimits.requireWithinLimits(ERROR_CODE, SUBJECT, schema))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e -> {
              assertThat(e.getErrorCode()).isEqualTo(ERROR_CODE);
              assertThat(e.getMessage())
                  .isEqualTo(
                      "The schema has 262178 bytes as JSON, more than the limit of 262144 bytes. Reduce the size of the schema.");
            });
  }

  @Test
  void acceptsASchemaWithADateDefault() {
    final var schema =
        Map.<String, Object>of(
            "type", "string", "format", "date", "default", LocalDate.of(2026, 1, 1));

    assertThatCode(() -> SchemaLimits.requireWithinLimits(ERROR_CODE, SUBJECT, schema))
        .doesNotThrowAnyException();
  }
}
