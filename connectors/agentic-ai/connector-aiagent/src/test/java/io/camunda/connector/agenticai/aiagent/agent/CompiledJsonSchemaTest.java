/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class CompiledJsonSchemaTest {

  private static final JsonMapper MAPPER = JsonMapper.builder().build();

  @TempDir static Path tempDir;

  @Test
  void aRefOrADialectAtAnHttpUrlFailsToCompileWithoutARequest() throws IOException {
    final var requests = new AtomicInteger();
    final var server =
        HttpServer.create(
            new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0), 0);
    server.createContext(
        "/",
        exchange -> {
          requests.incrementAndGet();
          final var body = "{\"type\": \"string\"}".getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(200, body.length);
          exchange.getResponseBody().write(body);
          exchange.close();
        });
    server.start();
    try {
      final var url = "http://127.0.0.1:" + server.getAddress().getPort() + "/schema.json";

      assertThatThrownBy(() -> CompiledJsonSchema.compile(json("{\"$ref\": \"" + url + "\"}")))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() ->
              CompiledJsonSchema.compile(
                  json("{\"$schema\": \"" + url + "\", \"type\": \"object\"}")))
          .isInstanceOf(IllegalArgumentException.class);
      assertThat(requests).hasValue(0);
    } finally {
      server.stop(0);
    }
  }

  static Stream<String> refsToOtherResources() throws IOException {
    final var file = tempDir.resolve("external.json");
    Files.writeString(file, "{\"type\": \"string\"}");
    return Stream.of(
        "{\"properties\": {\"a\": {\"$ref\": \"" + file.toUri() + "\"}}}",
        "{\"properties\": {\"a\": {\"$ref\": \"classpath:jsonschema/external-string.json\"}}}",
        "{\"properties\": {\"a\": {\"$ref\": \"resource:jsonschema/external-string.json\"}}}",
        "{\"properties\": {\"a\": {\"$ref\": \"https://example.com/other\"}}}");
  }

  @ParameterizedTest
  @MethodSource("refsToOtherResources")
  void aRefToAnExistingFileOrClasspathResourceFailsToCompile(String schema) {
    assertThatThrownBy(() -> CompiledJsonSchema.compile(json(schema)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aRefToTheIdOfAnotherCompiledSchemaFailsToCompile() {
    CompiledJsonSchema.compile(
        json("{\"$id\": \"https://example.com/other\", \"type\": \"string\"}"));

    assertThatThrownBy(() ->
            CompiledJsonSchema.compile(
                json("{\"properties\": {\"a\": {\"$ref\": \"https://example.com/other\"}}}")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static final String SHARED_ID_A =
      "{\"$id\": \"https://example.com/shared\", \"type\": \"object\", \"properties\": {\"a\": {\"type\": \"string\"}}, \"required\": [\"a\"]}";

  private static final String SHARED_ID_B =
      "{\"$id\": \"https://example.com/shared\", \"type\": \"object\", \"properties\": {\"b\": {\"type\": \"integer\"}}, \"required\": [\"b\"]}";

  private static void assertJudgesOnlyByA(CompiledJsonSchema compiled) {
    assertThat(compiled.problems(Map.of("a", "text"))).isEmpty();
    assertThat(compiled.problems(Map.of("b", 1)))
        .containsExactly("required property 'a' not found");
    assertThat(compiled.problems(Map.of("a", 1)))
        .containsExactly("a: integer found, string expected");
  }

  private static void assertJudgesOnlyByB(CompiledJsonSchema compiled) {
    assertThat(compiled.problems(Map.of("b", 1))).isEmpty();
    assertThat(compiled.problems(Map.of("a", "text")))
        .containsExactly("required property 'b' not found");
    assertThat(compiled.problems(Map.of("b", "x")))
        .containsExactly("b: string found, integer expected");
  }

  @Test
  void twoSchemasWithTheSameIdJudgeOnlyByTheirOwnContentInEitherOrder() {
    final var firstA = CompiledJsonSchema.compile(json(SHARED_ID_A));
    final var thenB = CompiledJsonSchema.compile(json(SHARED_ID_B));
    final var firstB = CompiledJsonSchema.compile(json(SHARED_ID_B));
    final var thenA = CompiledJsonSchema.compile(json(SHARED_ID_A));

    assertJudgesOnlyByA(firstA);
    assertJudgesOnlyByB(thenB);
    assertJudgesOnlyByB(firstB);
    assertJudgesOnlyByA(thenA);
  }

  @Test
  void aSchemaThatRefersToItselfWithoutEndCompilesButFailsTheCheckWithoutAStackOverflow() {
    final var compiled =
        CompiledJsonSchema.compile(json("{\"type\": \"object\", \"$ref\": \"#\"}"));

    assertThatThrownBy(() -> compiled.problems(Map.of("a", 1)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(
            "the check does not finish, such as for a schema that refers to itself without end");
  }

  @Test
  void aRecursiveSchemaThatDescendsThroughTheArgumentsStillWorks() {
    final var compiled =
        CompiledJsonSchema.compile(
            json(
                """
                {"type": "object", "properties": {"child": {"$ref": "#"}, "n": {"type": "integer"}}}
                """));

    assertThat(compiled.problems(Map.of("child", Map.of("child", Map.of("n", "x")))))
        .containsExactly("child.child.n: string found, integer expected");
  }

  @Test
  void threadsThatCompileAndCheckConcurrentlyEachJudgeByTheirOwnSchema() throws Exception {
    final var threads = 16;
    final var executor = Executors.newFixedThreadPool(threads);
    try {
      final var results =
          IntStream.range(0, threads)
              .mapToObj(i ->
                  executor.submit(() -> {
                    for (var run = 0; run < 200; run++) {
                      final var useA = (i + run) % 2 == 0;
                      final var compiled =
                          CompiledJsonSchema.compile(json(useA ? SHARED_ID_A : SHARED_ID_B));
                      if (useA) {
                        assertJudgesOnlyByA(compiled);
                      } else {
                        assertJudgesOnlyByB(compiled);
                      }
                    }
                    return null;
                  }))
              .toList();

      for (final var result : results) {
        result.get(30, TimeUnit.SECONDS);
      }
    } finally {
      executor.shutdownNow();
    }
  }

  @Test
  void aSchemaRecompiledWithTheSameIdAndChangedContentUsesTheNewContent() {
    final var before = CompiledJsonSchema.compile(json(SHARED_ID_A));
    final var after = CompiledJsonSchema.compile(json(SHARED_ID_B));

    assertJudgesOnlyByA(before);
    assertJudgesOnlyByB(after);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{\"$ref\": \"https://example.com/shared\"}",
        "{\"$id\": \"https://example.com/second\", \"$ref\": \"https://example.com/shared\"}",
        "{\"properties\": {\"x\": {\"$ref\": \"https://example.com/shared\"}}}",
        "{\"$id\": \"https://example.com/second\", \"$ref\": \"shared\"}",
        "{\"$id\": \"https://example.com/other/second\", \"$ref\": \"../shared\"}",
        "{\"$id\": \"https://example.com/second\", \"properties\": {\"x\": {\"$ref\": \"shared\"}}}"
      })
  void aRefToTheIdOfAnotherToolSchemaNeverResolvesToItsContent(String second) {
    CompiledJsonSchema.compile(json(SHARED_ID_A));

    assertThatThrownBy(() -> CompiledJsonSchema.compile(json(second)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"shared", "./shared"})
  void aRelativeIdWithoutALeadingSlashFailsToCompile(String id) {
    assertThatThrownBy(() -> CompiledJsonSchema.compile(json(schemaWithId(id))))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"/shared", "urn:example:shared", "shared-schema"})
  void aRefToTheNonAbsoluteIdOfAnotherToolSchemaNeverResolvesToItsContent(String id) {
    assertThat(catchThrowable(() -> CompiledJsonSchema.compile(json(schemaWithId(id)))))
        .satisfiesAnyOf(
            thrown -> assertThat(thrown).isNull(),
            thrown -> assertThat(thrown).isInstanceOf(IllegalArgumentException.class));

    assertThatThrownBy(() ->
            CompiledJsonSchema.compile(
                json("{\"properties\": {\"x\": {\"$ref\": \"" + id + "\"}}}")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() ->
            CompiledJsonSchema.compile(json("{\"$id\": \"/second\", \"$ref\": \"" + id + "\"}")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aLocalRefAgainstARelativeIdResolvesToTheOwnDocument() {
    CompiledJsonSchema.compile(
        json(
            "{\"$id\": \"/shared\", \"$defs\": {\"x\": {\"type\": \"string\"}}, \"properties\": {\"a\": {\"$ref\": \"#/$defs/x\"}}}"));
    final var other =
        CompiledJsonSchema.compile(
            json(
                "{\"$id\": \"/shared\", \"$defs\": {\"x\": {\"type\": \"integer\"}}, \"properties\": {\"a\": {\"$ref\": \"#/$defs/x\"}}}"));

    assertThat(other.problems(Map.of("a", 1))).isEmpty();
    assertThat(other.problems(Map.of("a", "text")))
        .containsExactly("a: string found, integer expected");
  }

  private static String schemaWithId(String id) {
    return "{\"$id\": \""
        + id
        + "\", \"type\": \"object\", \"properties\": {\"a\": {\"type\": \"string\"}}, \"required\": [\"a\"]}";
  }

  @Test
  void aRefToItsOwnIdResolvesToItsOwnContentWhateverTheOtherSchemaSays() {
    CompiledJsonSchema.compile(json(SHARED_ID_A));
    final var own =
        CompiledJsonSchema.compile(
            json(
                "{\"$id\": \"https://example.com/shared\", \"properties\": {\"b\": {\"$ref\": \"#/$defs/n\"}, \"c\": {\"$ref\": \"https://example.com/shared#/$defs/n\"}}, \"$defs\": {\"n\": {\"type\": \"integer\"}}, \"required\": [\"b\"]}"));

    assertThat(own.problems(Map.of("b", 1, "c", 2))).isEmpty();
    assertThat(own.problems(Map.of("b", 1, "c", "x")))
        .containsExactly("c: string found, integer expected");
    assertThat(own.problems(Map.of("a", "text")))
        .containsExactly("required property 'b' not found");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{\"properties\": {\"a\": {\"properties\": {\"b\": {\"pattern\": \"([\"}}}}}",
        "{\"properties\": {\"a\": {\"$ref\": \"#/$defs/missing\"}}}"
      })
  void aMalformedSchemaFailsToCompile(String schema) {
    assertThatThrownBy(() -> CompiledJsonSchema.compile(json(schema)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining("null");
  }

  static Stream<Arguments> integerSchemasAndValues() {
    final var draft04 = "\"$schema\": \"http://json-schema.org/draft-04/schema#\", ";
    final var schemas =
        List.of(
            "{\"properties\": {\"count\": {\"type\": \"integer\"}}}",
            "{\"properties\": {\"count\": {\"type\": [\"integer\", \"null\"]}}}",
            "{\"properties\": {\"count\": {\"enum\": [5]}}}",
            "{" + draft04 + "\"properties\": {\"count\": {\"type\": \"integer\"}}}");
    final List<Object> values = List.of(5.0d, new BigDecimal("5.0"), new BigDecimal("5"), 5L);
    return schemas.stream()
        .flatMap(schema -> values.stream().map(value -> Arguments.of(schema, value)));
  }

  @ParameterizedTest
  @MethodSource("integerSchemasAndValues")
  void aZeroFractionNumberPassesAnIntegerCheck(String schema, Object value) {
    assertThat(CompiledJsonSchema.compile(json(schema)).problems(Map.of("count", value))).isEmpty();
  }

  @Test
  void aNumberWithAFractionFailsAnIntegerCheck() {
    final var compiled =
        CompiledJsonSchema.compile(json("{\"properties\": {\"count\": {\"type\": \"integer\"}}}"));

    assertThat(compiled.problems(Map.of("count", 5.5d)))
        .containsExactly("count: number found, integer expected");
    assertThat(compiled.problems(Map.of("count", new BigDecimal("5.5"))))
        .containsExactly("count: number found, integer expected");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{\"$schema\": \"http://json-schema.org/draft-07/schema#\", \"properties\": {\"a\": {\"$ref\": \"#/definitions/x\"}}, \"definitions\": {\"x\": {\"type\": \"string\"}}}",
        "{\"properties\": {\"a\": {\"$ref\": \"#/$defs/x\"}}, \"$defs\": {\"x\": {\"type\": \"string\"}}}",
        "{\"properties\": {\"a\": {\"$ref\": \"#\"}}, \"type\": [\"object\", \"string\"]}",
        "{\"$id\": \"https://example.com/tool\", \"properties\": {\"a\": {\"$ref\": \"#/$defs/x\"}}, \"$defs\": {\"x\": {\"type\": \"string\"}}}",
        "{\"$id\": \"https://example.com/tool\", \"properties\": {\"a\": {\"$ref\": \"https://example.com/tool#/$defs/x\"}}, \"$defs\": {\"x\": {\"type\": \"string\"}}}"
      })
  void aDraft07SchemaAndALocalRefCompileAndValidate(String schema) {
    final var compiled = CompiledJsonSchema.compile(json(schema));

    assertThat(compiled.problems(Map.of("a", "text"))).isEmpty();
    assertThat(compiled.problems(Map.of("a", 5))).hasSize(1);
  }

  @Test
  void formatIsNotCheckedForAnyDialect() {
    final var draft07 =
        CompiledJsonSchema.compile(
            json(
                "{\"$schema\": \"http://json-schema.org/draft-07/schema#\", \"properties\": {\"a\": {\"type\": \"string\", \"format\": \"uri\"}}}"));
    final var draft2020 =
        CompiledJsonSchema.compile(
            json("{\"properties\": {\"a\": {\"type\": \"string\", \"format\": \"uri\"}}}"));

    assertThat(draft07.problems(Map.of("a", "not a uri"))).isEmpty();
    assertThat(draft2020.problems(Map.of("a", "not a uri"))).isEmpty();
  }

  @Test
  void aTypeProblemNamesTheFoundAndTheExpectedType() {
    final var compiled =
        CompiledJsonSchema.compile(
            json(
                "{\"properties\": {\"tags\": {\"type\": \"array\"}, \"id\": {\"type\": [\"integer\", \"null\"]}, \"name\": {\"type\": \"string\", \"minLength\": 3}}}"));

    assertThat(compiled.problems(Map.of("tags", "a, b")))
        .containsExactly("tags: string found, array expected");
    assertThat(compiled.problems(Map.of("id", "7")))
        .containsExactly("id: string found, [integer, null] expected");
    assertThat(compiled.problems(Map.of("name", "ab")))
        .containsExactly("name: must be at least 3 characters long");
  }

  @Test
  void problemsAreInEnglishWhateverTheDefaultLocale() {
    final var compiled =
        CompiledJsonSchema.compile(
            json("{\"properties\": {\"name\": {\"type\": \"string\", \"minLength\": 3}}}"));
    final var previous = Locale.getDefault();
    Locale.setDefault(Locale.GERMAN);
    try {
      assertThat(compiled.problems(Map.of("name", "ab")))
          .containsExactly("name: must be at least 3 characters long");
    } finally {
      Locale.setDefault(previous);
    }
  }

  @Test
  void eachInvalidPathGetsOneProblem() {
    final var compiled =
        CompiledJsonSchema.compile(
            json(
                """
                {
                  "type": "object",
                  "required": ["a", "b"],
                  "properties": {
                    "v": {"anyOf": [{"type": "string"}, {"type": "integer"}]},
                    "report": {
                      "type": "object",
                      "properties": {"files": {"type": "array", "items": {"type": "string"}}},
                      "additionalProperties": false
                    }
                  }
                }
                """));

    assertThat(compiled.problems(Map.of()))
        .containsExactly("required property 'a' not found; required property 'b' not found");
    assertThat(compiled.problems(Map.of("a", 1, "b", 2, "v", true)))
        .containsExactly("v: boolean found, string expected; boolean found, integer expected");
    assertThat(
            compiled.problems(
                Map.of("a", 1, "b", 2, "report", Map.of("files", List.of("x", 3), "extra", 1))))
        .containsExactlyInAnyOrder(
            "report: property 'extra' is not defined in the schema and the schema does not allow additional properties",
            "report.files[1]: integer found, string expected");
  }

  @Test
  void aProblemNeverContainsTheArgumentValue() {
    final var compiled =
        CompiledJsonSchema.compile(
            json(
                """
                {
                  "type": "object",
                  "properties": {
                    "e": {"enum": ["a", "b"]},
                    "p": {"type": "string", "pattern": "^[a-z]+$"},
                    "m": {"type": "number", "minimum": 100},
                    "c": {"const": "fixed"},
                    "l": {"type": "string", "maxLength": 3},
                    "o": {"oneOf": [{"type": "integer"}, {"type": "boolean"}]},
                    "n": {"not": {"type": "string"}},
                    "u": {"type": "array", "uniqueItems": true}
                  },
                  "additionalProperties": false
                }
                """));
    final var secret = "SECRET-42";

    final var problems =
        compiled.problems(
            Map.of(
                "e", secret,
                "p", secret,
                "m", 42,
                "c", secret,
                "l", secret,
                "o", secret,
                "n", secret,
                "u", List.of(secret, secret),
                "x", secret));

    assertThat(problems).hasSize(9);
    assertThat(problems).allSatisfy(problem -> assertThat(problem).doesNotContain(secret, "42"));
  }

  @Test
  void theRootPathIsEmpty() {
    final var compiled =
        CompiledJsonSchema.compile(json("{\"type\": \"object\", \"minProperties\": 1}"));

    assertThat(compiled.problems(Map.of())).containsExactly("must have at least 1 properties");
  }

  @Test
  void aNullThatTheSchemaRejectsIsIgnoredAndTheArgumentsStayAsTheyAre() {
    final var compiled =
        CompiledJsonSchema.compile(
            json(
                """
                {
                  "properties": {
                    "color": {"type": "string"},
                    "level": {"type": ["integer", "null"]},
                    "items": {"type": "array", "items": {"properties": {"weight": {"type": "number"}}}}
                  },
                  "required": ["level"]
                }
                """));
    final var item = new HashMap<String, Object>();
    item.put("weight", null);
    final var arguments = new HashMap<String, Object>();
    arguments.put("color", null);
    arguments.put("level", null);
    arguments.put("items", List.of(item));

    assertThat(compiled.problems(arguments)).isEmpty();
    assertThat(arguments).containsEntry("color", null).containsEntry("level", null);
    assertThat(item).containsEntry("weight", null);
  }

  @Test
  void aNullIsStillAProblemWhenItIsTheOnlyValueOfARequiredParameter() {
    final var compiled =
        CompiledJsonSchema.compile(
            json("{\"properties\": {\"tags\": {\"type\": \"array\"}}, \"required\": [\"tags\"]}"));
    final var arguments = new HashMap<String, Object>();
    arguments.put("tags", null);

    assertThat(compiled.problems(arguments)).containsExactly("required property 'tags' not found");
  }

  @Test
  void aNullThatTheSchemaRejectsAddsNoProblemToAnotherProblem() {
    final var compiled =
        CompiledJsonSchema.compile(
            json(
                "{\"properties\": {\"tags\": {\"type\": \"array\"}, \"color\": {\"type\": \"string\"}}}"));
    final var arguments = new HashMap<String, Object>();
    arguments.put("tags", "a, b");
    arguments.put("color", null);

    assertThat(compiled.problems(arguments)).containsExactly("tags: string found, array expected");
  }

  @Test
  void aNullForAPropertyThatAdditionalPropertiesForbidsIsStillAProblem() {
    final var compiled =
        CompiledJsonSchema.compile(
            json(
                "{\"type\": \"object\", \"additionalProperties\": false, \"allOf\": [{\"properties\": {\"extra\": {\"type\": \"string\"}}}]}"));
    final var arguments = new HashMap<String, Object>();
    arguments.put("extra", null);

    assertThat(compiled.problems(arguments))
        .containsExactlyInAnyOrder(
            "property 'extra' is not defined in the schema and the schema does not allow additional properties",
            "extra: null found, string expected");
  }

  @Test
  void aNullForAPropertyWhoseNamePropertyNamesForbidsIsStillAProblem() {
    final var compiled =
        CompiledJsonSchema.compile(
            json(
                "{\"properties\": {\"bad-key\": {\"type\": \"string\"}, \"good\": {\"type\": \"string\"}}, \"propertyNames\": {\"pattern\": \"^[a-z]+$\"}}"));
    final var arguments = new HashMap<String, Object>();
    arguments.put("bad-key", null);
    arguments.put("good", null);

    assertThat(compiled.problems(arguments))
        .containsExactlyInAnyOrder(
            "bad-key: null found, string expected",
            "property 'bad-key' name is not valid: does not match the regex pattern ^[a-z]+$");
  }

  @Test
  void aNullForAPropertyWhoseSchemaIsFalseIsStillAProblem() {
    final var compiled =
        CompiledJsonSchema.compile(
            json(
                "{\"type\": \"object\", \"properties\": {\"forbidden\": false, \"optional\": {\"type\": \"string\"}}}"));
    final var arguments = new HashMap<String, Object>();
    arguments.put("forbidden", null);
    arguments.put("optional", null);

    assertThat(compiled.problems(arguments)).hasSize(1).allMatch(p -> p.startsWith("forbidden"));
  }

  @Test
  void aNullForAPropertyWhoseSchemaIsFalseIsStillAProblemWhenAnotherRuleAlsoRejectsIt() {
    final var compiled =
        CompiledJsonSchema.compile(
            json(
                "{\"properties\": {\"f\": false}, \"allOf\": [{\"properties\": {\"f\": {\"type\": \"string\"}}}]}"));
    final var arguments = new HashMap<String, Object>();
    arguments.put("f", null);

    assertThat(compiled.problems(arguments)).isNotEmpty().allMatch(p -> p.startsWith("f"));
  }

  @Test
  void aNullForAPropertyThatPatternPropertiesForbidsIsStillAProblemWhenAnotherRuleAlsoRejectsIt() {
    final var compiled =
        CompiledJsonSchema.compile(
            json(
                "{\"properties\": {\"f\": {\"type\": \"string\"}}, \"patternProperties\": {\"^f$\": false}}"));
    final var arguments = new HashMap<String, Object>();
    arguments.put("f", null);

    assertThat(compiled.problems(arguments)).isNotEmpty().allMatch(p -> p.startsWith("f"));
  }

  @Test
  void aNullThatOnlyAFalseAnyOfAlternativeForbidsIsStillAProblem() {
    final var compiled =
        CompiledJsonSchema.compile(
            json(
                "{\"anyOf\": [{\"properties\": {\"f\": false}}, {\"properties\": {\"f\": {\"type\": \"string\"}}}]}"));
    final var arguments = new HashMap<String, Object>();
    arguments.put("f", null);

    assertThat(compiled.problems(arguments)).isNotEmpty();
  }

  @Test
  void documentedLimitANullThatUnevaluatedPropertiesForbidsIsOmitted() {
    final var compiled =
        CompiledJsonSchema.compile(
            json(
                "{\"allOf\": [{\"properties\": {\"declared\": {\"type\": \"string\"}}}, {\"unevaluatedProperties\": false}]}"));
    final var arguments = new HashMap<String, Object>();
    arguments.put("declared", null);

    assertThat(compiled.problems(arguments)).isEmpty();
  }

  @Test
  void documentedLimitANullThatOnlyAnAnyOfAlternativeAllowsIsOmitted() {
    final var compiled =
        CompiledJsonSchema.compile(
            json(
                """
                {
                  "type": "object",
                  "required": ["level"],
                  "anyOf": [
                    {"properties": {"level": {"type": "integer"}}},
                    {"properties": {"level": {"type": ["integer", "null"]}, "color": {"type": "string"}}}
                  ]
                }
                """));
    final var arguments = new HashMap<String, Object>();
    arguments.put("level", null);
    arguments.put("color", null);

    assertThat(compiled.problems(arguments)).containsExactly("required property 'level' not found");
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> json(String json) {
    return MAPPER.readValue(json, Map.class);
  }
}
