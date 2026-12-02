/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.outbound.configuration;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.a2a.client.common.A2aAgentCardFetcher;
import io.camunda.connector.agenticai.a2a.client.common.A2aWebhookCallbackSettings;
import io.camunda.connector.agenticai.a2a.client.common.configuration.A2aClientCommonConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkClientFactory;
import io.camunda.connector.agenticai.a2a.client.outbound.A2aClientOutboundConnectorFunction;
import io.camunda.connector.agenticai.a2a.client.outbound.A2aClientRequestHandler;
import io.camunda.connector.agenticai.a2a.client.outbound.A2aClientRequestHandlerImpl;
import io.camunda.connector.agenticai.a2a.client.outbound.A2aMessageSender;
import io.camunda.connector.agenticai.a2a.client.outbound.A2aMessageSenderImpl;
import io.camunda.connector.agenticai.a2a.client.outbound.A2aPushNotificationResolver;
import io.camunda.connector.runtime.annotation.ConnectorsObjectMapper;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Scope;

@Configuration
@ConditionalOnBooleanProperty(
    value = "camunda.connector.agenticai.a2a.client.outbound.enabled",
    matchIfMissing = true)
@Import(A2aClientCommonConfiguration.class)
public class A2aClientOutboundConnectorConfiguration {
  @Bean
  @ConditionalOnMissingBean
  public A2aPushNotificationResolver a2aPushNotificationResolver(
      A2aWebhookCallbackSettings webhookCallbackSettings) {
    return new A2aPushNotificationResolver(webhookCallbackSettings);
  }

  @Bean
  @ConditionalOnMissingBean
  public A2aMessageSender a2aMessageSender(
      A2aSdkClientFactory a2ASdkClientFactory,
      A2aPushNotificationResolver pushNotificationResolver) {
    return new A2aMessageSenderImpl(a2ASdkClientFactory, pushNotificationResolver);
  }

  @Bean
  @ConditionalOnMissingBean
  public A2aClientRequestHandler a2aClientRequestHandler(
      A2aAgentCardFetcher agentCardFetcher,
      A2aMessageSender a2aMessageSender,
      @ConnectorsObjectMapper ObjectMapper objectMapper,
      A2aPushNotificationResolver pushNotificationResolver) {
    return new A2aClientRequestHandlerImpl(
        agentCardFetcher, a2aMessageSender, objectMapper, pushNotificationResolver);
  }

  @Bean
  @Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
  @ConditionalOnMissingBean
  public A2aClientOutboundConnectorFunction a2aClientOutboundConnectorFunction(
      A2aClientRequestHandler handler) {
    return new A2aClientOutboundConnectorFunction(handler);
  }
}
