/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.outbound.model;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.camunda.connector.generator.java.annotation.FeelMode;
import io.camunda.connector.generator.java.annotation.TemplateDiscriminatorProperty;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateSubType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Duration;
import java.util.List;

/**
 * The settings of a send. The send always waits for the agent, up to the response timeout. The
 * timeout fallback decides what the send does when the timeout ends before the task is final.
 */
public record A2aCommonSendMessageConfiguration(
    @TemplateProperty(
            group = "response",
            label = "Response timeout",
            description = "An ISO-8601 duration, for example <code>PT1M</code>.",
            tooltip =
                "How long the send waits for the agent to finish the task. Set the job timeout of this task higher than this value.",
            defaultValue = "PT2M")
        Duration timeout,
    @Valid @NotNull A2aCommonSendMessageConfiguration.A2aTimeoutFallback timeoutFallback,
    @PositiveOrZero
        @TemplateProperty(
            group = "response",
            label = "History length",
            tooltip =
                "The number of most recent messages from the history of the task that the response includes.",
            feel = FeelMode.optional,
            defaultValueType = TemplateProperty.DefaultValueType.Number,
            defaultValue = "3")
        Integer historyLength) {

  @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
  @JsonSubTypes({
    @JsonSubTypes.Type(
        value = A2aTimeoutFallback.None.class,
        name = A2aTimeoutFallback.None.NONE_ID),
    @JsonSubTypes.Type(
        value = A2aTimeoutFallback.Polling.class,
        name = A2aTimeoutFallback.Polling.POLLING_ID),
    @JsonSubTypes.Type(
        value = A2aTimeoutFallback.Webhook.class,
        name = A2aTimeoutFallback.Webhook.WEBHOOK_ID)
  })
  @TemplateDiscriminatorProperty(
      group = "response",
      label = "Response timeout fallback",
      name = "type",
      description =
          "Polling and Webhook need the A2A Client Polling or Webhook connector in your process. Model it after this element.",
      tooltip =
          "The send always waits for the agent, up to the response timeout. "
              + "None: the send fails when the timeout ends.<br><br>"
              + "Polling or Webhook: the send does not fail. It returns the task in state <code>submitted</code> or <code>working</code>, "
              + "with its polling data, and the process continues. Branch on the task state with a gateway. "
              + "A final task continues as usual. A running task goes to the A2A Client Polling connector, which reads the result later, "
              + "or to the A2A Client Webhook connector, which the agent calls when it finishes. "
              + "With Webhook, the send registers the callback with the Webhook ID, because the agent cannot call back otherwise. "
              + "Use a fallback for tasks that can run longer than the response timeout.",
      defaultValue = A2aTimeoutFallback.None.NONE_ID)
  public sealed interface A2aTimeoutFallback {
    @TemplateSubType(id = None.NONE_ID, label = "None")
    record None() implements A2aTimeoutFallback {
      @TemplateProperty(ignore = true)
      public static final String NONE_ID = "none";
    }

    @TemplateSubType(id = Polling.POLLING_ID, label = "Polling")
    record Polling() implements A2aTimeoutFallback {
      @TemplateProperty(ignore = true)
      public static final String POLLING_ID = "polling";
    }

    @TemplateSubType(id = Webhook.WEBHOOK_ID, label = "Webhook")
    record Webhook(
        @NotBlank
            @TemplateProperty(
                group = "response",
                label = "Webhook ID",
                description = "Must match the Webhook ID of the A2A webhook element.",
                tooltip = "The runtime builds the callback URL and the credentials from this ID.",
                feel = FeelMode.optional)
            String webhookId,
        @TemplateProperty(
                group = "webhook",
                label = "Webhook URL",
                tooltip =
                    "Replaces the URL that the runtime builds from the Webhook ID. Use it when the remote agent reaches the webhook under another URL than the runtime base URL.",
                feel = FeelMode.optional,
                optional = true)
            String webhookUrl,
        @TemplateProperty(
                group = "webhook",
                label = "Token",
                tooltip = "Replaces the token that the runtime derives from its secret.",
                feel = FeelMode.optional,
                optional = true)
            String token,
        @TemplateProperty(
                group = "webhook",
                label = "Authentication schemes",
                tooltip = "Replaces the scheme <code>Basic</code> of the derived credentials.",
                feel = FeelMode.required,
                optional = true)
            List<String> authenticationSchemes,
        @TemplateProperty(
                group = "webhook",
                label = "Authentication credentials",
                tooltip = "Replaces the credentials that the runtime derives from its secret.",
                feel = FeelMode.optional,
                optional = true)
            String credentials)
        implements A2aTimeoutFallback {
      @TemplateProperty(ignore = true)
      public static final String WEBHOOK_ID = "webhook";

      public Webhook {
        if (authenticationSchemes == null) {
          authenticationSchemes = List.of();
        }
      }
    }
  }
}
