/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.model.auth;

import io.camunda.connector.api.annotation.FEEL;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateProperty.DropdownPropertyChoice;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyType;
import io.camunda.connector.generator.java.annotation.TemplateSubType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.apache.commons.lang3.builder.ToStringBuilder;

/** The API key scheme of A2A 1.0 defines a name and a location, as the REST connector does. */
@TemplateSubType(id = ApiKeyAuthentication.TYPE, label = "API key")
public record ApiKeyAuthentication(
    @NotNull
        @TemplateProperty(
            group = "authentication",
            label = "API key location",
            type = PropertyType.Dropdown,
            choices = {
              @DropdownPropertyChoice(value = "HEADER", label = "Header"),
              @DropdownPropertyChoice(value = "QUERY", label = "Query parameter")
            },
            defaultValue = "HEADER")
        ApiKeyLocation apiKeyLocation,
    @FEEL
        @NotBlank
        @TemplateProperty(
            group = "authentication",
            label = "API key name",
            description = "The name of the header or the query parameter.")
        String name,
    @FEEL @NotBlank @TemplateProperty(group = "authentication", label = "API key value")
        String value)
    implements Authentication {

  @TemplateProperty(ignore = true)
  public static final String TYPE = "apiKey";

  public enum ApiKeyLocation {
    HEADER,
    QUERY
  }

  public ApiKeyAuthentication {
    if (apiKeyLocation == null) {
      apiKeyLocation = ApiKeyLocation.HEADER;
    }
  }

  @Override
  public String toString() {
    return new ToStringBuilder(this)
        .append("apiKeyLocation", apiKeyLocation)
        .append("name", name)
        .append("value", "REDACTED")
        .toString();
  }
}
