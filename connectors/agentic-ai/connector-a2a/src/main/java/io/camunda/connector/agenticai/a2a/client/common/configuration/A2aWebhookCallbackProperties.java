/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.configuration;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Runtime settings for the callback of a remote agent to the A2A webhook connector.
 *
 * @param baseUrl the public URL under which the runtime serves inbound webhooks, for example {@code
 *     https://connectors.example.com/inbound}
 * @param secret a secret shared by the outbound and the webhook connector, from which both derive
 *     the callback credentials
 */
@ConfigurationProperties(prefix = "camunda.connector.agenticai.a2a.client.webhook")
public record A2aWebhookCallbackProperties(@Nullable String baseUrl, @Nullable String secret) {

  @Override
  public String toString() {
    return "A2aWebhookCallbackProperties{baseUrl='" + baseUrl + "', secret=[REDACTED]}";
  }
}
