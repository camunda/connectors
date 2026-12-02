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

/** An API key that the client sends in a header. */
@TemplateSubType(id = ApiKeyAuthentication.TYPE, label = "API key")
public record ApiKeyAuthentication(
    @FEEL
        @NotBlank
        @TemplateProperty(
            group = "authentication",
            label = "API key name",
            description = "The name of the header.")
        String name,
    @FEEL @NotBlank @TemplateProperty(group = "authentication", label = "API key value")
        String value)
    implements Authentication {

  @TemplateProperty(ignore = true)
  public static final String TYPE = "apiKey";

  @Override
  public String toString() {
    return new ToStringBuilder(this).append("name", name).append("value", "REDACTED").toString();
  }
}
