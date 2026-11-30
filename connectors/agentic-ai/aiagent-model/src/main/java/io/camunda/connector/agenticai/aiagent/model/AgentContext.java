/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;
import io.camunda.connector.agenticai.aiagent.model.conversation.ConversationContext;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentHandling;
import io.camunda.connector.agenticai.aiagent.model.document.ResponseDocumentSelection;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolKind;
import io.camunda.connector.agenticai.common.annotation.AgenticAiRecord;
import io.soabase.recordbuilder.core.RecordBuilder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The state of an agent that is kept between turns in the {@code agentContext} process variable.
 *
 * @param schemaVersion the version of the persisted shape, see {@link #CURRENT_SCHEMA_VERSION}
 * @param state the lifecycle state of the agent
 * @param metadata the metadata of the agent, or {@code null} if none is set
 * @param metrics the metrics of the agent
 * @param toolDefinitions the tool definitions of the process; must not contain a {@link
 *     ToolKind#RUNTIME} tool
 * @param conversation the storage cursor of the conversation, or {@code null} if none is set
 * @param documents the agent documents, used when the agent instance supports {@link
 *     AgentFeatures#DOCUMENTS}
 * @param features the features the agent instance was created with, see {@link AgentFeatures}
 * @param properties the custom properties of the agent
 * @param responseDocuments the documents selected for the final response, in the order they were
 *     selected; the keys are unique
 */
@AgenticAiRecord
@JsonDeserialize(builder = AgentContext.AgentContextJacksonProxyBuilder.class)
public record AgentContext(
    // a MISSING schemaVersion (pre-versioning 8.9 data) binds to the current version by design:
    // legacy detection happens on the raw JSON tree in AgentContextSchemaMigration BEFORE
    // binding, and migrated trees are explicitly stamped to current there too, so the bound
    // object always reports the current version -- this initializer only ever fires for state
    // that truly never carried the field (e.g. constructed fresh via the builder).
    @RecordBuilder.Initializer("CURRENT_SCHEMA_VERSION") int schemaVersion,
    @RecordBuilder.Initializer("DEFAULT_STATE") AgentState state,
    @Nullable AgentMetadata metadata,
    @RecordBuilder.Initializer(source = AgentMetrics.class, value = "empty") AgentMetrics metrics,
    List<ToolDefinition> toolDefinitions,
    @Nullable ConversationContext conversation,
    @RecordBuilder.Initializer(source = AgentDocuments.class, value = "empty")
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        AgentDocuments documents,
    // the features the agent instance was created with, fixed at creation and never added later: an
    // instance without a feature keeps the behavior it started with
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> features,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, Object> properties,
    // the documents selected for the final response, in the order they were selected; the keys are
    // unique
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ResponseDocumentSelection> responseDocuments)
    implements AgentContextBuilder.With {

  /**
   * The current persisted shape of {@code AgentContext} and its conversation content. Bumped
   * whenever a change to the persisted shape requires migrating previously-persisted state on read
   * (see {@code AgentContextSchemaMigration}).
   */
  public static final int CURRENT_SCHEMA_VERSION = 2;

  /**
   * Marker for state whose {@code schemaVersion} field was absent (pre-versioning / Camunda 8.9).
   * Such state is missing the field entirely; it is treated as this version and migrated on read.
   */
  public static final int UNVERSIONED_SCHEMA_VERSION = 0;

  /** The state of a new agent context. */
  public static final AgentState DEFAULT_STATE = AgentState.INITIALIZING;

  /**
   * Creates an agent context and checks its components.
   *
   * @throws NullPointerException when a component other than {@code metadata}, {@code conversation}
   *     or {@code properties} is {@code null}
   * @throws IllegalArgumentException when {@code toolDefinitions} contains a {@link
   *     ToolKind#RUNTIME} tool
   */
  public AgentContext {
    Objects.requireNonNull(state, "Agent state must not be null");
    Objects.requireNonNull(metrics, "Agent metrics must not be null");
    Objects.requireNonNull(toolDefinitions, "Tool definitions must not be null");
    requireNoRuntimeTools(toolDefinitions);
    Objects.requireNonNull(features, "Features must not be null");
    Objects.requireNonNull(documents, "Documents must not be null");
    Objects.requireNonNull(responseDocuments, "Response documents must not be null");
  }

  private static void requireNoRuntimeTools(List<ToolDefinition> toolDefinitions) {
    toolDefinitions.stream()
        .filter(tool -> tool.kind() == ToolKind.RUNTIME)
        .findFirst()
        .ifPresent(tool -> {
          throw new IllegalArgumentException(
              "The runtime tool '%s' must not be part of the persisted tool definitions"
                  .formatted(tool.name()));
        });
  }

  /**
   * Returns whether the agent instance was created with the given feature.
   *
   * @param feature the feature, see {@link AgentFeatures}
   * @return {@code true} when {@link #features()} contains the feature
   */
  public boolean supports(String feature) {
    return features.contains(feature);
  }

  /**
   * Returns the key of the agent instance created on the engine.
   *
   * @return the agent instance key of the metadata, or {@code null} when there is no metadata or no
   *     agent instance key
   */
  public @Nullable AgentInstanceKey agentInstanceKey() {
    return metadata != null ? metadata.agentInstanceKey() : null;
  }

  /**
   * How the agent instance handles the documents of its conversation: it tracks them when it was
   * created with the {@link AgentFeatures#DOCUMENTS} feature.
   *
   * @return {@link DocumentHandling.Tracked} with the documents when the agent instance supports
   *     {@link AgentFeatures#DOCUMENTS}, otherwise {@link DocumentHandling.Untracked}
   */
  @JsonIgnore
  public DocumentHandling documentHandling() {
    return supports(AgentFeatures.DOCUMENTS)
        ? new DocumentHandling.Tracked(documents)
        : new DocumentHandling.Untracked();
  }

  /**
   * Returns the tool definition with the given name.
   *
   * @param name the tool name
   * @return the tool definition with the given name, or empty if the agent context has none
   */
  public Optional<ToolDefinition> toolDefinition(String name) {
    return toolDefinitions.stream().filter(tool -> tool.name().equals(name)).findFirst();
  }

  /**
   * Returns the agent context with the document selected for the final response. A selection under
   * a key that is already used replaces that selection in place; any other is added at the end.
   *
   * @param selection the document selection
   * @return a copy with the updated response documents
   */
  public AgentContext withResponseDocument(ResponseDocumentSelection selection) {
    final var selections = new ArrayList<>(responseDocuments);
    boolean replaced = false;
    for (int i = 0; i < selections.size(); i++) {
      if (selections.get(i).key().equals(selection.key())) {
        selections.set(i, selection);
        replaced = true;
        break;
      }
    }
    if (!replaced) {
      selections.add(selection);
    }
    return withResponseDocuments(selections);
  }

  /**
   * Returns a copy with the given property added, or replaced if the key is already set.
   *
   * @param key the property key
   * @param value the property value
   * @return a copy with the updated properties
   */
  public AgentContext withProperty(String key, Object value) {
    final var properties = new LinkedHashMap<>(properties());
    properties.put(key, value);
    return withProperties(properties);
  }

  /**
   * Returns an agent context built from an empty builder.
   *
   * @return an agent context with the default values
   */
  public static AgentContext empty() {
    return builder().build();
  }

  /**
   * Returns a new builder.
   *
   * @return a new builder
   */
  public static AgentContextBuilder builder() {
    return AgentContextBuilder.builder();
  }

  /** The builder Jackson uses to deserialize an agent context. */
  @JsonPOJOBuilder(withPrefix = "")
  public static class AgentContextJacksonProxyBuilder extends AgentContextBuilder {

    /** Creates a new builder. */
    public AgentContextJacksonProxyBuilder() {}
  }
}
