/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.common.jsonschema;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SchemaRegistryConfig;
import com.networknt.schema.SpecificationVersion;
import com.networknt.schema.path.NodePath;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.json.JsonMapper;

/**
 * A JSON Schema compiled for checking tool call arguments. The default dialect is 2020-12. A schema
 * never loads a resource, so a {@code $ref} outside the document, or a {@code $schema} that is not
 * a known draft, does not compile. A number with a zero fraction counts as an integer, and {@code
 * format} is not checked. Problem messages are in English.
 */
public final class CompiledJsonSchema {

  private static final Set<String> KEYWORDS_AT_THE_PARENT_PATH =
      Set.of("required", "dependentRequired", "additionalProperties", "unevaluatedProperties");

  private static final JsonMapper MAPPER = JsonMapper.builder().build();

  private static final SchemaRegistry REGISTRY =
      SchemaRegistry.withDefaultDialect(
          SpecificationVersion.DRAFT_2020_12,
          builder ->
              builder
                  .schemaRegistryConfig(
                      SchemaRegistryConfig.builder()
                          .losslessNarrowing(true)
                          .formatAssertionsEnabled(false)
                          .locale(Locale.ENGLISH)
                          .build())
                  .schemaLoader(loader -> loader.block(iri -> true)));

  private final Schema schema;

  private CompiledJsonSchema(Schema schema) {
    this.schema = schema;
  }

  /**
   * Compiles the schema, including every nested schema and {@code $ref}.
   *
   * @throws IllegalArgumentException when the schema does not compile, for example for a {@code
   *     $ref} to a missing definition or to a resource outside the document, or a {@code pattern}
   *     that is not a valid regular expression. The message names the schema error.
   */
  public static CompiledJsonSchema compile(Map<String, Object> schema) {
    try {
      final var compiled = REGISTRY.getSchema(MAPPER.valueToTree(schema));
      compiled.initializeValidators();
      return new CompiledJsonSchema(compiled);
    } catch (RuntimeException e) {
      throw new IllegalArgumentException(e.getMessage(), e);
    }
  }

  /**
   * Checks the arguments against the schema.
   *
   * @return one problem per path, in the order that the validator finds them, or an empty list when
   *     the arguments are valid. A path looks like {@code a.b[1]}, and the root path is the empty
   *     string. A problem never contains an argument value.
   */
  public List<Problem> problems(Map<String, Object> arguments) {
    final var messagesByPath = new LinkedHashMap<String, List<String>>();
    for (final Error error : schema.validate(MAPPER.valueToTree(arguments))) {
      messagesByPath
          .computeIfAbsent(pathOf(error), path -> new ArrayList<>())
          .add(messageOf(error));
    }
    return messagesByPath.entrySet().stream()
        .map(entry -> new Problem(entry.getKey(), String.join("; ", entry.getValue())))
        .toList();
  }

  private static String pathOf(Error error) {
    final var path = new StringBuilder();
    final NodePath location = error.getInstanceLocation();
    for (int i = 0; i < location.getNameCount(); i++) {
      final var element = location.getElement(i);
      if (element instanceof Integer index) {
        path.append('[').append(index).append(']');
      } else {
        appendProperty(path, element.toString());
      }
    }
    if (KEYWORDS_AT_THE_PARENT_PATH.contains(error.getKeyword()) && error.getProperty() != null) {
      appendProperty(path, error.getProperty());
    }
    return path.toString();
  }

  private static void appendProperty(StringBuilder path, String property) {
    if (!path.isEmpty()) {
      path.append('.');
    }
    path.append(property);
  }

  private static String messageOf(Error error) {
    final var arguments = error.getArguments();
    if ("type".equals(error.getKeyword()) && arguments != null && arguments.length == 2) {
      return "expected " + arguments[1] + ", got " + arguments[0];
    }
    return error.getMessage();
  }

  /**
   * A problem of the arguments.
   *
   * @param path the path of the argument, for example {@code a.b[1]}, or an empty string for the
   *     arguments object
   * @param message what is wrong at the path
   */
  public record Problem(String path, String message) {}
}
