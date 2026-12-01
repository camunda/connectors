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

import com.fasterxml.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class JsonSchemaLimitsTest {

  private static final String PREFIX = "camunda.connector.agenticai.tools.schema";
  private static final String SUBJECT = "The input schema of the tool 'search'";
  private static final Pattern ACTUAL_DEPTH = Pattern.compile("is nested (\\d+) levels deep");
  private static final JsonMapper MAPPER = JsonMapper.builder().build();

  @Test
  void aSchemaAtTheDepthLimitPasses() {
    final var limits = new JsonSchemaLimits(PREFIX, 5, 1_000);

    assertThatCode(() -> limits.requireWithin(SUBJECT, chain(5))).doesNotThrowAnyException();
  }

  @Test
  void aSchemaOneLevelDeeperThanTheLimitFailsWithTheDepthText() {
    final var limits = new JsonSchemaLimits(PREFIX, 5, 1_000);

    assertThatThrownBy(() -> limits.requireWithin(SUBJECT, chain(6)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(
            "The input schema of the tool 'search' is nested 6 levels deep, more than the limit of"
                + " 5. Reduce the nesting of the schema, or raise the limit with the property"
                + " camunda.connector.agenticai.tools.schema.max-nesting-depth.");
  }

  @Test
  void aSchemaNested2000LevelsFailsWithTheDepthLimitError() {
    final var limits = new JsonSchemaLimits(PREFIX, 64, 262_144);
    final var schema = chain(2000);

    assertThatThrownBy(() -> limits.requireWithin(SUBJECT, schema))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("is nested 2000 levels deep, more than the limit of 64");
  }

  @Test
  void aMapNested100000LevelsFailsWithTheDepthTextWithoutAStackOverflow() {
    final var limits = new JsonSchemaLimits(PREFIX, 64, 262_144);
    final var schema = chain(100_000);

    assertThatThrownBy(() -> limits.requireWithin(SUBJECT, schema))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("is nested 100000 levels deep, more than the limit of 64");
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("positionsOfADeepContainer")
  void aContainerNested2000LevelsAtAnyPositionCountsTowardsTheDepth(
      String position, Map<String, Object> schema) {
    final var limits = new JsonSchemaLimits(PREFIX, 64, 10_000_000);

    assertThatThrownBy(() -> limits.requireWithin(SUBJECT, schema))
        .isInstanceOf(IllegalArgumentException.class)
        .satisfies(e -> assertThat(actualDepth(e)).isGreaterThan(2000));
  }

  static Stream<Arguments> positionsOfADeepContainer() {
    final var asMap =
        List.of(
            "properties",
            "items",
            "additionalProperties",
            "patternProperties",
            "dependentSchemas",
            "$defs",
            "not",
            "if",
            "then",
            "else",
            "contains",
            "propertyNames",
            "unevaluatedItems",
            "unevaluatedProperties",
            "contentSchema",
            "default",
            "const",
            "x-unknown");
    final var asList =
        List.of(
            "items",
            "prefixItems",
            "anyOf",
            "oneOf",
            "allOf",
            "enum",
            "examples",
            "default",
            "const",
            "x-unknown");
    final var rows = new ArrayList<Arguments>();
    for (final var keyword : asMap) {
      rows.add(Arguments.of(keyword + " as a map", inKeyword(keyword, chain(2000))));
    }
    for (final var keyword : asList) {
      rows.add(Arguments.of(keyword + " as a list", inKeyword(keyword, List.of(chain(2000)))));
    }
    rows.add(
        Arguments.of("a list of lists", inKeyword("enum", List.of(List.of(List.of(chain(2000)))))));
    return rows.stream();
  }

  @Test
  void aSchemaAtTheSizeLimitPasses() {
    final var limits = new JsonSchemaLimits(PREFIX, 64, 17);

    assertThatCode(() -> limits.requireWithin(SUBJECT, Map.of("type", "string")))
        .doesNotThrowAnyException();
  }

  @Test
  void aSchemaOneByteLargerThanTheLimitFailsWithTheSizeText() {
    final var limits = new JsonSchemaLimits(PREFIX, 64, 16);

    assertThatThrownBy(() -> limits.requireWithin(SUBJECT, Map.of("type", "string")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(
            "The input schema of the tool 'search' has 17 bytes as compact JSON, more than the"
                + " limit of 16 bytes. Reduce the size of the schema, or raise the limit with the"
                + " property camunda.connector.agenticai.tools.schema.max-size.");
  }

  @Test
  void aSchemaWithEscapesNonAsciiTextAndNumbersIsMeasuredAsTheBytesOfItsCompactJson()
      throws Exception {
    final var schema = new LinkedHashMap<String, Object>();
    schema.put("escapes", "quote \" backslash \\ newline \n tab \t control \u0001 slash /");
    schema.put("non-ascii", "äöü € 😀");
    schema.put("key-ä\"€", "value");
    schema.put("numbers", List.of(1, 2L, 1.5, 2.5f, new BigDecimal("1.50"), -7, 1e20));
    schema.put("flags", List.of(true, false));
    schema.put("nothing", null);
    schema.put("nested", List.of(List.of(), Map.of(), List.of(Map.of("a", List.of()))));
    final var expected = MAPPER.writeValueAsString(schema).getBytes(StandardCharsets.UTF_8).length;

    assertThatCode(() -> new JsonSchemaLimits(PREFIX, 64, expected).requireWithin(SUBJECT, schema))
        .doesNotThrowAnyException();
    assertThatThrownBy(
            () -> new JsonSchemaLimits(PREFIX, 64, expected - 1).requireWithin(SUBJECT, schema))
        .hasMessageContaining(" has " + expected + " bytes as compact JSON");
  }

  @Test
  void aSchemaOverBothLimitsFailsWithTheDepthText() {
    final var limits = new JsonSchemaLimits(PREFIX, 2, 5);

    assertThatThrownBy(() -> limits.requireWithin(SUBJECT, chain(3)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("levels deep")
        .hasMessageNotContaining("bytes");
  }

  @ParameterizedTest
  @MethodSource("limitsBelowOne")
  void aLimitBelowOneIsRejected(int depth, long size, String message) {
    assertThatThrownBy(() -> new JsonSchemaLimits(PREFIX, depth, size))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(message);
  }

  static Stream<Arguments> limitsBelowOne() {
    return Stream.of(
        Arguments.of(
            0,
            100L,
            "The property camunda.connector.agenticai.tools.schema.max-nesting-depth must be at"
                + " least 1, but is 0."),
        Arguments.of(
            -1,
            100L,
            "The property camunda.connector.agenticai.tools.schema.max-nesting-depth must be at"
                + " least 1, but is -1."),
        Arguments.of(
            64,
            0L,
            "The property camunda.connector.agenticai.tools.schema.max-size must be at least 1"
                + " byte, but is 0 bytes."));
  }

  private static int actualDepth(Throwable e) {
    final var matcher = ACTUAL_DEPTH.matcher(e.getMessage());
    assertThat(matcher.find()).as(e.getMessage()).isTrue();
    return Integer.parseInt(matcher.group(1));
  }

  private static Map<String, Object> inKeyword(String keyword, Object value) {
    return Map.of(
        "type",
        "object",
        "properties",
        Map.of("shallow", Map.of("type", "object", keyword, value)));
  }

  private static Map<String, Object> chain(int levels) {
    Map<String, Object> map = Map.of("type", "string");
    for (int i = 1; i < levels; i++) {
      map = Map.of("a", map);
    }
    return map;
  }
}
