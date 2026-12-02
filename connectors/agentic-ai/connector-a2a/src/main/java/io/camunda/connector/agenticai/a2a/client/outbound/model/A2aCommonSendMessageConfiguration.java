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
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record A2aCommonSendMessageConfiguration(
    @Valid @NotNull
        A2aCommonSendMessageConfiguration.A2aResponseRetrievalMode responseRetrievalMode,
    @PositiveOrZero
        @TemplateProperty(
            group = "advanced",
            label = "History length",
            description = "The number of recent messages to retrieve.",
            tooltip =
                "The number of most recent messages from the history of the task that the response includes.",
            feel = FeelMode.optional,
            defaultValueType = TemplateProperty.DefaultValueType.Number,
            defaultValue = "3")
        Integer historyLength,
    @TemplateProperty(
            group = "advanced",
            label = "Response timeout",
            description = "An ISO-8601 duration, for example <code>PT1M</code>.",
            tooltip =
                "How long a synchronous send waits for the agent to finish the task. Set the job timeout of this task higher than this value.",
            defaultValue = "PT1M")
        Duration timeout) {

  @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
  @JsonSubTypes({
    @JsonSubTypes.Type(
        value = A2aResponseRetrievalMode.Synchronous.class,
        name = A2aResponseRetrievalMode.Synchronous.SYNCHRONOUS_ID),
    @JsonSubTypes.Type(
        value = A2aResponseRetrievalMode.Asynchronous.class,
        name = A2aResponseRetrievalMode.Asynchronous.ASYNCHRONOUS_ID)
  })
  @TemplateDiscriminatorProperty(
      group = "operation",
      label = "Response retrieval",
      name = "type",
      description = "How to receive the final response from the remote agent.",
      tooltip =
          "Synchronous holds this task until the agent finishes the task. Asynchronous returns the task at once. Enter a Webhook ID to receive the result with the webhook connector, or leave it empty to use the polling connector.",
      defaultValue = A2aResponseRetrievalMode.Synchronous.SYNCHRONOUS_ID)
  public sealed interface A2aResponseRetrievalMode {
    @TemplateSubType(id = Synchronous.SYNCHRONOUS_ID, label = "Synchronous")
    record Synchronous() implements A2aResponseRetrievalMode {
      @TemplateProperty(ignore = true)
      public static final String SYNCHRONOUS_ID = "synchronous";
    }

    @TemplateSubType(id = Asynchronous.ASYNCHRONOUS_ID, label = "Asynchronous")
    record Asynchronous(
        @TemplateProperty(
                group = "operation",
                label = "Webhook ID",
                description = "Must match the Webhook ID of the A2A webhook element.",
                tooltip =
                    "Leave it empty to read the task with the polling connector instead. The runtime builds the callback URL and the credentials from this ID.",
                feel = FeelMode.optional,
                optional = true)
            @Nullable String webhookId,
        @TemplateProperty(
                group = "advanced",
                label = "Webhook URL",
                description = "Replaces the URL built from the Webhook ID.",
                tooltip =
                    "Use this when the remote agent reaches the webhook under another URL than the runtime base URL.",
                feel = FeelMode.optional,
                optional = true)
            String webhookUrl,
        @TemplateProperty(
                group = "advanced",
                label = "Token",
                description = "Replaces the token derived from the runtime secret.",
                feel = FeelMode.optional,
                optional = true)
            String token,
        @TemplateProperty(
                group = "advanced",
                label = "Authentication schemes",
                description = "Replaces the scheme <code>Basic</code> of the derived credentials.",
                feel = FeelMode.required,
                optional = true)
            List<String> authenticationSchemes,
        @TemplateProperty(
                group = "advanced",
                label = "Authentication credentials",
                description = "Replaces the credentials derived from the runtime secret.",
                feel = FeelMode.optional,
                optional = true)
            String credentials)
        implements A2aResponseRetrievalMode {
      @TemplateProperty(ignore = true)
      public static final String ASYNCHRONOUS_ID = "asynchronous";

      public Asynchronous {
        if (authenticationSchemes == null) {
          authenticationSchemes = List.of();
        }
      }

      /** Creates a webhook with a full URL and explicit credentials, without a Webhook ID. */
      public Asynchronous(
          String webhookUrl, String token, List<String> authenticationSchemes, String credentials) {
        this(null, webhookUrl, token, authenticationSchemes, credentials);
      }

      public boolean hasWebhookId() {
        return webhookId != null && !webhookId.isBlank();
      }

      public boolean hasWebhook() {
        return hasWebhookId() || (webhookUrl != null && !webhookUrl.isBlank());
      }
    }
  }
}
