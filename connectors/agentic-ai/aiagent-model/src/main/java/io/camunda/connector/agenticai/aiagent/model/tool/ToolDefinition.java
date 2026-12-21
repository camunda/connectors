/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.tool;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.common.annotation.AgenticAiRecord;
import io.soabase.recordbuilder.core.RecordBuilder;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * A tool definition, being a single tool offered to the model.
 *
 * <p>{@code kind} is the kind of tool offered; the agent instance history reads it. It is written
 * to JSON only for a {@link ToolKind#RUNTIME} definition; a missing value reads as {@link
 * ToolKind#PROCESS}.
 *
 * <p>The input schema must be valid: no {@code $ref} to a resource outside the schema, a known
 * {@code $schema}, and a {@code pattern} that the Java regular expression engine accepts.
 *
 * <p>A parameter that carries a document has the schema {@link AgentDocumentHandle#schema}.
 *
 * <p>{@code metadata} is written to JSON only when it is not empty. A tool that a gateway handler
 * defines names its gateway in {@code metadata.gateway}, see {@link #gateway()}; the metadata is
 * not part of the configuration fingerprint.
 */
@AgenticAiRecord
@JsonDeserialize(builder = ToolDefinition.ToolDefinitionJacksonProxyBuilder.class)
public record ToolDefinition(
    String name,
    @Nullable String description,
    Map<String, Object> inputSchema,
    @JsonInclude(value = JsonInclude.Include.CUSTOM, valueFilter = ProcessKindFilter.class)
        @RecordBuilder.Initializer("DEFAULT_KIND")
        ToolKind kind,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable Map<String, Object> metadata)
    implements ToolDefinitionBuilder.With {

  public static final ToolKind DEFAULT_KIND = ToolKind.PROCESS;

  private static final String GATEWAY_METADATA_KEY = "gateway";

  public ToolDefinition {
    if (metadata != null && metadata.isEmpty()) {
      metadata = null;
    }
  }

  public ToolDefinition(
      String name, @Nullable String description, Map<String, Object> inputSchema) {
    this(name, description, inputSchema, DEFAULT_KIND, null);
  }

  public ToolDefinition(
      String name, @Nullable String description, Map<String, Object> inputSchema, ToolKind kind) {
    this(name, description, inputSchema, kind, null);
  }

  public static ToolDefinition runtime(
      String name, @Nullable String description, Map<String, Object> inputSchema) {
    return new ToolDefinition(name, description, inputSchema, ToolKind.RUNTIME);
  }

  /**
   * The gateway that owns the tool, if a gateway handler defined it.
   *
   * @throws IllegalStateException if the stored gateway metadata of the tool is malformed
   */
  @JsonIgnore
  public Optional<GatewayToolMetadata> gateway() {
    if (metadata == null || !metadata.containsKey(GATEWAY_METADATA_KEY)) {
      return Optional.empty();
    }
    if (!(metadata.get(GATEWAY_METADATA_KEY) instanceof Map<?, ?> gateway)) {
      throw malformedGateway("it is not an object");
    }
    return Optional.of(
        new GatewayToolMetadata(gatewayField(gateway, "type"), gatewayField(gateway, "elementId")));
  }

  private String gatewayField(Map<?, ?> gateway, String field) {
    if (!(gateway.get(field) instanceof String value)) {
      throw malformedGateway("its '%s' is not a string".formatted(field));
    }
    return value;
  }

  private IllegalStateException malformedGateway(String reason) {
    return new IllegalStateException(
        "The gateway metadata of the tool '%s' is malformed: %s".formatted(name, reason));
  }

  /** The definition of a tool that the gateway handler of {@code type} defines for an element. */
  public ToolDefinition withGateway(String type, String elementId) {
    final var gateway = new LinkedHashMap<String, Object>();
    gateway.put("type", type);
    gateway.put("elementId", elementId);
    final var updated =
        metadata == null ? new LinkedHashMap<String, Object>() : new LinkedHashMap<>(metadata);
    updated.put(GATEWAY_METADATA_KEY, gateway);
    return withMetadata(updated);
  }

  /** The parameters of the input schema that carry a document, in schema order. */
  @JsonIgnore
  public List<DocumentParameter> documentParameters() {
    return DocumentParameter.findAll(inputSchema);
  }

  public static ToolDefinitionBuilder builder() {
    return ToolDefinitionBuilder.builder();
  }

  @JsonPOJOBuilder(withPrefix = "")
  public static class ToolDefinitionJacksonProxyBuilder extends ToolDefinitionBuilder {}
}
