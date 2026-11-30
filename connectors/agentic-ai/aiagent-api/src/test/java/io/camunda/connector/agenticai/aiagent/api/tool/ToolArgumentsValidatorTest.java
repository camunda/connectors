/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.agenticai.aiagent.api.tool.ToolArgumentsValidator.Problem;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolArgumentsValidator.Result;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ToolArgumentsValidatorTest {

  private static final Map<String, Object> SEARCH_SCHEMA =
      Map.of("type", "object", "properties", orderedProperties(), "required", List.of("tags"));

  @Test
  void forSchemaRejectsAStringForAnArrayParameterAndAcceptsTheArray() {
    final var validator = ToolArgumentsValidator.forSchema(SEARCH_SCHEMA);

    assertThat(validator.validate(Map.of("tags", "a, b")))
        .isEqualTo(new Result.Invalid(List.of(new Problem("tags", "expected array, got string"))));
    assertThat(validator.validate(Map.of("tags", List.of("a", "b")))).isEqualTo(new Result.Valid());
  }

  @Test
  void forSchemaReportsOneProblemPerPath() {
    final var validator = ToolArgumentsValidator.forSchema(SEARCH_SCHEMA);

    assertThat(validator.validate(Map.of("tags", List.of("a", 2), "limit", "ten")))
        .isEqualTo(
            new Result.Invalid(
                List.of(
                    new Problem("tags[1]", "expected string, got integer"),
                    new Problem("limit", "expected integer, got string"))));
    assertThat(validator.validate(Map.of()))
        .isEqualTo(
            new Result.Invalid(List.of(new Problem("tags", "required property 'tags' not found"))));
  }

  @Test
  void forSchemaThrowsForASchemaThatDoesNotCompile() {
    final Map<String, Object> schema =
        Map.of("properties", Map.of("name", Map.of("pattern", "([")));

    assertThatThrownBy(() -> ToolArgumentsValidator.forSchema(schema))
        .isInstanceOf(InvalidToolInputSchemaException.class)
        .hasMessageContaining("([")
        .hasCauseInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void allowAllAcceptsAnyArguments() {
    final var validator = ToolArgumentsValidator.allowAll();

    assertThat(validator.validate(Map.of())).isEqualTo(new Result.Valid());
    assertThat(validator.validate(Map.of("tags", 5, "unknown", List.of(true))))
        .isEqualTo(new Result.Valid());
  }

  @Test
  void anInvalidResultWithoutAProblemIsRefused() {
    assertThatThrownBy(() -> new Result.Invalid(List.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static Map<String, Object> orderedProperties() {
    final var properties = new LinkedHashMap<String, Object>();
    properties.put("tags", Map.of("type", "array", "items", Map.of("type", "string")));
    properties.put("limit", Map.of("type", "integer"));
    return properties;
  }
}
