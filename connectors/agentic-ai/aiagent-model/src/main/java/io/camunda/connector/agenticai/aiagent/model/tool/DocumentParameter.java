/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.tool;

import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.PROPERTY_DESCRIPTION;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.PROPERTY_ITEMS;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.PROPERTY_PROPERTIES;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.PROPERTY_TYPE;

import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * A parameter of a tool that carries a document, found in the input schema of the {@link
 * ToolDefinition tool definition}. Its schema is the schema of an {@link AgentDocumentHandle} (see
 * {@link AgentDocumentHandle#schema}), and the value the model passes is a handle.
 *
 * <p>A document parameter sits at the top level of the input schema, in the {@code items} of an
 * array or in the {@code properties} of an object, at any depth (see {@link #mapChildren}). The
 * {@link #path() path} leads from the input schema to it. For this input schema
 *
 * <pre>{@code
 * {
 *   "type": "object",
 *   "properties": {
 *     "report": <document schema>,
 *     "attachments": {"type": "array", "items": <document schema>},
 *     "message": {
 *       "type": "object",
 *       "properties": {"file": <document schema>, "caption": {"type": "string"}}
 *     }
 *   }
 * }
 * }</pre>
 *
 * the document parameters are {@code [Property(report)]}, {@code [Property(attachments), Items]}
 * and {@code [Property(message), Property(file)]}. A document schema anywhere else, such as in an
 * {@code anyOf} alternative or behind {@code $ref}, is no document parameter.
 *
 * @param path the steps from the input schema to the parameter. The arguments of a tool call mirror
 *     the schema, so the path addresses the argument values that carry a document.
 */
public record DocumentParameter(List<Step> path) {

  /** The type with which an authored schema declares a document parameter. */
  public static final String TYPE_DOCUMENT = "document";

  // keywords whose values are data or property names, not schemas
  private static final Set<String> DATA_KEYWORDS =
      Set.of("const", "enum", "default", "examples", "dependentRequired");

  // keywords whose values map names to schemas: a name is no keyword
  private static final Set<String> NAMED_SCHEMA_KEYWORDS =
      Set.of(
          "properties",
          "patternProperties",
          "dependentSchemas",
          "dependencies",
          "$defs",
          "definitions");

  public DocumentParameter {
    path = List.copyOf(path);
  }

  /** A step from a schema node to the schema of a nested value. */
  public sealed interface Step {

    /** The schema of the object property {@code name}. */
    record Property(String name) implements Step {}

    /** The schema of the elements of an array. */
    record Items() implements Step {}
  }

  /**
   * The document parameters of the input schema of a tool, in schema order. The input schema itself
   * is no parameter.
   */
  public static List<DocumentParameter> findAll(Map<String, Object> inputSchema) {
    final var parameters = new ArrayList<DocumentParameter>();
    mapChildren(
        inputSchema,
        (step, child) -> {
          collect(child, List.of(step), parameters);
          return child;
        });
    return List.copyOf(parameters);
  }

  /** Outcome of resolving the document parameters of one tool call. */
  public sealed interface Resolution {

    /**
     * All document parameters are valid; {@code arguments} carry what the replacement made of each
     * document.
     */
    record Resolved(Map<String, Object> arguments) implements Resolution {}

    /** At least one document parameter is invalid; one problem per invalid value. */
    record Invalid(List<String> problems) implements Resolution {
      public Invalid {
        problems = List.copyOf(problems);
      }

      /** The problems as one text, the error the model reads. */
      public String message() {
        return String.join(" ", problems);
      }
    }
  }

  /**
   * Resolves the document parameters of the arguments of a tool call: the value of each parameter
   * must be the {@link AgentDocumentHandle handle} of a known document, and the {@code replacement}
   * makes what the tool receives of the document. A missing or {@code null} argument stays as it
   * is. Any other value is invalid, and the call gets one problem per invalid value, which tells
   * the model what to pass instead. The arguments are not changed.
   *
   * @param parameters the document parameters of the tool
   * @param arguments the arguments of the call, a JSON object
   * @param documents the documents the value of a parameter can name
   * @param replacement what the tool receives for a resolved document, in place of its handle
   * @return {@link Resolution.Resolved} with the arguments after the replacement when every value
   *     is valid, else {@link Resolution.Invalid} with one problem per invalid value
   */
  public static Resolution resolveAll(
      List<DocumentParameter> parameters,
      Map<String, Object> arguments,
      AgentDocuments documents,
      Function<AgentDocument, Object> replacement) {
    return new ArgumentsResolution(documents, replacement).resolve(parameters, arguments);
  }

  /**
   * The resolution of the arguments of one call: the documents they can name, what replaces a
   * document, and the problems found. Every method takes the value and its path in the arguments,
   * such as {@code message.files[1]}, which the problems name.
   */
  private static final class ArgumentsResolution {

    private final AgentDocuments documents;
    private final Function<AgentDocument, Object> replacement;
    private final List<String> problems = new ArrayList<>();

    private ArgumentsResolution(
        AgentDocuments documents, Function<AgentDocument, Object> replacement) {
      this.documents = documents;
      this.replacement = replacement;
    }

    // the arguments are a JSON object, and a resolved object is never null and keeps its keys
    @SuppressWarnings("unchecked")
    Resolution resolve(List<DocumentParameter> parameters, Map<String, Object> arguments) {
      Map<String, Object> resolved = arguments;
      for (final var parameter : parameters) {
        resolved =
            (Map<String, Object>) Objects.requireNonNull(resolve(resolved, "", parameter.path()));
      }
      return problems.isEmpty()
          ? new Resolution.Resolved(resolved)
          : new Resolution.Invalid(problems);
    }

    /** Resolves the document at the end of {@code steps}, which lead from {@code value} to it. */
    private @Nullable Object resolve(@Nullable Object value, String path, List<Step> steps) {
      if (steps.isEmpty()) {
        return resolveDocument(value, path);
      }
      final var rest = steps.subList(1, steps.size());
      return switch (steps.getFirst()) {
        case Step.Property(var name) -> resolveProperty(value, path, name, rest);
        case Step.Items() -> resolveItems(value, path, rest);
      };
    }

    /** A missing or {@code null} property stays as it is. */
    private @Nullable Object resolveProperty(
        @Nullable Object value, String path, String name, List<Step> rest) {
      if (!(value instanceof Map<?, ?> object)) {
        problems.add("Parameter '%s' must be an object.".formatted(path));
        return value;
      }
      final var property = object.get(name);
      if (property == null) {
        return value;
      }
      final var copy = new LinkedHashMap<Object, Object>(object);
      copy.put(name, resolve(property, path.isEmpty() ? name : path + "." + name, rest));
      return copy;
    }

    private @Nullable Object resolveItems(@Nullable Object value, String path, List<Step> rest) {
      if (!(value instanceof List<?> list)) {
        problems.add("Parameter '%s' must be an array.".formatted(path));
        return value;
      }
      final var copy = new ArrayList<@Nullable Object>(list.size());
      for (int i = 0; i < list.size(); i++) {
        copy.add(resolve(list.get(i), path + "[" + i + "]", rest));
      }
      return copy;
    }

    private @Nullable Object resolveDocument(@Nullable Object value, String path) {
      if (documents.isEmpty()) {
        problems.add(
            ("Parameter '%s' takes a document, but no document is known yet."
                    + " Pass a handle after a tool result or the user message gave you one.")
                .formatted(path));
        return value;
      }
      final var id = AgentDocumentHandle.idOf(value);
      if (id.isEmpty()) {
        problems.add(
            "Parameter '%s' must be the handle of a document from the conversation: %s"
                .formatted(path, handleExample()));
        return value;
      }
      final var document = documents.find(id.get());
      if (document.isEmpty()) {
        problems.add(
            ("Parameter '%s' has the id '%s', but the conversation has no document with this id."
                    + " Pass the handle of a document from the conversation: %s")
                .formatted(path, id.get(), handleExample()));
        return value;
      }
      return replacement.apply(document.get());
    }

    private static String handleExample() {
      return "a JSON object such as " + AgentDocumentHandle.EXAMPLE + ".";
    }
  }

  /**
   * The input schema of a tool with each authored type {@value #TYPE_DOCUMENT} turned into the
   * {@link AgentDocumentHandle#schema schema of a document parameter}. The description of the
   * authored node becomes the description of the document schema, and its other entries follow
   * unless the document schema defines them.
   *
   * <p>The type is allowed where a document parameter can sit: as the type of a parameter, of the
   * {@code items} of an array or of an object property, at any depth (see {@link #mapChildren}).
   * The values of {@code const}, {@code enum}, {@code default}, {@code examples} and {@code
   * dependentRequired} are data, so a type there is left as it is.
   *
   * @throws MisplacedDocumentTypeException if a parameter has the type anywhere else, such as in an
   *     {@code anyOf} alternative or in a {@code type} array: the model provider does not know it
   */
  public static Map<String, Object> fromDocumentType(Map<String, Object> inputSchema) {
    return mapChildren(
        inputSchema,
        (step, parameterSchema) -> {
          final var mapped = mapDocumentType(parameterSchema);
          if (containsDocumentType(mapped)) {
            throw new MisplacedDocumentTypeException(
                step instanceof Step.Property(var name) ? name : "items");
          }
          return mapped;
        });
  }

  /**
   * The input schema of a tool with the schema of each document parameter replaced by {@code
   * replacement}. The other entries keep their order and values.
   */
  public static Map<String, Object> replaceDocumentSchemas(
      Map<String, Object> inputSchema, Map<String, Object> replacement) {
    return mapChildren(
        inputSchema,
        (step, child) ->
            AgentDocumentHandle.isSchema(child)
                ? replacement
                : replaceDocumentSchemas(child, replacement));
  }

  /**
   * Returns a copy of the schema node in which every child schema where a document parameter can
   * sit is replaced by what the mapper returns for it, given the step to the child. These are the
   * schemas of the object properties and, for a node without properties, the {@code items} schema.
   * The other entries keep their order and values.
   */
  public static Map<String, Object> mapChildren(
      Map<String, Object> node, BiFunction<Step, Map<String, Object>, Map<String, Object>> mapper) {
    final var result = new LinkedHashMap<>(node);
    if (result.get(PROPERTY_PROPERTIES) instanceof Map<?, ?> properties) {
      final var mapped = new LinkedHashMap<String, Object>();
      properties.forEach((name, child) ->
          mapped.put(
              String.valueOf(name),
              child instanceof Map<?, ?> childSchema
                  ? mapper.apply(new Step.Property(String.valueOf(name)), cast(childSchema))
                  : child));
      result.put(PROPERTY_PROPERTIES, Collections.unmodifiableMap(mapped));
    } else if (result.get(PROPERTY_ITEMS) instanceof Map<?, ?> items) {
      result.put(PROPERTY_ITEMS, mapper.apply(new Step.Items(), cast(items)));
    }
    return result;
  }

  private static Map<String, Object> mapDocumentType(Map<String, Object> node) {
    if (TYPE_DOCUMENT.equals(node.get(PROPERTY_TYPE))) {
      final var result =
          new LinkedHashMap<>(
              AgentDocumentHandle.schema(
                  node.get(PROPERTY_DESCRIPTION) instanceof String description
                      ? description
                      : null));
      node.forEach(result::putIfAbsent);
      return result;
    }
    return mapChildren(node, (step, child) -> mapDocumentType(child));
  }

  private static boolean containsDocumentType(@Nullable Object node) {
    if (node instanceof Map<?, ?> map) {
      final var type = map.get(PROPERTY_TYPE);
      if (TYPE_DOCUMENT.equals(type)
          || (type instanceof List<?> types && types.contains(TYPE_DOCUMENT))) {
        return true;
      }
      return map.entrySet().stream()
          .anyMatch(entry -> {
            final var keyword = String.valueOf(entry.getKey());
            if (DATA_KEYWORDS.contains(keyword)) {
              return false;
            }
            if (NAMED_SCHEMA_KEYWORDS.contains(keyword)
                && entry.getValue() instanceof Map<?, ?> named) {
              return named.values().stream().anyMatch(DocumentParameter::containsDocumentType);
            }
            return containsDocumentType(entry.getValue());
          });
    }
    if (node instanceof List<?> list) {
      return list.stream().anyMatch(DocumentParameter::containsDocumentType);
    }
    return false;
  }

  /**
   * Adds the document parameters at or below {@code node} to {@code parameters}, in schema order.
   * The search stops at a document schema, so its {@code type} and {@code id} are no parameters.
   */
  private static void collect(
      Map<String, Object> node, List<Step> path, List<DocumentParameter> parameters) {
    if (AgentDocumentHandle.isSchema(node)) {
      parameters.add(new DocumentParameter(path));
      return;
    }
    mapChildren(
        node,
        (step, child) -> {
          final var childPath = new ArrayList<>(path);
          childPath.add(step);
          collect(child, childPath, parameters);
          return child;
        });
  }

  // a schema node read as JSON is a JSON object, so its keys are strings
  @SuppressWarnings("unchecked")
  private static Map<String, Object> cast(Map<?, ?> map) {
    return (Map<String, Object>) map;
  }
}
