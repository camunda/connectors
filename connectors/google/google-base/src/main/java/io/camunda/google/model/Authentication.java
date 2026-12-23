/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.google.model;

import static io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyType.Dropdown;

import io.camunda.connector.generator.java.annotation.FeelMode;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateProperty.DropdownPropertyChoice;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyCondition;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyConstraints;
import jakarta.validation.constraints.AssertTrue;
import org.apache.commons.lang3.StringUtils;

public record Authentication(
    @TemplateProperty(
            id = "authType",
            label = "Type",
            group = "authentication",
            type = Dropdown,
            defaultValue = "refresh",
            constraints = @PropertyConstraints(notEmpty = true),
            choices = {
              @DropdownPropertyChoice(label = "Bearer token", value = "bearer"),
              @DropdownPropertyChoice(label = "Refresh token", value = "refresh"),
              @DropdownPropertyChoice(label = "Service account key", value = "service_account"),
              @DropdownPropertyChoice(
                  label = "Application default credentials (Hybrid/Self-Managed only)",
                  value = "adc")
            })
        AuthenticationType authType,
    @TemplateProperty(
            id = "bearerToken",
            secret = true,
            label = "Bearer token",
            group = "authentication",
            feel = FeelMode.optional,
            constraints = @PropertyConstraints(notEmpty = true),
            condition = @PropertyCondition(property = "authentication.authType", equals = "bearer"))
        String bearerToken,
    @TemplateProperty(
            id = "oauthClientId",
            label = "Client ID",
            group = "authentication",
            feel = FeelMode.optional,
            constraints = @PropertyConstraints(notEmpty = true),
            condition =
                @PropertyCondition(property = "authentication.authType", equals = "refresh"))
        String oauthClientId,
    @TemplateProperty(
            id = "oauthClientSecret",
            secret = true,
            label = "Client secret",
            group = "authentication",
            feel = FeelMode.optional,
            constraints = @PropertyConstraints(notEmpty = true),
            condition =
                @PropertyCondition(property = "authentication.authType", equals = "refresh"))
        String oauthClientSecret,
    @TemplateProperty(
            id = "oauthRefreshToken",
            secret = true,
            label = "Refresh token",
            group = "authentication",
            feel = FeelMode.optional,
            constraints = @PropertyConstraints(notEmpty = true),
            condition =
                @PropertyCondition(property = "authentication.authType", equals = "refresh"))
        String oauthRefreshToken,
    @TemplateProperty(
            id = "serviceAccountKey",
            secret = true,
            label = "Service account key (JSON)",
            tooltip =
                "The JSON key of a Google service account. The service account needs access to"
                    + " what the connector uses: for Google Drive and Google Sheets, share the"
                    + " files or folders with its email address; for Gemini, give it an IAM role"
                    + " on the project. Domain-wide delegation is not supported.",
            group = "authentication",
            feel = FeelMode.optional,
            constraints = @PropertyConstraints(notEmpty = true),
            condition =
                @PropertyCondition(
                    property = "authentication.authType",
                    equals = "service_account"))
        String serviceAccountKey) {

  @AssertTrue(message = "Credentials were incorrect")
  private boolean isCredentialsSupplied() {
    // only the fields of the selected type count, so a field left over from another type neither
    // satisfies nor breaks the check
    if (authType == AuthenticationType.ADC) {
      return true;
    }
    if (authType == AuthenticationType.SERVICE_ACCOUNT) {
      return StringUtils.isNotBlank(serviceAccountKey);
    }
    if (authType == AuthenticationType.BEARER) {
      return StringUtils.isNotBlank(bearerToken);
    }
    return StringUtils.isNotBlank(oauthClientId)
        && StringUtils.isNotBlank(oauthClientSecret)
        && StringUtils.isNotBlank(oauthRefreshToken);
  }

  @Override
  public String toString() {
    return "Authentication{"
        + "authType="
        + authType
        + ", bearerToken=[REDACTED]"
        + ", oauthClientId=[REDACTED]"
        + ", oauthClientSecret=[REDACTED]"
        + ", oauthRefreshToken=[REDACTED]"
        + ", serviceAccountKey=[REDACTED]"
        + '}';
  }
}
