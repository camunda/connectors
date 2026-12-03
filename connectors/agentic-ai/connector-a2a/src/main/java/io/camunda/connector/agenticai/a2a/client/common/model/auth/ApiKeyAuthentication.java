/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.model.auth;

import io.camunda.connector.api.annotation.FEEL;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateSubType;
import jakarta.validation.constraints.NotBlank;
import org.apache.commons.lang3.builder.ToStringBuilder;

/** An API key that the client sends in the request header {@link #name()}. */
@TemplateSubType(id = ApiKeyAuthentication.TYPE, label = "API key")
public record ApiKeyAuthentication(
    @FEEL
        @NotBlank
        @TemplateProperty(
            group = "authentication",
            label = "API key header name",
            placeholder = "X-API-Key",
            tooltip = "Enter the name of the request header that carries the API key.")
        String name,
    @FEEL @NotBlank @TemplateProperty(group = "authentication", label = "API key") String value)
    implements A2aAuthentication {

  @TemplateProperty(ignore = true)
  public static final String TYPE = "apiKey";

  @Override
  public String toString() {
    return new ToStringBuilder(this).append("name", name).append("value", "REDACTED").toString();
  }
}
