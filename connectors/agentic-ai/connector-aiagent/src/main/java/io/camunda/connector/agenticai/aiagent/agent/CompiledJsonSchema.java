/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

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
import tools.jackson.databind.json.JsonMapper;

/**
 * A JSON Schema compiled for checking tool call arguments. The default dialect is 2020-12. A schema
 * never loads a resource, so a {@code $ref} outside the document, or a {@code $schema} that is not
 * a known draft, does not compile. A number with a zero fraction counts as an integer, and {@code
 * format} is not checked. Problem messages are in English.
 */
final class CompiledJsonSchema {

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
  static CompiledJsonSchema compile(Map<String, Object> schema) {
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
   *     the arguments are valid. A missing required property is a problem of the object that lacks
   *     it. A problem never contains an argument value.
   */
  List<Problem> problems(Map<String, Object> arguments) {
    final var messagesByPath = new LinkedHashMap<List<Object>, List<String>>();
    for (final Error error : schema.validate(MAPPER.valueToTree(arguments))) {
      messagesByPath
          .computeIfAbsent(pathOf(error), path -> new ArrayList<>())
          .add(error.getMessage());
    }
    return messagesByPath.entrySet().stream()
        .map(entry -> new Problem(entry.getKey(), String.join("; ", entry.getValue())))
        .toList();
  }

  private static List<Object> pathOf(Error error) {
    final var path = new ArrayList<>();
    final NodePath location = error.getInstanceLocation();
    for (int i = 0; i < location.getNameCount(); i++) {
      path.add(location.getElement(i));
    }
    return List.copyOf(path);
  }

  /**
   * A problem of the arguments.
   *
   * @param path the property names and array indexes from the arguments object to the value, empty
   *     for the arguments object
   * @param message what is wrong at the path
   */
  record Problem(List<Object> path, String message) {

    /** The problem as text, such as {@code report.files[1]: integer found, string expected}. */
    String text() {
      if (path.isEmpty()) {
        return message;
      }
      final var text = new StringBuilder();
      for (final var element : path) {
        if (element instanceof Integer index) {
          text.append('[').append(index).append(']');
        } else {
          text.append(text.isEmpty() ? "" : ".").append(element);
        }
      }
      return text.append(": ").append(message).toString();
    }
  }
}
