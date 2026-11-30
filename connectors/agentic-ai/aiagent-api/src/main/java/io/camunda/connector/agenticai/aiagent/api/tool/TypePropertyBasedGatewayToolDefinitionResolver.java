/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.tool;

import io.camunda.connector.agenticai.aiagent.model.tool.AdHocToolElement;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolDefinition;
import java.util.List;
import org.apache.commons.lang3.StringUtils;

/**
 * Resolves a gateway tool definition for each element whose {@link #GATEWAY_TYPE_EXTENSION}
 * property equals the gateway type of this resolver. The definition has the gateway type as its
 * type, the element ID as its name, and the element documentation as its description. When the
 * documentation is missing or blank, the description is the element name.
 */
public class TypePropertyBasedGatewayToolDefinitionResolver
    implements GatewayToolDefinitionResolver {
  private final String gatewayType;

  /**
   * Creates the resolver for one gateway type.
   *
   * @param gatewayType the gateway type to match
   * @throws IllegalArgumentException if {@code gatewayType} is {@code null} or blank
   */
  public TypePropertyBasedGatewayToolDefinitionResolver(String gatewayType) {
    if (StringUtils.isBlank(gatewayType)) {
      throw new IllegalArgumentException("Gateway type must not be null or empty");
    }

    this.gatewayType = gatewayType;
  }

  @Override
  public List<GatewayToolDefinition> resolveGatewayToolDefinitions(
      List<AdHocToolElement> elements) {
    return elements.stream()
        .filter(this::hasMatchingGatewayTypeProperty)
        .map(this::createGatewayToolDefinition)
        .toList();
  }

  private GatewayToolDefinition createGatewayToolDefinition(AdHocToolElement element) {
    return GatewayToolDefinition.builder()
        .type(gatewayType)
        .name(element.elementId())
        .description(element.documentationWithNameFallback())
        .build();
  }

  private boolean hasMatchingGatewayTypeProperty(AdHocToolElement element) {
    return element.properties() != null
        && element.properties().entrySet().stream()
            .anyMatch(property ->
                GATEWAY_TYPE_EXTENSION.equals(property.getKey())
                    && gatewayType.equals(property.getValue()));
  }
}
