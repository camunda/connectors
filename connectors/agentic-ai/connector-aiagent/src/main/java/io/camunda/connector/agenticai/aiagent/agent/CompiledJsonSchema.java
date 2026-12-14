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
import com.networknt.schema.keyword.KeywordType;
import com.networknt.schema.path.PathType;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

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
                          .pathType(PathType.JSON_POINTER)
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
      final var message =
          e.getCause() instanceof PatternSyntaxException pattern
              ? "the pattern '%s' is not valid: %s"
                  .formatted(pattern.getPattern(), pattern.getDescription())
              : e.getMessage();
      throw new IllegalArgumentException(message, e);
    }
  }

  /**
   * Checks the arguments against the schema. When the check finds problems, it runs again without
   * the {@code null} object entries that it reported, and the problems of this second run count. So
   * a {@code null} for an optional parameter is no problem, a {@code null} that the schema allows
   * stays, and a {@code null} for a required parameter that does not allow it is a missing required
   * property, unless the schema forbids the property. A {@code null} stays, so it remains a
   * problem, when the schema forbids its property: the check reports the property by name on the
   * object, as {@code additionalProperties} or {@code propertyNames} do, or the schema of the
   * property is {@code false} in any rule, also in an alternative or next to a rule that rejects
   * the {@code null} by its type. {@code unevaluatedProperties} also reports the declared
   * properties whose own check fails, so it does not count, and neither does a prohibition that the
   * check does not report by name, such as {@code not}. The omission does not look into the
   * alternatives of {@code anyOf}, {@code oneOf} or {@code allOf}: it also removes a {@code null}
   * that only a failing alternative reports by another rule than a {@code false} schema, so a
   * {@code null} that another alternative allows for a required parameter is a missing required
   * property. The arguments do not change.
   *
   * @throws IllegalArgumentException when the check does not finish, such as for a schema that
   *     refers to itself without descending into the arguments, like {@code {"$ref": "#"}}: it
   *     compiles, but the check recurses without end
   * @return the problems as texts, one per path in the order that the validator finds them, such as
   *     {@code report.files[1]: integer found, string expected}, or an empty list when the
   *     arguments are valid. The text of a problem of the arguments object has no path. A missing
   *     required property is a problem of the object that lacks it. A problem never contains an
   *     argument value.
   */
  List<String> problems(Map<String, Object> arguments) {
    final var tree = MAPPER.valueToTree(arguments);
    List<Error> errors;
    try {
      errors = schema.validate(tree);
      if (removeInvalidNullEntries(tree, errors)) {
        errors = schema.validate(tree);
      }
    } catch (StackOverflowError e) {
      throw new IllegalArgumentException(
          "the check does not finish, such as for a schema that refers to itself without end", e);
    }
    return errors.stream()
        .collect(
            Collectors.groupingBy(
                CompiledJsonSchema::path,
                LinkedHashMap::new,
                Collectors.mapping(Error::getMessage, Collectors.joining("; "))))
        .entrySet()
        .stream()
        .map(entry ->
            entry.getKey().isEmpty() ? entry.getValue() : entry.getKey() + ": " + entry.getValue())
        .toList();
  }

  private static boolean removeInvalidNullEntries(JsonNode arguments, List<Error> errors) {
    var removed = false;
    for (final var error : errors) {
      final var location = error.getInstanceLocation();
      if (error.getInstanceNode().isNull()
          && arguments.at(location.getParent().toString()) instanceof ObjectNode object
          && !isForbiddenProperty(error, errors)) {
        removed |= object.remove(location.getName(location.getNameCount() - 1)) != null;
      }
    }
    return removed;
  }

  private static boolean isForbiddenProperty(Error error, List<Error> errors) {
    final var location = error.getInstanceLocation();
    final var name = location.getName(location.getNameCount() - 1);
    return errors.stream()
        .anyMatch(other ->
            (KeywordType.FALSE.getValue().equals(other.getKeyword())
                    && location.equals(other.getInstanceLocation()))
                || (!KeywordType.UNEVALUATED_PROPERTIES.getValue().equals(other.getKeyword())
                    && location.getParent().equals(other.getInstanceLocation())
                    && name.equals(other.getProperty())));
  }

  /** The path of the problem, such as {@code report.files[1]}, empty for the arguments object. */
  private static String path(Error error) {
    final var location = error.getInstanceLocation();
    final var path = new StringBuilder();
    for (int i = 0; i < location.getNameCount(); i++) {
      if (location.getElement(i) instanceof Integer index) {
        path.append('[').append(index).append(']');
      } else {
        path.append(path.isEmpty() ? "" : ".").append(location.getName(i));
      }
    }
    return path.toString();
  }
}
