/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.configuration;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.a2a.client.common.A2aAgentCardFetcher;
import io.camunda.connector.agenticai.a2a.client.common.A2aWebhookCallbackSettings;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aAgentCardFetcherImpl;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkClientFactory;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkClientFactoryImpl;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSendMessageResponseHandler;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSendMessageResponseHandlerImpl;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aTaskNotificationParser;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aTaskNotificationParserImpl;
import io.camunda.connector.agenticai.a2a.client.common.sdk.auth.A2aAuthHeadersSupplierFactory;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aDocumentToPartConverter;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aDocumentToPartConverterImpl;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aPartConverter;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aPartConverterImpl;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aSdkObjectConverter;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aSdkObjectConverterImpl;
import io.camunda.connector.agenticai.a2a.client.common.sdk.http.A2aHttpClientFactory;
import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import io.camunda.connector.runtime.annotation.ConnectorsObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({
  A2aClientCommonConfigurationProperties.class,
  A2aWebhookCallbackProperties.class
})
public class A2aClientCommonConfiguration {

  @Bean
  @ConditionalOnMissingBean
  public A2aWebhookCallbackSettings a2aWebhookCallbackSettings(
      A2aWebhookCallbackProperties properties) {
    return new A2aWebhookCallbackSettings(properties);
  }

  @Bean
  @ConditionalOnMissingBean
  public A2aPartConverter a2aPartConverter(DocumentFactory documentFactory) {
    return new A2aPartConverterImpl(documentFactory);
  }

  @Bean
  @ConditionalOnMissingBean
  public A2aSdkObjectConverter a2aSdkObjectConverter(A2aPartConverter partConverter) {
    return new A2aSdkObjectConverterImpl(partConverter);
  }

  @Bean
  @ConditionalOnMissingBean
  public A2aDocumentToPartConverter a2aDocumentToPartConverter(
      @ConnectorsObjectMapper ObjectMapper objectMapper) {
    return new A2aDocumentToPartConverterImpl(objectMapper);
  }

  @Bean
  @ConditionalOnMissingBean
  public A2aSendMessageResponseHandler a2aSendMessageResponseHandler(
      A2aSdkObjectConverter sdkObjectConverter) {
    return new A2aSendMessageResponseHandlerImpl(sdkObjectConverter);
  }

  @Bean
  @ConditionalOnMissingBean
  public A2aTaskNotificationParser a2aTaskNotificationParser(
      A2aSdkObjectConverter sdkObjectConverter) {
    return new A2aTaskNotificationParserImpl(sdkObjectConverter);
  }

  @Bean
  @ConditionalOnMissingBean
  public A2aHttpClientFactory a2aHttpClientFactory(AgenticAiHttpProxySupport proxySupport) {
    return new A2aHttpClientFactory(proxySupport);
  }

  @Bean
  @ConditionalOnMissingBean
  public A2aAuthHeadersSupplierFactory a2aAuthHeadersSupplierFactory(
      OAuthClientCredentialsTokenResolver oAuthClientCredentialsTokenResolver) {
    return new A2aAuthHeadersSupplierFactory(oAuthClientCredentialsTokenResolver);
  }

  @Bean
  @ConditionalOnMissingBean
  public A2aAgentCardFetcher a2aAgentCardFetcher(
      A2aHttpClientFactory httpClientFactory,
      A2aAuthHeadersSupplierFactory authHeadersSupplierFactory) {
    return new A2aAgentCardFetcherImpl(httpClientFactory, authHeadersSupplierFactory);
  }

  @Bean
  @ConditionalOnMissingBean
  public A2aSdkClientFactory a2aSdkClientFactory(
      A2aClientCommonConfigurationProperties properties,
      A2aHttpClientFactory httpClientFactory,
      A2aSendMessageResponseHandler responseHandler,
      A2aDocumentToPartConverter documentToPartConverter,
      A2aSdkObjectConverter sdkObjectConverter,
      A2aAuthHeadersSupplierFactory authHeadersSupplierFactory) {
    return new A2aSdkClientFactoryImpl(
        properties.transport(),
        httpClientFactory,
        responseHandler,
        documentToPartConverter,
        sdkObjectConverter,
        authHeadersSupplierFactory);
  }
}
