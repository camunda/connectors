/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.common.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Properties of the tool schemas under {@code camunda.connector.agenticai.tools.schema}.
 *
 * @param argumentValidation the check of tool call arguments against the input schema of the tool
 */
@ConfigurationProperties(prefix = "camunda.connector.agenticai.tools.schema")
public record AgenticAiToolSchemaProperties(
    @DefaultValue ArgumentValidationProperties argumentValidation) {

  /**
   * The switch of the argument check.
   *
   * @param enabled whether tool call arguments are checked against the input schema, {@code true}
   *     by default
   */
  public record ArgumentValidationProperties(@DefaultValue("true") boolean enabled) {}
}
