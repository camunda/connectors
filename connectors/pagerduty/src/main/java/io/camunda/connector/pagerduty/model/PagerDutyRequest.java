/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.pagerduty.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.camunda.connector.generator.java.annotation.NestedProperties;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateProperty.NullableBoolean;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyBinding;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyCondition;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.io.IOException;

/**
 * The connector's input.
 *
 * @param pagerDutyCredential reusable PagerDuty credential; when bound, it takes precedence over
 *     the inline authentication. Declared first so it renders before the fields it gates, as
 *     required by ConditionPropertyOrderRule.
 * @param pagerDutyAuthentication the API key and region entered on the task. Hidden once a
 *     credential is bound, and then dropped in the compact constructor, so a leftover inline value
 *     is neither used nor validated.
 * @param operation the PagerDuty call to make
 */
public record PagerDutyRequest(
    @TemplateProperty(
            id = "pagerDutyCredential",
            label = "PagerDuty credential",
            group = "authentication",
            type = PropertyType.Configuration,
            // Not optional: an empty optional chooser creates no input mapping, so a process
            // variable named pagerDutyCredential would replace the inline key. A non-optional
            // chooser always maps its input, to null when no credential is chosen.
            optional = false,
            binding = @PropertyBinding(name = "pagerDutyCredential"),
            description = "Choose a reusable PagerDuty credential, or enter an API key below.")
        @Valid
        PagerDutyCredentialConfiguration pagerDutyCredential,
    @NestedProperties(
            group = "authentication",
            condition =
                @PropertyCondition(
                    property = "pagerDutyCredential",
                    isEmpty = NullableBoolean.TRUE))
        @Valid
        @JsonDeserialize(using = ObjectOnly.class)
        PagerDutyAuthentication pagerDutyAuthentication,
    @TemplateProperty(group = "operation", id = "operation") @Valid @NotNull
        PagerDutyOperation operation) {

  public PagerDutyRequest {
    if (pagerDutyCredential != null) {
      pagerDutyAuthentication = null;
    }
  }

  /** The API key of the bound credential, or else the inline one, without a Token prefix. */
  @JsonIgnore
  public String apiKey() {
    String key =
        pagerDutyCredential != null
            ? pagerDutyCredential.apiKey()
            : pagerDutyAuthentication != null ? pagerDutyAuthentication.apiKey() : null;
    return normaliseApiKey(key);
  }

  /** The region of the bound credential, or else the inline one. US when neither sets one. */
  @JsonIgnore
  public PagerDutyRegion region() {
    PagerDutyRegion region =
        pagerDutyCredential != null
            ? pagerDutyCredential.region()
            : pagerDutyAuthentication != null ? pagerDutyAuthentication.region() : null;
    return region != null ? region : PagerDutyRegion.US;
  }

  @AssertTrue(message = "No API key provided by the reusable credential or the element template")
  @JsonIgnore
  public boolean isApiKeyPresent() {
    return apiKey() != null;
  }

  /**
   * Trims the key and drops a {@code Token token=} prefix, so a key entered as PagerDuty documents
   * the header value still works. Blank is no key.
   */
  public static String normaliseApiKey(String key) {
    if (key == null) {
      return null;
    }
    String trimmed = key.strip();
    if (trimmed.regionMatches(true, 0, TOKEN_PREFIX, 0, TOKEN_PREFIX.length())) {
      trimmed = trimmed.substring(TOKEN_PREFIX.length()).strip();
    }
    return trimmed.isEmpty() ? null : trimmed;
  }

  private static final String TOKEN_PREFIX = "Token token=";

  /**
   * Binds the inline authentication only from an object that binds. With a credential chosen, the
   * template does not map it, so the job may carry a process variable of the same name, which must
   * not fail the task. Without a credential, the template always maps it from its own fields.
   */
  static final class ObjectOnly extends JsonDeserializer<PagerDutyAuthentication> {
    @Override
    public PagerDutyAuthentication deserialize(JsonParser parser, DeserializationContext context)
        throws IOException {
      JsonNode node = context.readTree(parser);
      if (!node.isObject()) {
        return null;
      }
      try {
        return context.readTreeAsValue(node, PagerDutyAuthentication.class);
      } catch (JsonProcessingException e) {
        return null;
      }
    }
  }
}
