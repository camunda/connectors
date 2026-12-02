/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.inbound.webhook.model;

import io.camunda.connector.agenticai.a2a.client.common.model.A2aConnectionConfiguration;
import io.camunda.connector.api.annotation.FEEL;
import io.camunda.connector.generator.java.annotation.FeelMode;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyCondition;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyType;
import io.camunda.connector.inbound.model.HMACScope;
import io.camunda.connector.inbound.model.WebhookAuthorization;
import io.camunda.connector.inbound.signature.HMACAlgoCustomerChoice;
import io.camunda.connector.inbound.signature.HMACSwitchCustomerChoice;
import io.camunda.connector.inbound.signature.HMACVerifier;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.Arrays;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

// hmacScopes stays an array to match the HMACVerifier API shared with the HTTP webhook
@SuppressWarnings("ArrayRecordComponent")
public record A2aWebhookProperties(
    @TemplateProperty(
            id = "context",
            label = "Webhook ID",
            group = "endpoint",
            description = "The webhook ID is a part of the URL",
            feel = FeelMode.optional)
        @NotBlank
        @FEEL
        @Pattern(
            regexp = "^[a-zA-Z0-9]+([-_][a-zA-Z0-9]+)*$",
            message =
                "can only contain letters, numbers, or single underscores/hyphens and cannot begin or end with an underscore/hyphen")
        String context,
    @TemplateProperty(
            id = "clientResponse",
            group = "clientResponse",
            label = "A2A Client Response",
            description =
                "The response returned by the A2A client connector. Should contain a task.",
            binding = @TemplateProperty.PropertyBinding(name = "clientResponse"),
            defaultValue = "=agentResponse",
            feel = FeelMode.required)
        @NotBlank
        @FEEL
        String clientResponse,
    @TemplateProperty(
            id = "shouldValidateHmac",
            label = "HMAC authentication",
            group = "hmac",
            description =
                "Choose whether HMAC verification is enabled. <a href='https://docs.camunda.io/docs/8.10/components/connectors/protocol/http-webhook/#make-your-http-webhook-connector-for-receiving-messages-executable' target='_blank'>See documentation</a> and <a href='https://docs.camunda.io/docs/8.10/components/connectors/protocol/http-webhook/#example' target='_blank'>example</a> that explains how to use HMAC-related fields",
            defaultValue = "disabled",
            type = PropertyType.Dropdown)
        HMACSwitchCustomerChoice shouldValidateHmac,
    @TemplateProperty(
            id = "hmacSecret",
            label = "HMAC secret key",
            description = "Shared secret key",
            group = "hmac",
            optional = true,
            feel = FeelMode.optional,
            condition =
                @PropertyCondition(property = "inbound.shouldValidateHmac", equals = "enabled"))
        String hmacSecret,
    @TemplateProperty(
            id = "hmacHeader",
            label = "HMAC header",
            description = "Name of header attribute that will contain the HMAC value",
            group = "hmac",
            feel = FeelMode.optional,
            optional = true,
            condition =
                @PropertyCondition(property = "inbound.shouldValidateHmac", equals = "enabled"))
        String hmacHeader,
    @TemplateProperty(
            id = "hmacAlgorithm",
            label = "HMAC algorithm",
            group = "hmac",
            description = "Choose HMAC algorithm",
            defaultValue = "sha_256",
            type = PropertyType.Dropdown,
            condition =
                @PropertyCondition(property = "inbound.shouldValidateHmac", equals = "enabled"))
        HMACAlgoCustomerChoice hmacAlgorithm,
    @TemplateProperty(
            id = "hmacScopes",
            label = "HMAC scopes",
            group = "hmac",
            description =
                "Set HMAC scopes for calculating signature data. 'timestamp' is additive, not signable on its own: selecting only 'timestamp' implicitly signs the body as well, same as the default scope. See <a href='https://docs.camunda.io/docs/8.10/components/connectors/protocol/http-webhook/' target='_blank'>documentation</a>",
            optional = true,
            type = PropertyType.String,
            feel = FeelMode.required,
            condition =
                @PropertyCondition(property = "inbound.shouldValidateHmac", equals = "enabled"))
        @FEEL
        HMACScope[] hmacScopes,
    @TemplateProperty(
            id = "hmacTimestampHeader",
            label = "HMAC timestamp header",
            description =
                "Name of the header attribute carrying the request timestamp, as a base-10 Unix epoch timestamp in seconds (not milliseconds, not ISO-8601). The signed material is '&lt;timestamp&gt;:&lt;bytes selected by the other HMAC scopes&gt;'. Required when HMAC scopes include 'timestamp'",
            group = "hmac",
            feel = FeelMode.optional,
            optional = true,
            condition =
                @PropertyCondition(property = "inbound.shouldValidateHmac", equals = "enabled"))
        @Nullable String hmacTimestampHeader,
    @TemplateProperty(
            id = "hmacTolerance",
            label = "HMAC timestamp tolerance",
            description =
                "Maximum allowed difference between the signed timestamp and the current time, as a whole-second ISO-8601 duration, e.g. PT5M for 5 minutes. Requests outside this window are rejected. Only relevant when HMAC scopes include 'timestamp'",
            group = "hmac",
            optional = true,
            defaultValue = HMACVerifier.DEFAULT_HMAC_TOLERANCE,
            condition =
                @PropertyCondition(property = "inbound.shouldValidateHmac", equals = "enabled"))
        @Pattern(regexp = "^(PT.*|)$", message = "must be an ISO-8601 duration")
        @Nullable String hmacTolerance,
    @Valid @Nullable A2aConnectionConfiguration connection,
    @Valid @NotNull WebhookAuthorization auth) {

  /**
   * Legacy constructor retained for source/binary compatibility with existing connector code built
   * against the pre-timestamp eight-argument constructor. Disables timestamp validation (no {@code
   * hmacTimestampHeader}), matching the pre-existing behavior exactly.
   */
  public A2aWebhookProperties(
      String context,
      String clientResponse,
      HMACSwitchCustomerChoice shouldValidateHmac,
      String hmacSecret,
      String hmacHeader,
      HMACAlgoCustomerChoice hmacAlgorithm,
      HMACScope[] hmacScopes,
      WebhookAuthorization auth) {
    this(
        context,
        clientResponse,
        shouldValidateHmac,
        hmacSecret,
        hmacHeader,
        hmacAlgorithm,
        hmacScopes,
        null,
        HMACVerifier.DEFAULT_HMAC_TOLERANCE,
        null,
        auth);
  }

  public A2aWebhookProperties(A2aWebhookPropertiesWrapper wrapper) {
    this(
        wrapper.inbound.context,
        wrapper.inbound.clientResponse,
        wrapper.inbound.shouldValidateHmac,
        wrapper.inbound.hmacSecret,
        wrapper.inbound.hmacHeader,
        wrapper.inbound.hmacAlgorithm,
        // default to BODY if no scopes are provided
        Optional.ofNullable(wrapper.inbound.hmacScopes).orElse(new HMACScope[] {HMACScope.BODY}),
        wrapper.inbound.hmacTimestampHeader,
        Optional.ofNullable(wrapper.inbound.hmacTolerance)
            .orElse(HMACVerifier.DEFAULT_HMAC_TOLERANCE),
        wrapper.inbound.connection,
        Optional.ofNullable(wrapper.inbound.auth).orElse(new WebhookAuthorization.None()));
  }

  public record A2aWebhookPropertiesWrapper(A2aWebhookProperties inbound) {}

  @Override
  public String toString() {
    return "WebhookConnectorProperties{"
        + "context='"
        + context
        + "'"
        + ", shouldValidateHmac='"
        + shouldValidateHmac
        + "'"
        + ", hmacSecret=[REDACTED]"
        + ", hmacHeader='"
        + hmacHeader
        + "'"
        + ", hmacAlgorithm='"
        + hmacAlgorithm
        + "'"
        + ", hmacScopes="
        + Arrays.toString(hmacScopes)
        + ", hmacTimestampHeader='"
        + hmacTimestampHeader
        + "'"
        + ", hmacTolerance="
        + hmacTolerance
        + ", connection="
        + connection
        + ", auth="
        + auth
        + "}";
  }
}
