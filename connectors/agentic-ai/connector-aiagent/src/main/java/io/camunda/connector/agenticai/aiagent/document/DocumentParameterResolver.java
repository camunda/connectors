/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.document;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.tool.DocumentParameter;
import io.camunda.connector.agenticai.aiagent.model.tool.DocumentParameter.Resolution;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolKind;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Resolves the {@link DocumentParameter document parameters} of a tool call. The value of a
 * document parameter must be the {@link AgentDocumentHandle handle} of a document the agent knows
 * (see {@link DocumentParameter#resolveAll}). Every handle is replaced by the Camunda document
 * reference JSON of the document for a tool of the process, and by the {@link AgentDocumentId} of
 * the document for a runtime tool.
 */
public class DocumentParameterResolver {

  // a mapper without the modules of the runtime: it reads a stored reference as plain data, so it
  // never turns into a document or runs an intrinsic function; AgentDocumentHandle reads a value
  // the model sent with a plain mapper of its own for the same reason
  private static final ObjectMapper DATA_MAPPER = new ObjectMapper();

  private final ObjectMapper referenceMapper;

  public DocumentParameterResolver(ObjectMapper objectMapper) {
    this.referenceMapper = objectMapper;
  }

  /**
   * Resolves the document parameters of a call of the tool {@code definition}. The arguments stay
   * as they are when the tool has no document parameters. An agent instance that does not track its
   * documents is never offered a tool with document parameters: the job fails before the model is
   * called.
   *
   * <p>The execution of a runtime call uses this method: it can run in a later job than the
   * admission, with the definition the tool is registered with then.
   */
  public Resolution resolve(
      AgentContext agentContext, ToolDefinition definition, ToolCall toolCall) {
    return DocumentParameter.resolveAll(
        definition.documentParameters(),
        toolCall.arguments(),
        agentContext.documents(),
        replacement(definition.kind()));
  }

  /**
   * The rejection of a call of the tool {@code definition} for its document parameters, see {@link
   * #resolve}: empty when they resolve, else the problems of the invalid values as one text, the
   * error the model reads. The admission of a call that carries no rejection yet decides with this
   * method whether the call is valid.
   */
  public Optional<String> rejection(
      AgentContext agentContext, ToolDefinition definition, ToolCall toolCall) {
    return switch (resolve(agentContext, definition, toolCall)) {
      case Resolution.Resolved ignored -> Optional.empty();
      case Resolution.Invalid invalid -> Optional.of(invalid.message());
    };
  }

  /**
   * The arguments of an admitted call with its document parameters resolved, see {@link #resolve}.
   * The admission rejects a call with an invalid document parameter, so a call that was admitted
   * against the same agent context and definition resolves.
   *
   * @throws IllegalStateException if a document parameter of the call is invalid
   */
  public Map<String, Object> resolveArguments(
      AgentContext agentContext, ToolDefinition definition, ToolCall toolCall) {
    return switch (resolve(agentContext, definition, toolCall)) {
      case Resolution.Resolved resolved -> resolved.arguments();
      case Resolution.Invalid invalid ->
          throw new IllegalStateException(
              "The call '%s' of the tool '%s' was admitted, but its document parameters are invalid: %s"
                  .formatted(toolCall.id(), toolCall.name(), invalid.message()));
    };
  }

  private Function<AgentDocument, Object> replacement(ToolKind kind) {
    return switch (kind) {
      case PROCESS -> this::referenceJson;
      case RUNTIME -> AgentDocument::id;
    };
  }

  /** The document reference in the JSON format it is persisted in. */
  private Object referenceJson(AgentDocument document) {
    return DATA_MAPPER.convertValue(
        referenceMapper.valueToTree(document).path("reference"),
        new TypeReference<Map<String, Object>>() {});
  }
}
