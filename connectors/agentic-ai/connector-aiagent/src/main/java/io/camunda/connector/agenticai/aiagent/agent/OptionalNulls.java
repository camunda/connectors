/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.PROPERTY_ADDITIONAL_PROPERTIES;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.PROPERTY_ANYOF;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.PROPERTY_ITEMS;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.PROPERTY_PROPERTIES;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.PROPERTY_REF;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.PROPERTY_REQUIRED;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.PROPERTY_TYPE;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.TYPE_OBJECT;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.jspecify.annotations.Nullable;

/**
 * The rule that an explicit {@code null} for an optional object property counts as absent. A
 * property is required when the object schema lists it in {@code required}, when a member of {@code
 * allOf} requires it, or when every branch of {@code anyOf}, {@code oneOf} or {@code then} and
 * {@code else} that can match an object requires it; a branch whose own {@code type} excludes
 * {@code object} does not count. The rule follows the arguments through {@code properties}, {@code
 * patternProperties}, {@code additionalProperties}, {@code items}, {@code prefixItems}, a local
 * {@code $ref} (a JSON pointer or a {@code $anchor}), {@code allOf}, {@code anyOf}, {@code oneOf},
 * {@code then} and {@code else}, at any depth. A {@code null} for a required property stays, so a
 * nullable type accepts it. Below a {@code $ref} that the rule cannot resolve, every {@code null}
 * stays.
 *
 * <p>The rule is a best effort. Admission validates the copy that the rule returns, and when that
 * copy fails, validates the arguments with every {@code null} kept. A schema that this rule reads
 * wrongly still admits a valid call in most cases. A call is rejected when both copies fail: it
 * holds a {@code null} for an optional property whose schema does not accept {@code null}, and the
 * rule either keeps that {@code null}, or drops another {@code null} that the branch that applies
 * requires.
 */
final class OptionalNulls {

  private static final String ALL_OF = "allOf";
  private static final String ONE_OF = "oneOf";
  private static final String IF = "if";
  private static final String THEN = "then";
  private static final String ELSE = "else";
  private static final String PATTERN_PROPERTIES = "patternProperties";
  private static final String PREFIX_ITEMS = "prefixItems";
  private static final String ANCHOR = "$anchor";

  private final Map<String, Object> root;

  private OptionalNulls(Map<String, Object> root) {
    this.root = root;
  }

  /** The schemas that apply to a value, and whether one of their {@code $ref} is unresolved. */
  private static final class Scope {
    private final List<Map<String, Object>> schemas = new ArrayList<>();
    private boolean opaque;
  }

  /**
   * Returns a copy of the arguments without the optional properties that are {@code null}. The
   * arguments do not change.
   *
   * @param arguments the arguments of a tool call
   * @param inputSchema the input schema of the tool
   */
  static Map<String, Object> removedFrom(
      Map<String, Object> arguments, Map<String, Object> inputSchema) {
    final var schemas = List.of(inputSchema);
    final var pruned = new OptionalNulls(inputSchema).prune(arguments, schemas);
    return pruned instanceof Map<?, ?> map ? cast(map) : arguments;
  }

  private @Nullable Object prune(@Nullable Object value, List<Map<String, Object>> schemas) {
    final var scope = scopeOf(schemas);
    if (scope.opaque) {
      return value;
    }
    if (value instanceof Map<?, ?> object) {
      return pruneObject(object, schemas, scope);
    }
    if (value instanceof List<?> list) {
      final var copy = new ArrayList<@Nullable Object>(list.size());
      for (int index = 0; index < list.size(); index++) {
        copy.add(prune(list.get(index), itemSchemas(scope, index)));
      }
      return copy;
    }
    return value;
  }

