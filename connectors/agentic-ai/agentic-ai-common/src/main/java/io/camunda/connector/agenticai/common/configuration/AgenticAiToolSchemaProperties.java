/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.common.configuration;

import io.camunda.connector.agenticai.common.jsonschema.JsonSchemaLimits;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * Properties of the tool schemas under {@code camunda.connector.agenticai.tools.schema}.
 *
 * @param maxNestingDepth the largest allowed JSON nesting depth of a tool input schema, 64 by
 *     default
 * @param maxSize the largest allowed size of a tool input schema as compact JSON, 256KB by default
 */
@ConfigurationProperties(prefix = AgenticAiToolSchemaProperties.PREFIX)
public record AgenticAiToolSchemaProperties(
    @DefaultValue("64") int maxNestingDepth, @DefaultValue("256KB") DataSize maxSize) {

  static final String PREFIX = "camunda.connector.agenticai.tools.schema";

  /**
   * The limits of the tool input schemas.
   *
   * @throws IllegalArgumentException when a limit is below 1
   */
  public JsonSchemaLimits limits() {
    return new JsonSchemaLimits(PREFIX, maxNestingDepth, maxSize.toBytes());
  }
}
