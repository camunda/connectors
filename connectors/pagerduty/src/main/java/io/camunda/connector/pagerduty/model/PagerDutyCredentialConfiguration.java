/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.pagerduty.model;

import io.camunda.connector.api.annotation.Configuration;
import io.camunda.connector.generator.java.annotation.FeelMode;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateProperty.DropdownPropertyChoice;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyType;
import jakarta.validation.constraints.NotBlank;

/**
 * Reusable PagerDuty credential: the REST API key and the account's service region. It holds only
 * the key: the connector sends it as {@code Token token=<key>}.
 */
@Configuration(
    id = "io.camunda.connectors:pagerduty-api-key:1",
    version = 1,
    name = "PagerDuty API Key")
public record PagerDutyCredentialConfiguration(
    @NotBlank
        @TemplateProperty(
            group = "authentication",
            label = "API key",
            secret = true,
            feel = FeelMode.disabled,
            tooltip =
                PagerDutyAuthentication.API_KEY_TOOLTIP
                    + " To use a secret that holds the key, enter"
                    + " <code>camunda.secrets.NAME</code>.",
            constraints = @TemplateProperty.PropertyConstraints(notEmpty = true))
        String apiKey,
    @TemplateProperty(
            group = "authentication",
            label = "Service region",
            type = PropertyType.Dropdown,
            defaultValue = "US",
            tooltip = PagerDutyAuthentication.REGION_TOOLTIP,
            choices = {
              @DropdownPropertyChoice(label = "US", value = "US"),
              @DropdownPropertyChoice(label = "EU", value = "EU")
            })
        PagerDutyRegion region) {

  @Override
  public String toString() {
    return "PagerDutyCredentialConfiguration{apiKey=[REDACTED], region=" + region + "}";
  }
}
