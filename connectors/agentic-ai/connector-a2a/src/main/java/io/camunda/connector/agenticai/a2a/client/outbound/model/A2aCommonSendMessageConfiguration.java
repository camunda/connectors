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

public record A2aCommonSendMessageConfiguration(
    @Valid @NotNull
        A2aCommonSendMessageConfiguration.A2aResponseRetrievalMode responseRetrievalMode,
    @PositiveOrZero
        @TemplateProperty(
            group = "operation",
            label = "History length",
            description = "The number of recent messages to retrieve.",
            tooltip =
                "The number of most recent messages from the history of the task that the response includes.",
            feel = FeelMode.optional,
            defaultValueType = TemplateProperty.DefaultValueType.Number,
            defaultValue = "3")
        Integer historyLength,
    @TemplateProperty(
            group = "operation",
            label = "Response timeout",
            description = "An ISO-8601 duration, for example <code>PT1M</code>.",
            tooltip = "How long to wait for the response of the remote agent.",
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
          "Synchronous waits for the response in the same step. Asynchronous returns the task at once, and the polling or webhook connector receives the result.",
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
                label = "Webhook URL",
                description = "The URL where the remote agent sends the response.",
                tooltip =
                    "Optional. Leave it empty to read the task with the polling connector instead.",
                feel = FeelMode.optional,
                optional = true)
            String webhookUrl,
        @TemplateProperty(
                group = "operation",
                label = "Token",
                description = "A unique token to validate incoming notifications.",
                feel = FeelMode.optional,
                optional = true)
            String token,
        @TemplateProperty(
                group = "operation",
                label = "Authentication schemes",
                description = "A list of authentication schemes required by the webhook.",
                feel = FeelMode.required,
                optional = true)
            List<String> authenticationSchemes,
        @TemplateProperty(
                group = "operation",
                label = "Authentication credentials",
                description = "Credentials to authenticate the webhook request.",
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

      public boolean hasWebhook() {
        return webhookUrl != null && !webhookUrl.isBlank();
      }
    }
  }
}
