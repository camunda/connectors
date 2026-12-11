/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.mcp.client.configuration.validation;

import io.camunda.connector.agenticai.mcp.client.configuration.McpClientConfigurationProperties.AuthenticationConfiguration;
import io.camunda.connector.agenticai.mcp.client.configuration.McpClientConfigurationProperties.AuthenticationConfiguration.AuthenticationType;
import io.camunda.connector.agenticai.mcp.client.configuration.McpClientConfigurationProperties.McpClientConfiguration;
import io.camunda.connector.agenticai.mcp.client.configuration.McpClientConfigurationProperties.McpClientHttpTransportConfiguration;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.ArrayList;

public class McpClientConfigurationValidator
    implements ConstraintValidator<ValidMcpClientConfiguration, McpClientConfiguration> {

  @Override
  public boolean isValid(McpClientConfiguration config, ConstraintValidatorContext cxt) {
    // only validate transport if type is set - otherwise rely on type not null validation
    if (config.type() != null) {
      if (config.transport() == null) {
        cxt.disableDefaultConstraintViolation();
        cxt.buildConstraintViolationWithTemplate(
                "MCP client transport configuration is missing for the configured type '%s'"
                    .formatted(config.type()))
            .addConstraintViolation();
        return false;
      }

      if (config.transport() instanceof McpClientHttpTransportConfiguration http
          && http.authentication() != null) {
        final var authentication = http.authentication();
        final var message = authenticationMismatch(authentication);
        if (message != null) {
          cxt.disableDefaultConstraintViolation();
          cxt.buildConstraintViolationWithTemplate(message).addConstraintViolation();
          return false;
        }
      }
    }

    return true;
  }

  private static String authenticationMismatch(AuthenticationConfiguration authentication) {
    if (authentication.type() != null && authentication.authentication() == null) {
      return "MCP client authentication type '%s' requires the matching '%s' configuration"
          .formatted(authentication.type(), authentication.type().name().toLowerCase());
    }

    final var configured = new ArrayList<String>();
    if (authentication.basic() != null) {
      configured.add("basic");
    }
    if (authentication.bearer() != null) {
      configured.add("bearer");
    }
    if (authentication.oauth() != null) {
      configured.add("oauth");
    }
    if (authentication.type() == AuthenticationType.NONE && !configured.isEmpty()) {
      return "MCP client authentication type is NONE but %s configuration is set. Set the type."
          .formatted(configured);
    }

    return null;
  }
}