  private Map<String, Object> pruneObject(
      Map<?, ?> object, List<Map<String, Object>> schemas, Scope scope) {
    final var required = new LinkedHashSet<String>();
    for (final var schema : schemas) {
      required.addAll(requiredOf(schema, identitySet()));
    }
    final var copy = new LinkedHashMap<String, Object>();
    object.forEach((key, value) -> {
      final var name = String.valueOf(key);
      if (value == null && !required.contains(name)) {
        return;
      }
      copy.put(name, prune(value, propertySchemas(scope, name)));
    });
    return copy;
  }

  private static List<Map<String, Object>> propertySchemas(Scope scope, String name) {
    final var result = new ArrayList<Map<String, Object>>();
    for (final var node : scope.schemas) {
      var matched = false;
      if (node.get(PROPERTY_PROPERTIES) instanceof Map<?, ?> properties
          && properties.containsKey(name)) {
        matched = true;
        if (properties.get(name) instanceof Map<?, ?> property) {
          result.add(cast(property));
        }
      }
      if (node.get(PATTERN_PROPERTIES) instanceof Map<?, ?> patterns) {
        for (final var entry : patterns.entrySet()) {
          if (matches(String.valueOf(entry.getKey()), name)) {
            matched = true;
            if (entry.getValue() instanceof Map<?, ?> property) {
              result.add(cast(property));
            }
          }
        }
      }
      if (!matched && node.get(PROPERTY_ADDITIONAL_PROPERTIES) instanceof Map<?, ?> additional) {
        result.add(cast(additional));
      }
    }
    return result;
  }

  private static boolean matches(String pattern, String name) {
    try {
      return Pattern.compile(pattern).matcher(name).find();
    } catch (PatternSyntaxException e) {
      return false;
    }
  }

  private static List<Map<String, Object>> itemSchemas(Scope scope, int index) {
    final var result = new ArrayList<Map<String, Object>>();
    for (final var node : scope.schemas) {
      final var prefix = node.get(PREFIX_ITEMS) instanceof List<?> list ? list : List.of();
      final var schema = index < prefix.size() ? prefix.get(index) : node.get(PROPERTY_ITEMS);
      if (schema instanceof Map<?, ?> map) {
        result.add(cast(map));
      }
    }
    return result;
  }

  private Scope scopeOf(List<Map<String, Object>> schemas) {
    final var scope = new Scope();
    final var visited = identitySet();
    schemas.forEach(schema -> collect(schema, visited, scope));
    return scope;
  }

  private void collect(Map<String, Object> schema, Set<Object> visited, Scope scope) {
    if (!visited.add(schema)) {
      return;
    }
    scope.schemas.add(schema);
    if (schema.get(PROPERTY_REF) instanceof String) {
      target(schema)
          .ifPresentOrElse(target -> collect(target, visited, scope), () -> scope.opaque = true);
    }
    members(schema, ALL_OF).forEach(member -> collect(member, visited, scope));
    alternatives(schema).forEach(branches -> branches.forEach(b -> collect(b, visited, scope)));
  }

  private Set<String> requiredOf(Map<String, Object> schema, Set<Object> visited) {
    if (!visited.add(schema)) {
      return Set.of();
    }
    final var required = new LinkedHashSet<String>();
    if (schema.get(PROPERTY_REQUIRED) instanceof List<?> names) {
      names.forEach(name -> required.add(String.valueOf(name)));
    }
    target(schema).ifPresent(target -> required.addAll(requiredOf(target, visited)));
    members(schema, ALL_OF).forEach(member -> required.addAll(requiredOf(member, visited)));
    for (final var all : alternatives(schema)) {
      final var branches = all.stream().filter(OptionalNulls::allowsObject).toList();
      if (branches.isEmpty()) {
        continue;
      }
      final var inEveryBranch =
          new LinkedHashSet<>(requiredOf(branches.getFirst(), copyOf(visited)));
      branches.forEach(branch -> inEveryBranch.retainAll(requiredOf(branch, copyOf(visited))));
      required.addAll(inEveryBranch);
    }
    return required;
  }

