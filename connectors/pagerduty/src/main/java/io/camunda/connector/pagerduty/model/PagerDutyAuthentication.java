/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.pagerduty.model;

import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateProperty.DropdownPropertyChoice;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyType;

/**
 * The API key and region entered on the task, used when no reusable credential is chosen.
 *
 * @param apiKey the PagerDuty REST API key, without the {@code Token token=} prefix
 * @param region the account's service region, US when empty
 */
public record PagerDutyAuthentication(
    @TemplateProperty(
            group = "authentication",
            label = "API key",
            secret = true,
            tooltip =
                PagerDutyAuthentication.API_KEY_TOOLTIP
                    + " To use a secret that holds the key, enter"
                    + " <code>=camunda.secrets.NAME</code>.",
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

  static final String API_KEY_TOOLTIP =
      "A PagerDuty REST API key: a <a href='https://support.pagerduty.com/main/docs/api-access-keys'"
          + " target='_blank'>general access key or a user token</a>. Enter the key only: the"
          + " connector adds the <code>Token token=</code> prefix that PagerDuty expects.";

  static final String REGION_TOOLTIP =
      "Where the PagerDuty account is hosted. Use EU only for accounts in the EU service region,"
          + " which sign in on a .eu.pagerduty.com address.";

  @Override
  public String toString() {
    return "PagerDutyAuthentication{apiKey=[REDACTED], region=" + region + "}";
  }
}
