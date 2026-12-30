/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.tool;

import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolDefinitionUpdates;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolDiscoveryInitiationResult;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolDiscoveryResult;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolHandler;
import io.camunda.connector.agenticai.aiagent.api.tool.StoredStateUpgrade;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolCallRejection;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolMetadata;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class GatewayToolHandlerRegistryImpl implements GatewayToolHandlerRegistry {
  private static final Logger LOGGER =
      LoggerFactory.getLogger(GatewayToolHandlerRegistryImpl.class);

  private static final String DEFAULT_TYPE = "_default";

  private final Map<String, GatewayToolHandler> handlers = new LinkedHashMap<>();

  public GatewayToolHandlerRegistryImpl() {
    this(List.of());
  }

  public GatewayToolHandlerRegistryImpl(List<GatewayToolHandler> handlers) {
    handlers.forEach(this::register);
  }

  public void register(GatewayToolHandler handler) {
    final var type = Optional.ofNullable(handler).map(GatewayToolHandler::type).orElse(null);
    if (StringUtils.isBlank(type) || type.equals(DEFAULT_TYPE)) {
      throw new IllegalArgumentException("Invalid gateway tool handler type: '%s'".formatted(type));
    }

    if (handlers.containsKey(type)) {
      throw new IllegalArgumentException(
          "Duplicate gateway tool handler type: '%s'".formatted(type));
    }

    handlers.put(type, handler);
  }

  @Override
  public Optional<GatewayToolHandler> handlerForToolDefinition(ToolDefinition toolDefinition) {
    return toolDefinition.gateway().map(gateway -> handlers.get(gateway.type()));
  }

  @Override
  public List<ToolDefinition> withMissingGatewayMetadata(
      List<ToolDefinition> toolDefinitions,
      Set<String> processToolElementIds,
      boolean processDefinitionChanged) {
    final Predicate<ToolDefinition> needsMetadata =
        toolDefinition ->
            toolDefinition.gateway().isEmpty()
                && !processToolElementIds.contains(toolDefinition.name());
    if (toolDefinitions.stream().noneMatch(needsMetadata)) {
      return toolDefinitions;
    }

    return toolDefinitions.stream()
        .map(toolDefinition ->
            needsMetadata.test(toolDefinition)
                ? withClaimedGateway(toolDefinition, processDefinitionChanged)
                : toolDefinition)
        .toList();
  }

  private ToolDefinition withClaimedGateway(
      ToolDefinition toolDefinition, boolean processDefinitionChanged) {
    final var claims =
        handlers.values().stream()
            .flatMap(handler ->
                handler.elementIdFromToolName(toolDefinition.name()).stream()
                    .map(elementId -> Map.entry(handler.type(), elementId)))
            .toList();
    if (claims.isEmpty() && processDefinitionChanged) {
      return toolDefinition;
    }
    if (claims.size() != 1) {
      LOGGER.warn(
          "The stored tool '{}' has no gateway metadata and is not a tool of the process, and {} gateway tool handlers claim its name with elementIdFromToolName. Restore the tool element in the process if it was removed. For a tool of a custom gateway, implement elementIdFromToolName in its handler. Two handlers must not claim the same name.",
          toolDefinition.name(),
          claims.size());
      throw new GatewayToolOwnerNotFoundException(toolDefinition.name());
    }

    final var claim = claims.getFirst();
    return withGateway(toolDefinition, new GatewayToolMetadata(claim.getKey(), claim.getValue()));
  }

  private static ToolDefinition withGateway(
      ToolDefinition toolDefinition, GatewayToolMetadata gateway) {
    final var metadata = new LinkedHashMap<>(toolDefinition.metadata());
    metadata.putAll(gateway.toToolMetadata());
    return toolDefinition.withMetadata(metadata);
  }

  @Override
  public List<ToolCallRejection> admitTurnToolCalls(
      AgentContext agentContext, List<ToolCall> toolCalls) {
    final var rejections = new ArrayList<ToolCallRejection>();
    groupByOwner(agentContext, toolCalls, ToolCall::name)
        .forEach((handler, ownedCalls) -> {
          final var ownedIds = ownedCalls.stream().map(ToolCall::id).collect(Collectors.toSet());
          handler.admitTurnToolCalls(agentContext, ownedCalls).stream()
              .filter(rejection -> ownedIds.contains(rejection.toolCallId()))
              .forEach(rejections::add);
        });
    return rejections;
  }

  @Override
  public Map<String, Map<String, Object>> updatedStatesAfterTurn(
      AgentContext agentContext, List<ToolCallResult> toolCallResults) {
    final var updatedStates = new LinkedHashMap<String, Map<String, Object>>();
    groupByOwner(agentContext, toolCallResults, ToolCallResult::name)
        .forEach((handler, ownedResults) ->
            handler
                .updatedStateAfterTurn(agentContext, ownedResults)
                .ifPresent(state -> updatedStates.put(handler.type(), state)));
    return updatedStates;
  }

  /**
   * The items by the handler that owns the tool of their name, in the order of the first item of
   * each handler. An item of a tool that no registered handler owns is left out.
   */
  private <T> Map<GatewayToolHandler, List<T>> groupByOwner(
      AgentContext agentContext, List<T> items, Function<T, @Nullable String> toolNameOf) {
    final var grouped = new LinkedHashMap<GatewayToolHandler, List<T>>();
    for (final var item : items) {
      Optional.ofNullable(toolNameOf.apply(item))
          .flatMap(agentContext::toolDefinition)
          .flatMap(this::handlerForToolDefinition)
          .ifPresent(handler -> grouped.computeIfAbsent(handler, h -> new ArrayList<>()).add(item));
    }
    return grouped;
  }

  @Override
  public GatewayToolDiscovery initiateToolDiscovery(
      final AgentContext agentContext, final List<GatewayToolDefinition> gatewayToolDefinitions) {
    var updatedAgentContext = agentContext;

    // initiate tool discovery
    List<ToolCall> toolDiscoveryToolCalls = new ArrayList<>();
    for (GatewayToolHandler gatewayToolHandler : handlers.values()) {
      GatewayToolDiscoveryInitiationResult handlerResult =
          gatewayToolHandler.initiateToolDiscovery(updatedAgentContext, gatewayToolDefinitions);

      final var handlerState = handlerResult.state();
      if (handlerState != null) {
        updatedAgentContext =
            updatedAgentContext.withProperty(gatewayToolHandler.type(), handlerState);
      }
      toolDiscoveryToolCalls.addAll(handlerResult.toolDiscoveryToolCalls());
    }

    return new GatewayToolDiscovery(updatedAgentContext, List.copyOf(toolDiscoveryToolCalls));
  }

  @Override
  public AgentContext withUpgradedHandlerStates(AgentContext agentContext) {
    // ask every handler with the context as stored, then remove the replaced keys of all upgrades
    // and only then write the states, so the keys of one upgrade never remove a state that another
    // upgrade writes
    final var upgrades = new LinkedHashMap<String, StoredStateUpgrade>();
    handlers.forEach((type, handler) -> {
      if (!agentContext.properties().containsKey(type)) {
        handler.upgradeStoredState(agentContext).ifPresent(upgrade -> upgrades.put(type, upgrade));
      }
    });

    final var upgradedProperties = new LinkedHashMap<>(agentContext.properties());
    upgrades
        .values()
        .forEach(upgrade -> upgradedProperties.keySet().removeAll(upgrade.replacedKeys()));
    upgrades.forEach((type, upgrade) -> upgradedProperties.put(type, upgrade.state()));

    return upgradedProperties.equals(agentContext.properties())
        ? agentContext
        : agentContext.withProperties(upgradedProperties);
  }

  @Override
  public Map<String, GatewayToolDefinitionUpdates> resolveUpdatedGatewayToolDefinitions(
      AgentContext agentContext, List<GatewayToolDefinition> gatewayToolDefinitions) {
    final var updateSummary = new LinkedHashMap<String, GatewayToolDefinitionUpdates>();
    handlers.forEach((type, handler) -> {
      final var updates =
          handler.resolveUpdatedGatewayToolDefinitions(agentContext, gatewayToolDefinitions);
      if (!updates.isEmpty()) {
        updateSummary.put(type, updates);
      }
    });

    return updateSummary;
  }

  @Override
  public boolean allToolDiscoveryResultsPresent(
      final AgentContext agentContext, final List<ToolCallResult> toolCallResults) {
    return handlers.values().stream()
        .allMatch(handler -> handler.allToolDiscoveryResultsPresent(agentContext, toolCallResults));
  }

  @Override
  public GatewayToolDiscoveryResult handleToolDiscoveryResults(
      final AgentContext agentContext, final List<ToolCallResult> toolCallResults) {
    // group tool call results by gateway type - keep non-gateway tool call results in DEFAULT_TYPE
    Map<String, List<ToolCallResult>> groupedByGateway =
        groupToolCallResultsByGateway(toolCallResults);

    // merge tool definitions from all gateways to existing tool definitions
    List<ToolDefinition> mergedToolDefinitions = new ArrayList<>(agentContext.toolDefinitions());
    groupedByGateway.entrySet().stream()
        .filter(entry -> !entry.getKey().equals(DEFAULT_TYPE))
        .forEach(entry -> {
          final var handler =
              Objects.requireNonNull(
                  handlers.get(entry.getKey()),
                  "No handler registered for gateway type: " + entry.getKey());
          handler.handleToolDiscoveryResults(agentContext, entry.getValue()).stream()
              .map(tool ->
                  withGateway(
                      tool.definition(), new GatewayToolMetadata(handler.type(), tool.elementId())))
              .forEach(mergedToolDefinitions::add);
        });

    // remaining tool call results not being part of tool discovery
    final var nonGatewayToolCallResults =
        groupedByGateway.getOrDefault(DEFAULT_TYPE, Collections.emptyList());

    return new GatewayToolDiscoveryResult(
        agentContext.withToolDefinitions(mergedToolDefinitions), nonGatewayToolCallResults);
  }

  private Map<String, List<ToolCallResult>> groupToolCallResultsByGateway(
      final List<ToolCallResult> toolCallResults) {
    return toolCallResults.stream()
        .collect(
            Collectors.groupingBy(toolCallResult -> {
              for (GatewayToolHandler gatewayToolHandler : handlers.values()) {
                if (gatewayToolHandler.handlesToolDiscoveryResult(toolCallResult)) {
                  return gatewayToolHandler.type();
                }
              }

              return DEFAULT_TYPE;
            }));
  }

  @Override
  public List<ToolCall> transformToolCalls(
      final AgentContext agentContext, final List<ToolCall> toolCalls) {
    List<ToolCall> transformedToolCalls = toolCalls;
    for (GatewayToolHandler gatewayToolHandler : handlers.values()) {
      transformedToolCalls =
          gatewayToolHandler.transformToolCalls(agentContext, transformedToolCalls);
    }

    return transformedToolCalls;
  }

  @Override
  public List<ToolCallResult> transformToolCallResults(
      final AgentContext agentContext, final List<ToolCallResult> toolCallResults) {
    List<ToolCallResult> transformedToolCallResults = toolCallResults;
    for (GatewayToolHandler gatewayToolHandler : handlers.values()) {
      transformedToolCallResults =
          gatewayToolHandler.transformToolCallResults(agentContext, transformedToolCallResults);
    }

    final var inputsById =
        toolCallResults.stream()
            .filter(result -> result.id() != null)
            .collect(Collectors.toMap(ToolCallResult::id, Function.identity()));
    return transformedToolCallResults.stream()
        .map(result -> {
          final var input = inputsById.get(result.id());
          return input == null ? result : result.withMissingValuesFrom(input);
        })
        .map(result -> withElementId(agentContext, result))
        .toList();
  }

  private ToolCallResult withElementId(AgentContext agentContext, ToolCallResult result) {
    if (result.elementId() != null || result.name() == null) {
      return result;
    }
    return result.withElementId(elementIdOfTool(agentContext.toolDefinitions(), result.name()));
  }
}
