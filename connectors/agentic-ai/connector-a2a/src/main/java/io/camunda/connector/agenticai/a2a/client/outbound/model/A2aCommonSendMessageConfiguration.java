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

public record A2aCommonSendMessageConfiguration(
    @Valid @NotNull
        A2aCommonSendMessageConfiguration.A2aResponseRetrievalMode responseRetrievalMode,
    @PositiveOrZero
        @TemplateProperty(
            group = "response",
            label = "History length",
            description = "The number of recent messages to retrieve.",
            tooltip =
                "The number of most recent messages from the history of the task that the response includes.",
            feel = FeelMode.optional,
            defaultValueType = TemplateProperty.DefaultValueType.Number,
            defaultValue = "3")
        Integer historyLength,
    @TemplateProperty(
            group = "response",
            label = "Response timeout",
            description = "An ISO-8601 duration, for example <code>PT1M</code>.",
            tooltip =
                "How long a blocking send waits for the agent to finish the task. Set the job timeout of this task higher than this value.",
            defaultValue = "PT2M",
            condition =
                @TemplateProperty.PropertyCondition(
                    property = "responseRetrievalMode.type",
                    equals = A2aResponseRetrievalMode.Blocking.BLOCKING_ID))
        Duration timeout) {

  @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
  @JsonSubTypes({
    @JsonSubTypes.Type(
        value = A2aResponseRetrievalMode.Blocking.class,
        name = A2aResponseRetrievalMode.Blocking.BLOCKING_ID),
    @JsonSubTypes.Type(
        value = A2aResponseRetrievalMode.Polling.class,
        name = A2aResponseRetrievalMode.Polling.POLLING_ID),
    @JsonSubTypes.Type(
        value = A2aResponseRetrievalMode.Webhook.class,
        name = A2aResponseRetrievalMode.Webhook.WEBHOOK_ID)
  })
  @TemplateDiscriminatorProperty(
      group = "response",
      label = "Response retrieval",
      name = "type",
      description = "How to receive the final response from the remote agent.",
      tooltip =
          "Blocking is the synchronous pattern. This task waits until the agent finishes, and the next element gets the final result. "
              + "Polling and Webhook are asynchronous patterns. This task returns the task of the agent at once, and the process continues while the agent works. "
              + "With Polling, an A2A Client Polling connector reads the result later. "
              + "With Webhook, the agent calls an A2A Client Webhook connector when it finishes. "
              + "Use an asynchronous pattern for tasks that run longer than the job timeout.",
      defaultValue = A2aResponseRetrievalMode.Blocking.BLOCKING_ID)
  public sealed interface A2aResponseRetrievalMode {
    @TemplateSubType(id = Blocking.BLOCKING_ID, label = "Blocking")
    record Blocking() implements A2aResponseRetrievalMode {
      @TemplateProperty(ignore = true)
      public static final String BLOCKING_ID = "blocking";
    }

    @TemplateSubType(id = Polling.POLLING_ID, label = "Polling")
    record Polling() implements A2aResponseRetrievalMode {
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
                description = "Replaces the URL built from the Webhook ID.",
                tooltip =
                    "Use this when the remote agent reaches the webhook under another URL than the runtime base URL.",
                feel = FeelMode.optional,
                optional = true)
            String webhookUrl,
        @TemplateProperty(
                group = "webhook",
                label = "Token",
                description = "Replaces the token derived from the runtime secret.",
                feel = FeelMode.optional,
                optional = true)
            String token,
        @TemplateProperty(
                group = "webhook",
                label = "Authentication schemes",
                description = "Replaces the scheme <code>Basic</code> of the derived credentials.",
                feel = FeelMode.required,
                optional = true)
            List<String> authenticationSchemes,
        @TemplateProperty(
                group = "webhook",
                label = "Authentication credentials",
                description = "Replaces the credentials derived from the runtime secret.",
                feel = FeelMode.optional,
                optional = true)
            String credentials)
        implements A2aResponseRetrievalMode {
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
