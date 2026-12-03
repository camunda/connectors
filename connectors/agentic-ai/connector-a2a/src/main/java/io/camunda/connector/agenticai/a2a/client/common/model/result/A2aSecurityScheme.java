/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.model.result;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Projection of an A2A agent card security scheme, discriminated by {@code type}. */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
  @JsonSubTypes.Type(value = A2aSecurityScheme.HttpAuth.class, name = "http"),
  @JsonSubTypes.Type(value = A2aSecurityScheme.ApiKey.class, name = "apiKey"),
  @JsonSubTypes.Type(value = A2aSecurityScheme.OAuth2.class, name = "oauth2"),
  @JsonSubTypes.Type(value = A2aSecurityScheme.OpenIdConnect.class, name = "openIdConnect"),
  @JsonSubTypes.Type(value = A2aSecurityScheme.MutualTls.class, name = "mutualTLS")
})
@JsonInclude(JsonInclude.Include.NON_EMPTY)
@JsonIgnoreProperties(ignoreUnknown = true)
public sealed interface A2aSecurityScheme {

  @Nullable String description();

  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  record HttpAuth(String scheme, @Nullable String bearerFormat, @Nullable String description)
      implements A2aSecurityScheme {}

  /** {@code location} is one of {@code header}, {@code query} or {@code cookie}. */
  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  record ApiKey(String location, String name, @Nullable String description)
      implements A2aSecurityScheme {}

  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  record OAuth2(OAuthFlows flows, @Nullable String oauth2MetadataUrl, @Nullable String description)
      implements A2aSecurityScheme {}

  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  record OpenIdConnect(String openIdConnectUrl, @Nullable String description)
      implements A2aSecurityScheme {}

  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  record MutualTls(@Nullable String description) implements A2aSecurityScheme {}

  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  @JsonIgnoreProperties(ignoreUnknown = true)
  record OAuthFlows(
      @Nullable AuthorizationCodeFlow authorizationCode,
      @Nullable ClientCredentialsFlow clientCredentials,
      @Nullable DeviceCodeFlow deviceCode) {}

  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  @JsonIgnoreProperties(ignoreUnknown = true)
  record AuthorizationCodeFlow(
      String authorizationUrl,
      String tokenUrl,
      @Nullable String refreshUrl,
      @Nullable Map<String, String> scopes,
      boolean pkceRequired) {}

  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  @JsonIgnoreProperties(ignoreUnknown = true)
  record ClientCredentialsFlow(
      String tokenUrl, @Nullable String refreshUrl, @Nullable Map<String, String> scopes) {}

  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  @JsonIgnoreProperties(ignoreUnknown = true)
  record DeviceCodeFlow(
      String deviceAuthorizationUrl,
      String tokenUrl,
      @Nullable String refreshUrl,
      @Nullable Map<String, String> scopes) {}
}
