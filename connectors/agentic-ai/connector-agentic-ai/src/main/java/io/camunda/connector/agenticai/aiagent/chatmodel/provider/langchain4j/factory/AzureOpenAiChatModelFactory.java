/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.factory;

import static io.camunda.connector.agenticai.aiagent.chatmodel.provider.ChatModelProviderSupport.deriveTimeoutSetting;

import com.azure.core.http.HttpClient;
import com.azure.core.util.HttpClientOptions;
import com.azure.identity.AzureAuthorityHosts;
import com.azure.identity.ClientSecretCredentialBuilder;
import dev.langchain4j.model.azure.AzureOpenAiChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.ChatMessageConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.ChatModelHttpProxySupport;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.CloseableChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.CloseableChatModelDelegate;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.jsonschema.JsonSchemaConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.tool.ToolSpecificationConverter;
import io.camunda.connector.agenticai.aiagent.model.request.v1.AzureOpenAiProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.v1.AzureOpenAiProviderConfiguration.AzureAuthentication.AzureApiKeyAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.v1.AzureOpenAiProviderConfiguration.AzureAuthentication.AzureClientCredentialsAuthentication;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties.ChatModelProperties;
import java.util.Optional;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class AzureOpenAiChatModelFactory
    extends LangChain4JChatModelFactory<AzureOpenAiProviderConfiguration> {

  private static final Logger LOGGER = LoggerFactory.getLogger(AzureOpenAiChatModelFactory.class);

  private final ChatModelProperties config;
  private final ChatModelHttpProxySupport proxySupport;

  public AzureOpenAiChatModelFactory(
      ChatModelProperties config,
      ChatModelHttpProxySupport proxySupport,
      ChatMessageConverter chatMessageConverter,
      ToolSpecificationConverter toolSpecificationConverter,
      JsonSchemaConverter jsonSchemaConverter) {
    super(chatMessageConverter, toolSpecificationConverter, jsonSchemaConverter);
    this.config = config;
    this.proxySupport = proxySupport;
  }

  @Override
  public String providerType() {
    return AzureOpenAiProviderConfiguration.AZURE_OPENAI_ID;
  }

  @Override
  public CloseableChatModel createChatModel(AzureOpenAiProviderConfiguration azureOpenAi) {
    final var connection = azureOpenAi.azureOpenAi();
    final var builder =
        AzureOpenAiChatModel.builder()
            .endpoint(connection.endpoint())
            .deploymentName(connection.model().deploymentName())
            .timeout(
                deriveTimeoutSetting(
                    "Azure OpenAI model call", config, connection.timeouts(), LOGGER));

    proxySupport.createAzureProxyOptions(connection.endpoint()).ifPresent(builder::proxyOptions);

    switch (connection.authentication()) {
      case AzureApiKeyAuthentication azureApiKeyAuthentication ->
          builder.apiKey(azureApiKeyAuthentication.apiKey());
      case AzureClientCredentialsAuthentication auth -> {
        ClientSecretCredentialBuilder clientSecretCredentialBuilder =
            new ClientSecretCredentialBuilder()
                .clientId(auth.clientId())
                .clientSecret(auth.clientSecret())
                .tenantId(auth.tenantId());
        if (StringUtils.isNotBlank(auth.authorityHost())) {
          clientSecretCredentialBuilder.authorityHost(auth.authorityHost());
        }
        proxySupport
            .createAzureProxyOptions(AzureAuthorityHosts.AZURE_PUBLIC_CLOUD)
            .map(proxyOptions ->
                HttpClient.createDefault(new HttpClientOptions().setProxyOptions(proxyOptions)))
            .ifPresent(clientSecretCredentialBuilder::httpClient);
        builder.tokenCredential(clientSecretCredentialBuilder.build());
      }
    }

    final var modelParameters = connection.model().parameters();
    if (modelParameters != null) {
      Optional.ofNullable(modelParameters.maxTokens()).ifPresent(builder::maxTokens);
      Optional.ofNullable(modelParameters.temperature()).ifPresent(builder::temperature);
      Optional.ofNullable(modelParameters.topP()).ifPresent(builder::topP);
    }

    // AzureOpenAiChatModel / OpenAIClient / NettyAsyncHttpClient expose no close/dispose API.
    return new CloseableChatModelDelegate(builder.build(), () -> {});
  }
}
