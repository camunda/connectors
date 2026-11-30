/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.tool;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;
import io.camunda.connector.agenticai.common.annotation.AgenticAiRecord;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * A gateway tool definition, being an entrypoint for multiple tools. Tool discovery needs to be
 * done at runtime.
 *
 * <p>Example use case: MCP Client is a gateway to multiple tools exposed by the connected MCP
 * server
 *
 * @param type the gateway type. A gateway tool handler reads the definitions of its own type.
 * @param name the name of the gateway tool
 * @param description the description of the gateway tool, or {@code null}
 * @param properties further properties of the definition
 */
@AgenticAiRecord
@JsonDeserialize(builder = GatewayToolDefinition.GatewayToolDefinitionJacksonProxyBuilder.class)
public record GatewayToolDefinition(
    String type,
    String name,
    @Nullable String description,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, Object> properties)
    implements GatewayToolDefinitionBuilder.With {

  /**
   * Returns a new builder.
   *
   * @return an empty builder
   */
  public static GatewayToolDefinitionBuilder builder() {
    return GatewayToolDefinitionBuilder.builder();
  }

  /** The builder with which Jackson reads a definition from JSON. */
  @JsonPOJOBuilder(withPrefix = "")
  public static class GatewayToolDefinitionJacksonProxyBuilder
      extends GatewayToolDefinitionBuilder {

    /** Creates an empty builder. */
    public GatewayToolDefinitionJacksonProxyBuilder() {}
  }
}
