/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.aiagent.configuration.AgenticAiConnectorsConfigurationProperties.TOOL_ARGUMENT_VALIDATION_ENABLED_PROPERTY;

import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolHandler;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolCallRejection;
import io.camunda.connector.agenticai.aiagent.document.DocumentParameterResolver;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;
import io.camunda.connector.agenticai.aiagent.model.tool.DocumentParameter;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistry;
import io.camunda.connector.api.error.ConnectorException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Admits the tool calls of an assistant message from the model, before the message enters the
 * conversation: each call gets the kind of the offered tool of its name, and a rejection when no
 * tool has the name, when its arguments do not match the input schema of the tool (unless the check
 * of the arguments is switched off), or, for an agent instance that tracks its documents, when a
 * document parameter does not name a known document. A call of an offered tool that has a rejection
 * already, because its arguments were not a JSON object, keeps it and gets no other check. Then the
 * gateway tool handlers can reject calls of their own tools across the calls of the message ({@link
 * GatewayToolHandler#admitTurnToolCalls}); they are asked with the calls that have no rejection
 * yet, so they never replace a rejection. The decision is persisted with the call and never made
 * again.
 */
public class ToolCallAdmission {

  private static final Logger LOGGER = LoggerFactory.getLogger(ToolCallAdmission.class);

  /**
   * Stands in for a document parameter: the document resolution checks its value, except for null.
   */
  private static final Map<String, Object> NOT_NULL = Map.of("not", Map.of("type", "null"));

  private final DocumentParameterResolver documentParameterResolver;
  private final GatewayToolHandlerRegistry gatewayToolHandlers;
  private final boolean argumentValidationEnabled;

  /**
   * @param gatewayToolHandlers the registry that asks the gateway tool handlers for the rejections
   *     of the calls of one message
   * @param argumentValidationEnabled whether the arguments of a call are checked against the input
   *     schema of its tool. When it is {@code false}, no schema is compiled, no call is rejected
   *     because its arguments do not match the input schema of its tool, and the constructor logs a
   *     warning. A call of a tool that is not offered, a call with an invalid document parameter
   *     and a call that a chat model already rejected, because its arguments were not a JSON
   *     object, are still rejected.
   */
  public ToolCallAdmission(
      DocumentParameterResolver documentParameterResolver,
      GatewayToolHandlerRegistry gatewayToolHandlers,
      boolean argumentValidationEnabled) {
    this.documentParameterResolver = documentParameterResolver;
    this.gatewayToolHandlers = gatewayToolHandlers;
    this.argumentValidationEnabled = argumentValidationEnabled;
    if (!argumentValidationEnabled) {
      LOGGER.warn(
          "The check of tool call arguments against the input schema of the tool is off ({}=false)."
              + " The AI Agent admits calls whose arguments do not match the schema.",
          TOOL_ARGUMENT_VALIDATION_ENABLED_PROPERTY);
    }
  }

  /**
   * Admits the calls of the message.
   *
   * <p>A call that already has a rejection, because its arguments were not a JSON object, keeps it
   * and gets the kind of its tool, but no other check. The arguments of any other call are checked
   * against the input schema of its tool, for every kind of tool, with each document parameter
   * schema left out: the document resolution checks these values. When the check finds problems, it
   * runs again without the {@code null} object entries that it reported, and the problems of this
   * second run reject the call. A {@code null} for a property that the schema forbids stays: the
   * check reports the property by name on its object, as {@code additionalProperties} or {@code
   * propertyNames} do, or the schema of the property is {@code false}. The arguments of the call do
   * not change. Only the schemas of the called tools are compiled.
   *
   * @param agentContext the agent context the message is answered with
   * @param offeredTools the tools offered to the model in this job
   * @return the message with every call admitted or rejected; a message without calls as it is
   * @throws ConnectorException with the code {@code TOOL_INPUT_SCHEMA_INVALID} when the input
   *     schema of a tool that a call without a rejection calls does not compile, or compiles but
   *     its check does not finish, such as for a schema that refers to itself without descending
   *     into the arguments. The message names the tool and the schema error.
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
    final var admitted =
        message.toolCalls().stream()
            .map(call -> admit(agentContext, definitionsByName.get(call.name()), call))
            .toList();
    final var turnRejections =
        gatewayToolHandlers
            .admitTurnToolCalls(
                agentContext, admitted.stream().filter(call -> call.rejection() == null).toList())
            .stream()
            .collect(
                Collectors.toMap(
                    ToolCallRejection::toolCallId,
                    ToolCallRejection::reason,
                    (first, second) -> first));
    if (turnRejections.isEmpty()) {
      return message.withToolCalls(admitted);
    }
    return message.withToolCalls(
        admitted.stream()
            .map(call -> {
              final var reason = turnRejections.get(call.id());
              return reason == null ? call : call.withRejection(reason);
            })
            .toList());
  }

  private static List<String> problems(ToolDefinition definition, Map<String, Object> arguments) {
    try {
      return CompiledJsonSchema.compile(
              DocumentParameter.replaceDocumentSchemas(definition.inputSchema(), NOT_NULL))
          .problems(arguments);
    } catch (IllegalArgumentException e) {
      throw new ConnectorException(
          AgentErrorCodes.ERROR_CODE_TOOL_INPUT_SCHEMA_INVALID,
          ("The input schema of the tool '%s' does not compile: %s. To turn the check of tool call"
                  + " arguments off, set %s=false.")
              .formatted(
                  definition.name(),
                  String.valueOf(e.getMessage()).replaceAll("\\.+$", ""),
                  TOOL_ARGUMENT_VALIDATION_ENABLED_PROPERTY),
          e);
    }
  }

  private ToolCall admit(
      AgentContext agentContext, @Nullable ToolDefinition definition, ToolCall call) {
    if (definition == null) {
      return call.withRejection("The tool '%s' does not exist.".formatted(call.name()));
    }
    if (call.rejection() != null) {
      return call.withKind(definition.kind());
    }
    final var rejections = new ArrayList<String>();
    documentParameterResolver.rejection(agentContext, definition, call).ifPresent(rejections::add);
    if (argumentValidationEnabled) {
      final var problems = problems(definition, call.arguments());
      if (!problems.isEmpty()) {
        rejections.add(
            ("The arguments do not match the input schema of the tool '%s': %s. Call the tool again"
                    + " with arguments that match its schema.")
                .formatted(definition.name(), String.join("; ", problems)));
      }
    }
    final var admitted = call.withKind(definition.kind());
    return rejections.isEmpty() ? admitted : admitted.withRejection(String.join(" ", rejections));
  }
}