  /**
   * The groups of branches of which one applies: {@code anyOf}, {@code oneOf}, and {@code then}
   * with {@code else} when the schema has {@code if}. A missing {@code then} or {@code else} counts
   * as an empty schema.
   */
  private static List<List<Map<String, Object>>> alternatives(Map<String, Object> schema) {
    final var groups = new ArrayList<List<Map<String, Object>>>();
    for (final var keyword : List.of(PROPERTY_ANYOF, ONE_OF)) {
      final var branches = members(schema, keyword);
      if (!branches.isEmpty()) {
        groups.add(branches);
      }
    }
    if (schema.containsKey(IF)) {
      groups.add(List.of(branchOf(schema, THEN), branchOf(schema, ELSE)));
    }
    return groups;
  }

  private static boolean allowsObject(Map<String, Object> branch) {
    final var type = branch.get(PROPERTY_TYPE);
    return type == null
        || TYPE_OBJECT.equals(type)
        || (type instanceof List<?> types && types.contains(TYPE_OBJECT));
  }

  private static Map<String, Object> branchOf(Map<String, Object> schema, String keyword) {
    return schema.get(keyword) instanceof Map<?, ?> map ? cast(map) : Map.of();
  }

  private static List<Map<String, Object>> members(Map<String, Object> schema, String keyword) {
    final var members = new ArrayList<Map<String, Object>>();
    if (schema.get(keyword) instanceof List<?> list) {
      list.forEach(member -> {
        if (member instanceof Map<?, ?> map) {
          members.add(cast(map));
        }
      });
    }
    return members;
  }

  /** The schema that a local {@code $ref} points to, or empty when it points elsewhere. */
  private Optional<Map<String, Object>> target(Map<String, Object> schema) {
    if (!(schema.get(PROPERTY_REF) instanceof String ref)) {
      return Optional.empty();
    }
    final var id = root.get("$id") instanceof String text ? text : null;
    final String fragment;
    if (ref.startsWith("#")) {
      fragment = ref.substring(1);
    } else if (id != null && ref.startsWith(id + "#")) {
      fragment = ref.substring(id.length() + 1);
    } else {
      return Optional.empty();
    }
    if (!fragment.isEmpty() && !fragment.startsWith("/")) {
      return anchored(root, fragment);
    }
    Object node = root;
    if (!fragment.isEmpty()) {
      for (final var segment : fragment.substring(1).split("/", -1)) {
        final var key = key(segment);
        if (key == null) {
          return Optional.empty();
        }
        node = node instanceof Map<?, ?> map ? map.get(key) : null;
      }
    }
    return node instanceof Map<?, ?> map ? Optional.of(cast(map)) : Optional.empty();
  }

  private static Optional<Map<String, Object>> anchored(Object node, String anchor) {
    if (node instanceof Map<?, ?> map) {
      if (anchor.equals(map.get(ANCHOR))) {
        return Optional.of(cast(map));
      }
      return anchored(map.values(), anchor);
    }
    if (node instanceof Iterable<?> values) {
      for (final var value : values) {
        final var found = anchored(value, anchor);
        if (found.isPresent()) {
          return found;
        }
      }
    }
    return Optional.empty();
  }

  /**
   * The property name of a segment of a JSON pointer in a URI fragment; {@code null} if malformed.
   */
  private static @Nullable String key(String segment) {
    try {
      return URLDecoder.decode(segment.replace("+", "%2B"), StandardCharsets.UTF_8)
          .replace("~1", "/")
          .replace("~0", "~");
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  private static Set<Object> identitySet() {
    return Collections.newSetFromMap(new IdentityHashMap<>());
  }

  private static Set<Object> copyOf(Set<Object> set) {
    final var copy = identitySet();
    copy.addAll(set);
    return copy;
  }

  // a schema node read as JSON is a JSON object, so its keys are strings
  @SuppressWarnings("unchecked")
  private static Map<String, Object> cast(Map<?, ?> map) {
    return (Map<String, Object>) map;
  }
}
