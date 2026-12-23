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
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.azure.EntraIdTokenCredentialFactory;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.azure.FoundryCredentialResolver;
import io.camunda.connector.agenticai.aiagent.configuration.AgenticAiConnectorsConfigurationProperties.ChatModelProperties;
import io.camunda.connector.agenticai.aiagent.configuration.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.ApiProperties;
import io.camunda.connector.agenticai.aiagent.configuration.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.AzureProperties;
import io.camunda.connector.agenticai.aiagent.configuration.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.AzureProperties.CredentialCacheProperties;
import io.camunda.connector.agenticai.aiagent.model.chatmodel.ChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.proxy.azure.AzureHttpProxySupport;
import io.camunda.connector.agenticai.aiagent.request.shared.TimeoutConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicApiBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicAwsBedrockMantleBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicCustomBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicFoundryBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicConnection;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicCustomEndpointAuthentication.NoAuthentication;
import io.camunda.connector.agenticai.aiagent.request.v2.AwsAuthentication;
import io.camunda.connector.agenticai.aiagent.request.v2.CustomProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.FoundryAuthentication;
import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import io.camunda.connector.http.client.proxy.NonProxyHosts;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import java.net.Proxy;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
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
import uk.org.webcompere.systemstubs.environment.EnvironmentVariables;
import uk.org.webcompere.systemstubs.jupiter.SystemStub;
import uk.org.webcompere.systemstubs.jupiter.SystemStubsExtension;
import uk.org.webcompere.systemstubs.properties.SystemProperties;

@ExtendWith({MockitoExtension.class, SystemStubsExtension.class})
class AnthropicChatModelFactoryTest {

  private static final String MODEL_ID = "claude-sonnet-4-6";

  private static final ProxyConfiguration PROXY_FOR_EVERY_SCHEME =
      scheme -> Optional.of(new ProxyDetails(scheme, "proxy.example.com", 3128, null, null));

  @SystemStub private SystemProperties systemProperties;

  @SystemStub private EnvironmentVariables environmentVariables;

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
    factory = factory(httpProxySupport);
  }

  private AnthropicChatModelFactory factory(AgenticAiHttpProxySupport proxySupport) {
    return new AnthropicChatModelFactory(
        chatModelProperties,
        proxySupport,
        new AnthropicMessageRequestConverter(new AnthropicContentConverter(objectMapper)),
        new AnthropicMessageResponseConverter(objectMapper),
        oAuthClientCredentialsTokenResolver,
        new FoundryCredentialResolver(
            new EntraIdTokenCredentialFactory(
                new AzureHttpProxySupport(ProxyConfiguration.NONE),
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
    when(httpProxySupport.okHttpProxy(any())).thenReturn(Optional.empty());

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
    when(httpProxySupport.okHttpProxy(any())).thenReturn(Optional.empty());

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
    when(httpProxySupport.okHttpProxy(any())).thenReturn(Optional.empty());

    final ChatModel api =
        factory.create(
            foundryConfig(
                MODEL_ID, new FoundryAuthentication.ManagedIdentityAuthentication(null, null)));

    assertThat(api).isNotNull().isInstanceOf(AnthropicChatModel.class);
    api.close();
  }

  @Test
  void createBuildsWorkingApiForBedrockBackendWithApiKey() {
    when(httpProxySupport.okHttpProxy(any())).thenReturn(Optional.empty());

    final ChatModel api =
        factory.create(
            bedrockConfig(MODEL_ID, new AwsAuthentication.AwsApiKeyAuthentication("bedrock-key")));

    assertThat(api).isNotNull().isInstanceOf(AnthropicChatModel.class);
    api.close();
  }

  @Test
  void createBuildsWorkingApiForBedrockBackendWithDefaultCredentialsChain() {
    when(httpProxySupport.okHttpProxy(any())).thenReturn(Optional.empty());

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
    when(httpProxySupport.okHttpProxy(any())).thenReturn(Optional.empty());

    final var clientBuilder = spy(AnthropicOkHttpClient.builder());
    try (MockedStatic<AnthropicOkHttpClient> clientMock =
        mockStatic(AnthropicOkHttpClient.class, Answers.CALLS_REAL_METHODS)) {
      clientMock.when(AnthropicOkHttpClient::builder).thenReturn(clientBuilder);

      final ChatModel api = factory.create(apiConfig(MODEL_ID, timeouts));
      verify(clientBuilder).timeout(expectedTimeout);
      api.close();
    }
  }

  @ParameterizedTest
  @MethodSource("targetHosts")
  void createConnectsDirectlyWhenTheTargetHostIsANonProxyHost(
      AnthropicChatModelConfiguration config, String targetHost) {
    systemProperties.set("http.nonProxyHosts", targetHost);
    environmentVariables.remove(NonProxyHosts.CONNECTOR_HTTP_NON_PROXY_HOSTS_ENV_VAR);
    final var proxiedFactory = factory(new AgenticAiHttpProxySupport(PROXY_FOR_EVERY_SCHEME));

    final var clientBuilder = spy(AnthropicOkHttpClient.builder());
    try (MockedStatic<AnthropicOkHttpClient> clientMock =
        mockStatic(AnthropicOkHttpClient.class, Answers.CALLS_REAL_METHODS)) {
      clientMock.when(AnthropicOkHttpClient::builder).thenReturn(clientBuilder);

      try (ChatModel api = proxiedFactory.create(config)) {
        verify(clientBuilder).proxy(Proxy.NO_PROXY);
      }
    }
  }

  static Stream<Arguments> targetHosts() {
    return Stream.of(
        Arguments.of(apiConfig(MODEL_ID), "api.anthropic.com"),
        Arguments.of(customConfig(MODEL_ID), "custom.example.com"),
        Arguments.of(
            bedrockConfig(MODEL_ID, new AwsAuthentication.AwsApiKeyAuthentication("bedrock-key")),
            "bedrock-mantle.eu-central-1.api.aws"),
        Arguments.of(
            foundryConfig(MODEL_ID, new FoundryAuthentication.ApiKeyAuthentication("foundry-key")),
            "your-resource.services.ai.azure.com"));
  }

  static Stream<Arguments> timeoutConfigurations() {
    return Stream.of(
        Arguments.of(new TimeoutConfiguration(Duration.ofSeconds(45)), Duration.ofSeconds(45)),
        Arguments.of(null, Duration.ofMinutes(3)),
        Arguments.of(new TimeoutConfiguration(null), Duration.ofMinutes(3)),
        Arguments.of(new TimeoutConfiguration(Duration.ZERO), Duration.ofMinutes(3)));
  }

  private static AnthropicChatModelConfiguration apiConfig(String modelId) {
    return apiConfig(modelId, null);
  }

  private static AnthropicChatModelConfiguration apiConfig(
      String modelId, @Nullable TimeoutConfiguration timeouts) {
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
