/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.tool;

import io.camunda.connector.agenticai.common.jsonschema.CompiledJsonSchema;
import java.util.List;
import java.util.Map;

/**
 * Checks the arguments of a tool call. A validator can check any number of calls.
 *
 * <p>A validator of a gateway tool, from {@link GatewayToolHandler#argumentsValidator}, follows
 * three points. The runtime does not ask for it when the check of tool call arguments is switched
 * off. It receives the prepared copy of the arguments, with a document handle decoded to an object
 * and an optional {@code null} removed. The removal follows {@code properties}, {@code
 * patternProperties}, {@code additionalProperties}, {@code items}, {@code prefixItems}, a local
 * {@code $ref} or {@code $anchor}, {@code allOf}, {@code anyOf}, {@code oneOf}, {@code then} and
 * {@code else}. The copy is best effort: it can lack a property that the schema requires, when the
 * model sent {@code null} for it. When the validator rejects that copy, the runtime calls it a
 * second time with the decoded arguments and every {@code null} kept, and admits the call when
 * either copy passes. When both fail, the problems of the first copy count. The validator must
 * accept every value that the input schema offered to the model allows.
 */
public interface ToolArgumentsValidator {

  /**
   * Checks the arguments of one call.
   *
   * @return {@link Result.Valid}, or {@link Result.Invalid} with one {@link Problem} per path
   */
  Result validate(Map<String, Object> arguments);

  /**
   * Returns a validator that checks the arguments against a JSON Schema. The schema is read as JSON
   * Schema 2020-12 unless it declares another draft in {@code $schema}. A number with a zero
   * fraction counts as an integer, {@code format} is not checked, and no problem contains an
   * argument value. A schema never loads a resource, so a {@code $ref} outside the schema document,
   * or a {@code $schema} that is not a known draft, does not compile.
   *
   * @param inputSchema the input schema of the tool
   * @throws InvalidToolInputSchemaException when the schema does not compile
   */
  static ToolArgumentsValidator forSchema(Map<String, Object> inputSchema) {
    final CompiledJsonSchema schema;
    try {
      schema = CompiledJsonSchema.compile(inputSchema);
    } catch (IllegalArgumentException e) {
      throw new InvalidToolInputSchemaException(String.valueOf(e.getMessage()), e);
    }
    return arguments -> {
      final var problems =
          schema.problems(arguments).stream()
              .map(problem -> new Problem(problem.path(), problem.message()))
              .toList();
      return problems.isEmpty() ? new Result.Valid() : new Result.Invalid(problems);
    };
  }

  /** Returns a validator that accepts every call. */
  static ToolArgumentsValidator allowAll() {
    return arguments -> new Result.Valid();
  }

  /** The outcome of a check. */
  sealed interface Result {

    /** The arguments are valid. */
    record Valid() implements Result {}

    /**
     * The arguments are not valid.
     *
     * @param problems the problems, at least one. An empty list throws an {@link
     *     IllegalArgumentException}.
     */
    record Invalid(List<Problem> problems) implements Result {
      public Invalid {
        if (problems.isEmpty()) {
          throw new IllegalArgumentException("An invalid result needs at least one problem");
        }
        problems = List.copyOf(problems);
      }
    }
  }

  /**
   * A problem of the arguments.
   *
   * @param path the path of the argument, for example {@code a.b[1]}, or an empty string for the
   *     arguments object
   * @param message what is wrong at the path
   */
  record Problem(String path, String message) {}
}
