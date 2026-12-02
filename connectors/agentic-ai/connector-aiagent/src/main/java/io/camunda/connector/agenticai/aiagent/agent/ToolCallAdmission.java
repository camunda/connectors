/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import io.camunda.connector.agenticai.aiagent.agent.CompiledJsonSchema.Problem;
import io.camunda.connector.agenticai.aiagent.document.DocumentParameterResolver;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;
import io.camunda.connector.agenticai.aiagent.model.tool.DocumentParameter;
import io.camunda.connector.agenticai.aiagent.model.tool.DocumentParameter.Step;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.api.error.ConnectorException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Admits the tool calls of an assistant message from the model, before the message enters the
 * conversation: each call gets the kind of the offered tool of its name, and a rejection when no
 * tool has the name, when its arguments do not match the input schema of the tool, or, for an agent
 * instance that tracks its documents, when a document parameter does not name a known document. The
 * decision is persisted with the call and never made again.
 */
public class ToolCallAdmission {

  private static final Logger LOGGER = LoggerFactory.getLogger(ToolCallAdmission.class);

  private final DocumentParameterResolver documentParameterResolver;
  private final boolean argumentValidationEnabled;

  /**
   * @param argumentValidationEnabled whether the arguments of a call are checked against the input
   *     schema of its tool. When it is {@code false}, no schema is compiled, no call is rejected
   *     because of its arguments, and the constructor logs a warning.
   */
  public ToolCallAdmission(
      DocumentParameterResolver documentParameterResolver, boolean argumentValidationEnabled) {
    this.documentParameterResolver = documentParameterResolver;
    this.argumentValidationEnabled = argumentValidationEnabled;
    if (!argumentValidationEnabled) {
      LOGGER.warn(
          "The check of tool call arguments against the input schema of the tool is off"
              + " (camunda.connector.agenticai.aiagent.tool-argument-validation.enabled=false). The"
              + " AI Agent admits calls whose arguments do not match the schema.");
    }
  }

  /**
   * Admits the calls of the message.
   *
   * <p>The arguments of a call are checked against the input schema of its tool, for every kind of
   * tool. When they do not match, the call is checked again with the {@code null} object entries
   * removed that the first check reported a problem for, and the problems of this second check, if
   * any, reject the call. A valid {@code null}, such as one for a required nullable parameter,
   * stays and adds no problem. Problems at or below the value of a document parameter are left out,
   * because the document resolution checks these values. A missing or {@code null} value of a
   * required document parameter stays a problem. The arguments of the call do not change. Only the
   * schemas of the called tools are compiled.
   *
   * @param agentContext the agent context the message is answered with
   * @param offeredTools the tools offered to the model in this job
   * @return the message with every call admitted or rejected; a message without calls as it is
   * @throws ConnectorException with the code {@code TOOL_INPUT_SCHEMA_INVALID} when the input
   *     schema of a called tool does not compile. The message names the tool and the schema error.
   */
  public AssistantMessage admit(
      AgentContext agentContext, List<ToolDefinition> offeredTools, AssistantMessage message) {
    if (!message.hasToolCalls()) {
      return message;
    }
    final Map<String, ToolDefinition> definitionsByName =
        offeredTools.stream()
            .collect(
                Collectors.toMap(
                    ToolDefinition::name, Function.identity(), (first, second) -> first));
    final var schemasByName = schemasOfCalledTools(definitionsByName, message.toolCalls());
    return message.withToolCalls(
        message.toolCalls().stream()
            .map(call ->
                admit(
                    agentContext,
                    definitionsByName.get(call.name()),
                    schemasByName.get(call.name()),
                    call))
            .toList());
  }

  private Map<String, CompiledJsonSchema> schemasOfCalledTools(
      Map<String, ToolDefinition> definitionsByName, List<ToolCall> calls) {
    if (!argumentValidationEnabled) {
      return Map.of();
    }
    final var schemasByName = new LinkedHashMap<String, CompiledJsonSchema>();
    calls.stream()
        .map(call -> definitionsByName.get(call.name()))
        .filter(Objects::nonNull)
        .forEach(definition ->
            schemasByName.computeIfAbsent(definition.name(), name -> compile(definition)));
    return schemasByName;
  }

