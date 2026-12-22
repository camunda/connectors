/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.tool;

import io.camunda.connector.agenticai.aiagent.api.tool.DiscoveredGatewayTool;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolDefinitionUpdates;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolDiscoveryInitiationResult;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolHandler;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolCallRejection;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolMetadata;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import org.jspecify.annotations.Nullable;

/**
 * A gateway tool handler of a test that implements the interface and leaves every default method
 * alone, except the turn hooks it is given. It records what the turn hooks are asked with, in the
 * order of the questions.
 */
public class TurnHookGatewayToolHandler implements GatewayToolHandler {

  private final String type;
  private final @Nullable BiFunction<AgentContext, List<ToolCall>, List<ToolCallRejection>>
      rejecter;

  private @Nullable BiFunction<AgentContext, List<ToolCallResult>, Optional<Map<String, Object>>>
      stateFunction;

  /** The calls of each question to admit calls. */
  public final List<List<ToolCall>> admissionQuestions = new ArrayList<>();

  /** The results of each question for the new state. */
  public final List<List<ToolCallResult>> stateQuestions = new ArrayList<>();

  /** A handler of the given type that overrides no turn hook. */
  public TurnHookGatewayToolHandler(String type) {
    this(type, null);
  }

  /** A handler of the given type that rejects the calls its {@code rejecter} names. */
  public TurnHookGatewayToolHandler(
      String type,
      @Nullable BiFunction<AgentContext, List<ToolCall>, List<ToolCallRejection>> rejecter) {
    this.type = type;
    this.rejecter = rejecter;
  }

  /** This handler, answering the question for the new state with the given function. */
  public TurnHookGatewayToolHandler updatingState(
      BiFunction<AgentContext, List<ToolCallResult>, Optional<Map<String, Object>>> stateFunction) {
    this.stateFunction = stateFunction;
    return this;
  }

  /** The definition of a tool of the gateway of the given type. */
  public static ToolDefinition tool(String type, String name) {
    return new ToolDefinition(name, "The tool " + name, Map.of("type", "object"))
        .withMetadata(new GatewayToolMetadata(type, "element_" + name).toToolMetadata());
  }

  @Override
  public String type() {
    return type;
  }

  @Override
  public List<ToolCallRejection> admitTurnToolCalls(
      AgentContext agentContext, List<ToolCall> toolCalls) {
    if (rejecter == null) {
      return GatewayToolHandler.super.admitTurnToolCalls(agentContext, toolCalls);
    }
    admissionQuestions.add(toolCalls);
    return rejecter.apply(agentContext, toolCalls);
  }

  @Override
  public Optional<Map<String, Object>> updatedStateAfterTurn(
      AgentContext agentContext, List<ToolCallResult> toolCallResults) {
    if (stateFunction == null) {
      return GatewayToolHandler.super.updatedStateAfterTurn(agentContext, toolCallResults);
    }
    stateQuestions.add(toolCallResults);
    return stateFunction.apply(agentContext, toolCallResults);
  }

  @Override
  public GatewayToolDiscoveryInitiationResult initiateToolDiscovery(
      AgentContext agentContext, List<GatewayToolDefinition> gatewayToolDefinitions) {
    return new GatewayToolDiscoveryInitiationResult(agentContext, List.of());
  }

  @Override
  public GatewayToolDefinitionUpdates resolveUpdatedGatewayToolDefinitions(
      AgentContext agentContext, List<GatewayToolDefinition> gatewayToolDefinitions) {
    return GatewayToolDefinitionUpdates.empty();
  }

  @Override
  public boolean allToolDiscoveryResultsPresent(
      AgentContext agentContext, List<ToolCallResult> toolCallResults) {
    return true;
  }

  @Override
  public boolean handlesToolDiscoveryResult(ToolCallResult toolCallResult) {
    return false;
  }

  @Override
  public List<DiscoveredGatewayTool> handleToolDiscoveryResults(
      AgentContext agentContext, List<ToolCallResult> toolCallResults) {
    return List.of();
  }

  @Override
  public List<ToolCall> transformToolCalls(AgentContext agentContext, List<ToolCall> toolCalls) {
    return toolCalls;
  }

  @Override
  public List<ToolCallResult> transformToolCallResults(
      AgentContext agentContext, List<ToolCallResult> toolCallResults) {
    return toolCallResults;
  }
}
