/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.api.tool.InvalidToolInputSchemaException;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolArgumentsValidator;
import io.camunda.connector.agenticai.aiagent.document.DocumentParameterResolver;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistry;
import io.camunda.connector.api.error.ConnectorException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Admits the tool calls of an assistant message from the model, before the message enters the
 * conversation: each call gets the kind of the tool of its name, and a rejection when no tool has
 * the name, when the input schema of the tool does not compile, when the model sent its arguments
 * as text that is not a JSON object, when its arguments do not match the input schema of the tool,
 * or, for an agent instance that tracks its documents, when a document parameter does not name a
 * known document. The decision is persisted with the call and never made again.
 *
 * <p>Admission has two phases. {@link #compile} builds one validator per usable tool before the
 * model is called, and {@link #admit} checks the calls of the answer with these validators only.
 */
public class ToolCallAdmission {

  private static final Logger LOGGER = LoggerFactory.getLogger(ToolCallAdmission.class);

  private static final String ARGUMENT_CHECK_OFF_WARNING =
      "The check of tool call arguments against the input schema is off"
          + " (camunda.connector.agenticai.tools.schema.argument-validation.enabled=false). The agent"
          + " admits calls whose arguments do not match the schema, and offers a tool whose input"
          + " schema does not compile to the model.";

  private static final int EXCERPT_LENGTH = 200;

  private final DocumentParameterResolver documentParameterResolver;
  private final GatewayToolHandlerRegistry gatewayToolHandlerRegistry;
  private final boolean argumentCheckEnabled;

  /**
   * @param argumentCheckEnabled whether the arguments of a call are checked against the input
   *     schema of its tool. When it is {@code false}, {@link #compile} compiles no schema, so no
   *     tool is broken and no call is rejected because of the input schema, and the constructor
   *     logs a warning. A call whose arguments are not a JSON object is still rejected.
   */
  public ToolCallAdmission(
      DocumentParameterResolver documentParameterResolver,
      GatewayToolHandlerRegistry gatewayToolHandlerRegistry,
      boolean argumentCheckEnabled) {
    this.documentParameterResolver = documentParameterResolver;
    this.gatewayToolHandlerRegistry = gatewayToolHandlerRegistry;
    this.argumentCheckEnabled = argumentCheckEnabled;
    if (!argumentCheckEnabled) {
      LOGGER.warn(ARGUMENT_CHECK_OFF_WARNING);
    }
  }

  /**
   * The tools of the agent in this round, each usable with its validator or broken.
   *
   * @param byName the tools by name
   * @param usableDefinitions the definitions of the usable tools, in the order of the input of
   *     {@link #compile}
   */
  public record CompiledTools(Map<String, Tool> byName, List<ToolDefinition> usableDefinitions) {

    public CompiledTools {
      byName = Collections.unmodifiableMap(new LinkedHashMap<>(byName));
      usableDefinitions = List.copyOf(usableDefinitions);
    }

    /** Returns the snapshot with the usable tools only. */
    public ConversationSnapshot withUsableTools(ConversationSnapshot snapshot) {
      return new ConversationSnapshot(snapshot.messages(), usableDefinitions);
    }

    /** A tool of the agent. */
    public sealed interface Tool {

      ToolDefinition definition();

      /** A tool with the validator of its arguments. */
      record Usable(ToolDefinition definition, ToolArgumentsValidator validator) implements Tool {}

      /** A tool whose input schema does not compile. */
      record Broken(ToolDefinition definition) implements Tool {}
    }
  }

  /**
   * Builds the validator of each tool. A tool of a gateway gets the validator of its handler, and
   * other tools get a validator of their input schema. A tool whose validator build throws {@link
   * InvalidToolInputSchemaException} is broken: it is not in {@link
   * CompiledTools#usableDefinitions()}, and a warning names it and the schema error. Only the first
   * definition of a name is compiled and offered, with the argument check on or off. A later
   * definition of the same name is ignored.
   *
   * @param toolDefinitions the tools of the agent in this round
   * @throws ConnectorException with code {@code TOOL_INPUT_SCHEMA_INVALID} when a gateway handler
   *     throws another exception while it builds the validator. The message names the tool and the
   *     class of the exception. The exception is the cause.
   */
  public CompiledTools compile(List<ToolDefinition> toolDefinitions) {
    final var tools = new LinkedHashMap<String, CompiledTools.Tool>();
    for (final var definition : toolDefinitions) {
      tools.computeIfAbsent(definition.name(), name -> toolOf(definition));
    }
    final var usableDefinitions =
        tools.values().stream()
            .filter(CompiledTools.Tool.Usable.class::isInstance)
            .map(CompiledTools.Tool::definition)
            .toList();
    return new CompiledTools(tools, usableDefinitions);
  }

  /**
   * Admits the calls of the message.
   *
   * <p>A call of a tool that is not in {@code compiledTools} is rejected first. A call of a broken
   * tool is rejected next with a fixed text that tells the model not to call the tool again. It
   * gets no validator call and no document resolution. A call that carries an {@link
   * ToolCall.InvalidJsonArguments} marker is rejected with one text that quotes the first 200
   * characters of its raw arguments. It gets no schema check and no document resolution, also when
   * the argument check is off. Any other call is rejected with one text when its arguments do not
   * match the input schema, and with the text of the document resolution when a document parameter
   * is invalid. A schema problem at or below an invalid document parameter is left out. The check
   * admits the call when the arguments without their optional nulls match the schema, or when the
   * arguments with every null kept match it. The arguments of the call do not change.
   *
   * @param agentContext the agent context the message is answered with
   * @param compiledTools the tools of the agent in this round, from {@link #compile}
   * @return the message with every call admitted or rejected; a message without calls as it is
   * @throws ConnectorException with code {@code TOOL_INPUT_SCHEMA_INVALID} when a validator throws
   *     while it checks a call. The message names the tool and the class of the exception, and the
   *     exception is the cause.
   */
  public AssistantMessage admit(
      AgentContext agentContext, CompiledTools compiledTools, AssistantMessage message) {
    if (!message.hasToolCalls()) {
      return message;
    }
    return message.withToolCalls(
        message.toolCalls().stream()
            .map(call -> admit(agentContext, compiledTools.byName().get(call.name()), call))
            .toList());
  }

  private CompiledTools.Tool toolOf(ToolDefinition definition) {
    if (!argumentCheckEnabled) {
      return new CompiledTools.Tool.Usable(definition, ToolArgumentsValidator.allowAll());
    }
    try {
      final var validator =
          gatewayToolHandlerRegistry
              .handlerForToolDefinition(definition.name())
              .map(handler -> Objects.requireNonNull(handler.argumentsValidator(definition)))
              .orElseGet(() -> ToolArgumentsValidator.forSchema(definition.inputSchema()));
      return new CompiledTools.Tool.Usable(definition, validator);
    } catch (InvalidToolInputSchemaException e) {
      LOGGER.warn(
          "The tool '{}' is left out of the model request because its input schema does not compile: {}",
          definition.name(),
          e.getMessage());
      return new CompiledTools.Tool.Broken(definition);
    } catch (RuntimeException e) {
      throw new ConnectorException(
          AgentErrorCodes.ERROR_CODE_TOOL_INPUT_SCHEMA_INVALID,
          "Invalid tool '%s': its gateway could not build the validator of the arguments (%s)."
              .formatted(definition.name(), e.getClass().getSimpleName()),
          e);
    }
  }

  private static ToolArgumentsValidator.Result validate(
      ToolDefinition definition, ToolArgumentsValidator validator, Map<String, Object> arguments) {
    try {
      return validator.validate(arguments);
    } catch (RuntimeException e) {
      throw new ConnectorException(
          AgentErrorCodes.ERROR_CODE_TOOL_INPUT_SCHEMA_INVALID,
          "Invalid tool '%s': its validator of the arguments failed (%s)."
              .formatted(definition.name(), e.getClass().getSimpleName()),
          e);
    }
  }

  private ToolCall admit(
      AgentContext agentContext, CompiledTools.@Nullable Tool tool, ToolCall call) {
    if (tool == null) {
      return call.withRejection("The tool '%s' does not exist.".formatted(call.name()));
    }
    final var admitted = call.withKind(tool.definition().kind());
    return switch (tool) {
      case CompiledTools.Tool.Broken broken ->
          admitted.withRejection(brokenToolRejection(broken.definition().name()));
      case CompiledTools.Tool.Usable usable -> admitUsable(agentContext, usable, call, admitted);
    };
  }

  private ToolCall admitUsable(
      AgentContext agentContext, CompiledTools.Tool.Usable tool, ToolCall call, ToolCall admitted) {
    final var definition = tool.definition();
    if (call.invalidJsonArguments() != null) {
      return admitted.withRejection(invalidJsonRejection(call.invalidJsonArguments()));
    }
    final var resolution = documentParameterResolver.resolve(agentContext, definition, call);
    final var rejection =
        Stream.of(schemaRejection(tool, call, resolution), documentRejection(resolution))
            .flatMap(Optional::stream)
            .toList();
    return rejection.isEmpty() ? admitted : admitted.withRejection(String.join(" ", rejection));
  }

  private static String brokenToolRejection(String toolName) {
    return ("The tool '%s' cannot be used because its input schema is invalid. The tool did not"
            + " run. Do not call this tool again.")
        .formatted(toolName);
  }

  private static String invalidJsonRejection(ToolCall.InvalidJsonArguments invalid) {
    return ("The arguments of this call were not valid JSON and were discarded. The tool did not"
            + " run. You sent: %s (parser: %s). Call the tool again with the complete JSON object"
            + " of its arguments.")
        .formatted(excerpt(invalid.text()), invalid.parserMessage());
  }

  private static String excerpt(String text) {
    if (text.length() <= EXCERPT_LENGTH) {
      return text;
    }
    final var end =
        Character.isHighSurrogate(text.charAt(EXCERPT_LENGTH - 1))
            ? EXCERPT_LENGTH - 1
            : EXCERPT_LENGTH;
    return text.substring(0, end);
  }

  private Optional<String> schemaRejection(
      CompiledTools.Tool.Usable tool,
      ToolCall call,
      DocumentParameterResolver.Resolution resolution) {
    if (!argumentCheckEnabled) {
      return Optional.empty();
    }
    final var definition = tool.definition();
    final var decoded = documentParameterResolver.withDecodedHandles(definition, call.arguments());
    final var pruned = OptionalNulls.removedFrom(decoded, definition.inputSchema());
    if (!(validate(definition, tool.validator(), pruned)
            instanceof ToolArgumentsValidator.Result.Invalid(var problems))
        || !(validate(definition, tool.validator(), decoded)
            instanceof ToolArgumentsValidator.Result.Invalid)) {
      return Optional.empty();
    }
    final var documentPaths =
        resolution instanceof DocumentParameterResolver.Resolution.Invalid invalid
            ? invalid.paths()
            : List.<String>of();
    final var texts =
        problems.stream()
            .filter(problem -> documentPaths.stream().noneMatch(path -> isAtOrBelow(problem, path)))
            .map(problem ->
                problem.path().isEmpty()
                    ? problem.message()
                    : problem.path() + ": " + problem.message())
            .toList();
    return texts.isEmpty()
        ? Optional.empty()
        : Optional.of(
            "The arguments do not match the input schema of the tool '%s': %s. Call the tool again with arguments that match its schema."
                .formatted(definition.name(), String.join("; ", texts)));
  }

  private static boolean isAtOrBelow(ToolArgumentsValidator.Problem problem, String documentPath) {
    final var path = problem.path();
    return path.equals(documentPath)
        || path.startsWith(documentPath + ".")
        || path.startsWith(documentPath + "[");
  }

  private static Optional<String> documentRejection(
      DocumentParameterResolver.Resolution resolution) {
    return switch (resolution) {
      case DocumentParameterResolver.Resolution.Resolved ignored -> Optional.empty();
      case DocumentParameterResolver.Resolution.Invalid invalid -> Optional.of(invalid.message());
    };
  }
}
