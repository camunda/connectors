/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.inbound.webhook.configuration;

import io.camunda.connector.agenticai.a2a.client.common.A2aAgentCardFetcher;
import io.camunda.connector.agenticai.a2a.client.common.A2aWebhookCallbackSettings;
import io.camunda.connector.agenticai.a2a.client.common.configuration.A2aClientCommonConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkClientFactory;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aTaskNotificationParser;
import io.camunda.connector.agenticai.a2a.client.inbound.webhook.A2aClientWebhookExecutable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Scope;

@Configuration
@ConditionalOnBooleanProperty(
    value = "camunda.connector.agenticai.a2a.client.webhook.enabled",
    matchIfMissing = true)
@Import(A2aClientCommonConfiguration.class)
public class A2aClientWebhookConfiguration {

  @Bean
  @Scope("prototype")
  @ConditionalOnMissingBean
  public A2aClientWebhookExecutable a2aClientWebhookExecutable(
      A2aTaskNotificationParser taskNotificationParser,
      A2aAgentCardFetcher agentCardFetcher,
      A2aSdkClientFactory clientFactory,
      A2aWebhookCallbackSettings webhookCallbackSettings) {
    return new A2aClientWebhookExecutable(
        taskNotificationParser, agentCardFetcher, clientFactory, webhookCallbackSettings);
  }
}
