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
import io.camunda.connector.hostvalidator.VerifiedHost;
import io.camunda.connector.http.client.authentication.OAuthConstants;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.apache.commons.lang3.builder.ToStringBuilder;
import org.jspecify.annotations.Nullable;

/** OAuth 2.0 client credentials flow. */
@TemplateSubType(id = OAuthAuthentication.TYPE, label = "OAuth 2.0")
public record OAuthAuthentication(
    @FEEL
        @NotEmpty
        @Pattern(
            regexp = "^(=|(http://|https://|secrets|\\{\\{).*$)",
            message = "Must be a http(s) URL")
        @VerifiedHost(isUri = true)
        @TemplateProperty(
            group = "authentication",
            label = "OAuth 2.0 token endpoint",
            tooltip = "Enter the URL of the token endpoint of the OAuth 2.0 authorization server.")
        String oauthTokenEndpoint,
    @FEEL
        @NotEmpty
        @TemplateProperty(
            group = "authentication",
            label = "Client ID",
            tooltip = "Enter the client ID of your application from the OAuth client.")
        String clientId,
    @FEEL
        @NotEmpty
        @TemplateProperty(
            group = "authentication",
            label = "Client secret",
            tooltip = "Enter the client secret of your application from the OAuth client.")
        String clientSecret,
    @FEEL
        @TemplateProperty(
            group = "authentication",
            tooltip = "Enter the unique identifier of the target API you want to access.",
            optional = true)
        @Nullable String audience,
    @NotNull
        @TemplateProperty(
            group = "authentication",
            type = PropertyType.Dropdown,
            choices = {
              @DropdownPropertyChoice(
                  value = "BASIC_AUTH_HEADER",
                  label = "Send as Basic Auth header"),
              @DropdownPropertyChoice(
                  value = "CREDENTIALS_BODY",
                  label = "Send client credentials in body")
            },
            defaultValue = "BASIC_AUTH_HEADER",
            tooltip =
                "Send the client ID and client secret as a Basic Auth header, or as client credentials in the request body.")
        ClientAuthenticationMethod clientAuthentication,
    @TemplateProperty(
            group = "authentication",
            tooltip =
                "Enter the scopes to request authorization for, for example <code>read:contacts</code>.",
            optional = true)
        @Nullable String scopes)
    implements A2aAuthentication {

  @TemplateProperty(ignore = true)
  public static final String TYPE = "oauth-client-credentials-flow";

  public OAuthAuthentication {
    if (clientAuthentication == null) {
      clientAuthentication = ClientAuthenticationMethod.BASIC_AUTH_HEADER;
    }
  }

  @Override
  public String toString() {
    return new ToStringBuilder(this)
        .append("oauthTokenEndpoint", oauthTokenEndpoint)
        .append("clientId", "REDACTED")
        .append("clientSecret", "REDACTED")
        .append("audience", audience)
        .append("clientAuthentication", clientAuthentication)
        .append("scopes", scopes)
        .toString();
  }

  public enum ClientAuthenticationMethod {
    BASIC_AUTH_HEADER(OAuthConstants.BASIC_AUTH_HEADER),
    CREDENTIALS_BODY(OAuthConstants.CREDENTIALS_BODY);

    private final String oauthConstant;

    ClientAuthenticationMethod(String oauthConstant) {
      this.oauthConstant = oauthConstant;
    }

    public String oauthConstant() {
      return oauthConstant;
    }
  }
}