  private static CompiledJsonSchema compile(ToolDefinition definition) {
    try {
      return CompiledJsonSchema.compile(definition.inputSchema());
    } catch (IllegalArgumentException e) {
      throw new ConnectorException(
          AgentErrorCodes.ERROR_CODE_TOOL_INPUT_SCHEMA_INVALID,
          "The input schema of the tool '%s' does not compile: %s"
              .formatted(definition.name(), e.getMessage()),
          e);
    }
  }

  private ToolCall admit(
      AgentContext agentContext,
      @Nullable ToolDefinition definition,
      @Nullable CompiledJsonSchema schema,
      ToolCall call) {
    if (definition == null) {
      return call.withRejection("The tool '%s' does not exist.".formatted(call.name()));
    }
    final var rejections = new ArrayList<String>();
    if (documentParameterResolver.resolve(agentContext, definition, call)
        instanceof DocumentParameterResolver.Resolution.Invalid invalid) {
      rejections.add(invalid.message());
    }
    if (schema != null) {
      final var problems = schemaProblems(schema, definition, call.arguments());
      if (!problems.isEmpty()) {
        rejections.add(schemaRejection(definition, problems));
      }
    }
    final var admitted = call.withKind(definition.kind());
    return rejections.isEmpty() ? admitted : admitted.withRejection(String.join(" ", rejections));
  }

  private static List<Problem> schemaProblems(
      CompiledJsonSchema schema, ToolDefinition definition, Map<String, Object> arguments) {
    final var parameters = definition.documentParameters();
    final var problems = problemsOutsideDocuments(schema, parameters, arguments);
    if (problems.isEmpty()) {
      return problems;
    }
    final var paths = problems.stream().map(Problem::path).collect(Collectors.toSet());
    return problemsOutsideDocuments(schema, parameters, withoutNullEntriesAt(arguments, paths));
  }

  private static List<Problem> problemsOutsideDocuments(
      CompiledJsonSchema schema,
      List<DocumentParameter> parameters,
      Map<String, Object> arguments) {
    return schema.problems(arguments).stream()
        .filter(problem ->
            parameters.stream()
                .noneMatch(parameter -> isAtOrBelowAValueOf(parameter, problem.path(), arguments)))
        .toList();
  }

  private static boolean isAtOrBelowAValueOf(
      DocumentParameter parameter, List<Object> path, Map<String, Object> arguments) {
    final var steps = parameter.path();
    if (path.size() < steps.size()) {
      return false;
    }
    @Nullable Object value = arguments;
    for (int i = 0; i < steps.size() && value != null; i++) {
      final var element = path.get(i);
      value =
          switch (steps.get(i)) {
            case Step.Property(var name) ->
                name.equals(element) && value instanceof Map<?, ?> object ? object.get(name) : null;
            case Step.Items() ->
                element instanceof Integer index && value instanceof List<?> list
                    ? list.get(index)
                    : null;
          };
    }
    return value != null;
  }

  private static String schemaRejection(ToolDefinition definition, List<Problem> problems) {
    return ("The arguments do not match the input schema of the tool '%s': %s. Call the tool again"
            + " with arguments that match its schema.")
        .formatted(
            definition.name(),
            problems.stream().map(Problem::text).collect(Collectors.joining("; ")));
  }

  // the arguments are a JSON object, so the keys of every nested object are strings
  @SuppressWarnings("unchecked")
  private static Map<String, Object> withoutNullEntriesAt(
      Map<String, Object> arguments, Set<List<Object>> paths) {
    return (Map<String, Object>)
        Objects.requireNonNull(withoutNullEntriesAt(arguments, List.of(), paths));
  }

  private static @Nullable Object withoutNullEntriesAt(
      @Nullable Object value, List<Object> path, Set<List<Object>> paths) {
    if (value instanceof Map<?, ?> object) {
      final var copy = new LinkedHashMap<Object, Object>();
      object.forEach((key, entry) -> {
        final var entryPath = append(path, key);
        if (entry != null || !paths.contains(entryPath)) {
          copy.put(key, withoutNullEntriesAt(entry, entryPath, paths));
        }
      });
      return copy;
    }
    if (value instanceof List<?> list) {
      return IntStream.range(0, list.size())
          .mapToObj(i -> withoutNullEntriesAt(list.get(i), append(path, i), paths))
          .toList();
    }
    return value;
  }

  private static List<Object> append(List<Object> path, Object element) {
    final var appended = new ArrayList<>(path);
    appended.add(element);
    return appended;
  }
}
