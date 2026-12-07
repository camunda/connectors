/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.chatmodel.ChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.ChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.azure.EntraIdTokenCredentialFactory;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.azure.FoundryCredentialResolver;
import io.camunda.connector.agenticai.aiagent.model.request.v1.shared.TimeoutConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.v2.AnthropicChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicApiBackend;
import io.camunda.connector.agenticai.aiagent.model.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicAwsBedrockMantleBackend;
import io.camunda.connector.agenticai.aiagent.model.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicCustomBackend;
import io.camunda.connector.agenticai.aiagent.model.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicFoundryBackend;
import io.camunda.connector.agenticai.aiagent.model.request.v2.AnthropicChatModelConfiguration.AnthropicConnection;
import io.camunda.connector.agenticai.aiagent.model.request.v2.AnthropicChatModelConfiguration.AnthropicModel;
import io.camunda.connector.agenticai.aiagent.model.request.v2.AnthropicCustomEndpointAuthentication.NoAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.v2.AwsAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.v2.CustomProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.v2.FoundryAuthentication;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties.ChatModelProperties;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.ApiProperties;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.AzureProperties;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.AzureProperties.CredentialCacheProperties;
import io.camunda.connector.agenticai.common.AgenticAiHttpProxySupport;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import io.camunda.connector.http.client.proxy.NonProxyHosts;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import java.net.Proxy;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Answers;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AnthropicChatModelFactoryTest {

  private static final String MODEL_ID = "claude-sonnet-4-6";

  @Mock private AgenticAiHttpProxySupport httpProxySupport;
  @Mock private OAuthClientCredentialsTokenResolver oAuthClientCredentialsTokenResolver;

  private final ObjectMapper objectMapper = new ObjectMapper();

  private final ChatModelProperties chatModelProperties =
      new ChatModelProperties(
          new ApiProperties(Duration.ofMinutes(3)),
          new AzureProperties(new CredentialCacheProperties(true, 100L, Duration.ofMinutes(10))));

  private AnthropicChatModelFactory factory;

  @BeforeEach
  void setUp() {
    factory =
        new AnthropicChatModelFactory(
            chatModelProperties,
            httpProxySupport,
            new AnthropicMessageRequestConverter(new AnthropicContentConverter(objectMapper)),
            new AnthropicMessageResponseConverter(objectMapper),
            oAuthClientCredentialsTokenResolver,
            new FoundryCredentialResolver(
                new EntraIdTokenCredentialFactory(
                    httpProxySupport,
                    new CredentialCacheProperties(true, 100L, Duration.ofMinutes(10)))));
  }

  @ParameterizedTest
  @MethodSource("configs")
  void supportsAnthropicV2Config(AnthropicChatModelConfiguration config) {
    assertThat(factory.supports(config)).isTrue();
  }

  @Test
  void doesNotSupportOtherProviderConfiguration() {
    final ChatModelConfiguration config =
        new CustomProviderConfiguration("some-custom-provider", MODEL_ID, Map.of());

    assertThat(factory.supports(config)).isFalse();
  }

  @ParameterizedTest
  @MethodSource("configs")
  void createBuildsWorkingApi(AnthropicChatModelConfiguration config) {
    when(httpProxySupport.okHttpProxy(any(URI.class))).thenReturn(Optional.empty());

    final ChatModel api = factory.create(config);

    assertThat(api).isNotNull().isInstanceOf(AnthropicChatModel.class);
    api.close();
  }

  static Stream<AnthropicChatModelConfiguration> configs() {
    return Stream.of(
        apiConfig(MODEL_ID),
        customConfig(MODEL_ID),
        bedrockConfig(
            MODEL_ID, new AwsAuthentication.AwsStaticCredentialsAuthentication("AKIA", "secret")),
        foundryConfig(MODEL_ID, new FoundryAuthentication.ApiKeyAuthentication("foundry-key")));
  }

  @Test
  void createBuildsWorkingApiForFoundryBackendWithClientCredentials() {
    when(httpProxySupport.okHttpProxy(any(URI.class))).thenReturn(Optional.empty());

    final ChatModel api =
        factory.create(
            foundryConfig(
                MODEL_ID,
                new FoundryAuthentication.ClientCredentialsAuthentication(
                    "client-id", "client-secret", "tenant-id", null, null)));

    assertThat(api).isNotNull().isInstanceOf(AnthropicChatModel.class);
    api.close();
  }

  @Test
  void createBuildsWorkingApiForFoundryBackendWithManagedIdentity() {
    when(httpProxySupport.okHttpProxy(any(URI.class))).thenReturn(Optional.empty());

    final ChatModel api =
        factory.create(
            foundryConfig(
                MODEL_ID, new FoundryAuthentication.ManagedIdentityAuthentication(null, null)));

    assertThat(api).isNotNull().isInstanceOf(AnthropicChatModel.class);
    api.close();
  }

  @Test
  void createBuildsWorkingApiForBedrockBackendWithApiKey() {
    when(httpProxySupport.okHttpProxy(any(URI.class))).thenReturn(Optional.empty());

    final ChatModel api =
        factory.create(
            bedrockConfig(MODEL_ID, new AwsAuthentication.AwsApiKeyAuthentication("bedrock-key")));

    assertThat(api).isNotNull().isInstanceOf(AnthropicChatModel.class);
    api.close();
  }

  @Test
  void createBuildsWorkingApiForBedrockBackendWithDefaultCredentialsChain() {
    when(httpProxySupport.okHttpProxy(any(URI.class))).thenReturn(Optional.empty());

    final ChatModel api =
        factory.create(
            bedrockConfig(
                MODEL_ID, new AwsAuthentication.AwsDefaultCredentialsChainAuthentication()));

    assertThat(api).isNotNull().isInstanceOf(AnthropicChatModel.class);
    api.close();
  }

  @ParameterizedTest
  @MethodSource("timeoutConfigurations")
  void appliesDerivedTimeoutToClient(TimeoutConfiguration timeouts, Duration expectedTimeout) {
    when(httpProxySupport.okHttpProxy(any(URI.class))).thenReturn(Optional.empty());

    final var clientBuilder = spy(AnthropicOkHttpClient.builder());
    try (MockedStatic<AnthropicOkHttpClient> clientMock =
        mockStatic(AnthropicOkHttpClient.class, Answers.CALLS_REAL_METHODS)) {
      clientMock.when(AnthropicOkHttpClient::builder).thenReturn(clientBuilder);

      final ChatModel api = factory.create(apiConfig(MODEL_ID, timeouts));
      verify(clientBuilder).timeout(expectedTimeout);
      api.close();
    }
  }

  static Stream<Arguments> timeoutConfigurations() {
    return Stream.of(
        Arguments.of(new TimeoutConfiguration(Duration.ofSeconds(45)), Duration.ofSeconds(45)),
        Arguments.of(null, Duration.ofMinutes(3)),
        Arguments.of(new TimeoutConfiguration(null), Duration.ofMinutes(3)),
        Arguments.of(new TimeoutConfiguration(Duration.ZERO), Duration.ofMinutes(3)));
  }

  @ParameterizedTest
  @MethodSource("targetHosts")
  void createAppliesNoProxyWhenTargetHostIsNonProxyHost(
      AnthropicChatModelConfiguration config, String targetHost) {
    final ProxyConfiguration proxyConfiguration =
        scheme ->
            Optional.of(
                new ProxyDetails(
                    ProxyConfiguration.SCHEME_HTTP, "proxy.example.com", 8080, null, null));
    final var realHttpProxySupport = new AgenticAiHttpProxySupport(proxyConfiguration);
    when(httpProxySupport.okHttpProxy(any(URI.class)))
        .thenAnswer(
            invocation -> realHttpProxySupport.okHttpProxy(invocation.getArgument(0, URI.class)));

    final var clientBuilder = spy(AnthropicOkHttpClient.builder());
    try (MockedStatic<AnthropicOkHttpClient> clientMock =
            mockStatic(AnthropicOkHttpClient.class, Answers.CALLS_REAL_METHODS);
        MockedStatic<NonProxyHosts> nonProxyHostsMock = mockStatic(NonProxyHosts.class)) {
      clientMock.when(AnthropicOkHttpClient::builder).thenReturn(clientBuilder);
      nonProxyHostsMock.when(() -> NonProxyHosts.isNonProxyHost(targetHost)).thenReturn(true);

      final ChatModel api = factory.create(config);
      verify(clientBuilder, never()).proxy(any(Proxy.class));
      api.close();
    }
  }

  static Stream<Arguments> targetHosts() {
    final var staticCredentials =
        new AwsAuthentication.AwsStaticCredentialsAuthentication("AKIA", "secret");
    return Stream.of(
        Arguments.of(apiConfig(MODEL_ID), "api.anthropic.com"),
        Arguments.of(
            new AnthropicChatModelConfiguration(
                new AnthropicConnection(
                    new AnthropicApiBackend(
                        new AnthropicApiBackend.AnthropicApi(
                            "sk-ant-test",
                            "https://anthropic.internal.example.com",
                            null,
                            null,
                            null)),
                    new AnthropicModel(MODEL_ID, null),
                    null)),
            "anthropic.internal.example.com"),
        Arguments.of(customConfig(MODEL_ID), "custom.example.com"),
        Arguments.of(
            bedrockConfig(MODEL_ID, staticCredentials), "bedrock-mantle.eu-central-1.api.aws"),
        Arguments.of(
            new AnthropicChatModelConfiguration(
                new AnthropicConnection(
                    new AnthropicAwsBedrockMantleBackend(
                        new AnthropicAwsBedrockMantleBackend.AwsBedrockMantleBackend(
                            "eu-central-1",
                            "https://bedrock.internal.example.com/anthropic",
                            staticCredentials,
                            null,
                            null,
                            null)),
                    new AnthropicModel(MODEL_ID, null),
                    null)),
            "bedrock.internal.example.com"),
        Arguments.of(
            foundryConfig(MODEL_ID, new FoundryAuthentication.ApiKeyAuthentication("foundry-key")),
            "your-resource.services.ai.azure.com"));
  }

  private static AnthropicChatModelConfiguration apiConfig(String modelId) {
    return apiConfig(modelId, null);
  }

  private static AnthropicChatModelConfiguration apiConfig(
      String modelId, TimeoutConfiguration timeouts) {
    return new AnthropicChatModelConfiguration(
        new AnthropicConnection(
            new AnthropicApiBackend(
                new AnthropicApiBackend.AnthropicApi("sk-ant-test", null, null, null, null)),
            new AnthropicModel(modelId, null),
            timeouts));
  }

  private static AnthropicChatModelConfiguration customConfig(String modelId) {
    return new AnthropicChatModelConfiguration(
        new AnthropicConnection(
            new AnthropicCustomBackend(
                new AnthropicCustomBackend.CustomBackend(
                    "https://custom.example.com", null, null, null, new NoAuthentication())),
            new AnthropicModel(modelId, null),
            null));
  }

  private static AnthropicChatModelConfiguration bedrockConfig(
      String modelId, AwsAuthentication authentication) {
    return new AnthropicChatModelConfiguration(
        new AnthropicConnection(
            new AnthropicAwsBedrockMantleBackend(
                new AnthropicAwsBedrockMantleBackend.AwsBedrockMantleBackend(
                    "eu-central-1", null, authentication, null, null, null)),
            new AnthropicModel(modelId, null),
            null));
  }

  private static AnthropicChatModelConfiguration foundryConfig(
      String modelId, FoundryAuthentication authentication) {
    return new AnthropicChatModelConfiguration(
        new AnthropicConnection(
            new AnthropicFoundryBackend(
                new AnthropicFoundryBackend.FoundryBackend(
                    "https://your-resource.services.ai.azure.com",
                    authentication,
                    null,
                    null,
                    null)),
            new AnthropicModel(modelId, null),
            null));
  }
}
