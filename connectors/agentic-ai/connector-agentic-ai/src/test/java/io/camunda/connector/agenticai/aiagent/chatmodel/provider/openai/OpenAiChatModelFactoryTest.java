/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai;

import static io.camunda.connector.agenticai.aiagent.model.request.v2.OpenAiChatModelConfiguration.OPENAI_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import io.camunda.connector.agenticai.aiagent.chatmodel.ChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.ChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.azure.EntraIdTokenCredentialFactory;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.azure.FoundryCredentialResolver;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsContentChunkStrategy;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsContentDialect;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsResponseConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsStrategy;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsStreamAssembler;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.responses.OpenAiResponsesRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.responses.OpenAiResponsesResponseConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.responses.OpenAiResponsesStrategy;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.responses.OpenAiResponsesStreamAssembler;
import io.camunda.connector.agenticai.aiagent.model.request.v1.shared.TimeoutConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.v2.CustomProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.v2.FoundryAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.v2.OpenAiChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.v2.OpenAiChatModelConfiguration.OpenAiApi.OpenAiCompletionsApi;
import io.camunda.connector.agenticai.aiagent.model.request.v2.OpenAiChatModelConfiguration.OpenAiApi.OpenAiCompletionsApi.CompletionsParameters;
import io.camunda.connector.agenticai.aiagent.model.request.v2.OpenAiChatModelConfiguration.OpenAiApi.OpenAiResponsesApi;
import io.camunda.connector.agenticai.aiagent.model.request.v2.OpenAiChatModelConfiguration.OpenAiApi.OpenAiResponsesApi.ResponsesParameters;
import io.camunda.connector.agenticai.aiagent.model.request.v2.OpenAiChatModelConfiguration.OpenAiBackend.OpenAiApiBackend;
import io.camunda.connector.agenticai.aiagent.model.request.v2.OpenAiChatModelConfiguration.OpenAiBackend.OpenAiApiBackend.OpenAiApiConnection;
import io.camunda.connector.agenticai.aiagent.model.request.v2.OpenAiChatModelConfiguration.OpenAiBackend.OpenAiCustomBackend;
import io.camunda.connector.agenticai.aiagent.model.request.v2.OpenAiChatModelConfiguration.OpenAiBackend.OpenAiCustomBackend.CustomBackend;
import io.camunda.connector.agenticai.aiagent.model.request.v2.OpenAiChatModelConfiguration.OpenAiBackend.OpenAiFoundryBackend;
import io.camunda.connector.agenticai.aiagent.model.request.v2.OpenAiChatModelConfiguration.OpenAiBackend.OpenAiFoundryBackend.FoundryBackend;
import io.camunda.connector.agenticai.aiagent.model.request.v2.OpenAiChatModelConfiguration.OpenAiModel;
import io.camunda.connector.agenticai.aiagent.model.request.v2.OpenAiCustomEndpointAuthentication.ApiKeyAuthentication;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties.ChatModelProperties;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.ApiProperties;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.AzureProperties;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.AzureProperties.CredentialCacheProperties;
import io.camunda.connector.agenticai.common.AgenticAiHttpProxySupport;
import io.camunda.connector.api.error.ConnectorInputException;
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
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Answers;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OpenAiChatModelFactoryTest {

  private static final String MODEL_ID = "gpt-5.5";

  @Mock private AgenticAiHttpProxySupport httpProxySupport;
  @Mock private OAuthClientCredentialsTokenResolver oAuthClientCredentialsTokenResolver;

  private final ObjectMapper objectMapper = new ObjectMapper();

  private final ChatModelProperties chatModelProperties =
      new ChatModelProperties(
          new ApiProperties(Duration.ofMinutes(3)),
          new AzureProperties(new CredentialCacheProperties(true, 100L, Duration.ofMinutes(10))));

  private OpenAiChatModelFactory factory;

  @BeforeEach
  void setUp() {
    final var contentConverter = new OpenAiContentConverter(objectMapper);
    factory =
        new OpenAiChatModelFactory(
            chatModelProperties,
            httpProxySupport,
            new OpenAiCompletionsStrategy(
                new OpenAiCompletionsRequestConverter(
                    OPENAI_ID,
                    contentConverter,
                    OpenAiCompletionsContentChunkStrategy.openAi(objectMapper),
                    objectMapper,
                    OpenAiCompletionsContentDialect.none()),
                new OpenAiCompletionsResponseConverter(
                    OPENAI_ID, objectMapper, OpenAiCompletionsContentDialect.none()),
                OpenAiCompletionsStreamAssembler.accumulating()),
            new OpenAiResponsesStrategy(
                new OpenAiResponsesRequestConverter(contentConverter, objectMapper),
                new OpenAiResponsesResponseConverter(objectMapper),
                OpenAiResponsesStreamAssembler.accumulating()),
            new FoundryCredentialResolver(
                new EntraIdTokenCredentialFactory(
                    httpProxySupport,
                    new CredentialCacheProperties(true, 100L, Duration.ofMinutes(10)))),
            oAuthClientCredentialsTokenResolver);
  }

  @Test
  void supportsOnlyOpenAiConfiguration() {
    assertThat(factory.supports(responsesApiConfig(MODEL_ID))).isTrue();

    final ChatModelConfiguration otherProvider =
        new CustomProviderConfiguration("some-custom-provider", MODEL_ID, Map.of());
    assertThat(factory.supports(otherProvider)).isFalse();
  }

  @ParameterizedTest
  @MethodSource("configs")
  void createBuildsWorkingApi(OpenAiChatModelConfiguration config) {
    when(httpProxySupport.okHttpProxy(any(URI.class))).thenReturn(Optional.empty());

    final ChatModel api = factory.create(config);

    assertThat(api).isNotNull().isInstanceOf(OpenAiChatModel.class);
    api.close();
  }

  static Stream<OpenAiChatModelConfiguration> configs() {
    return Stream.of(
        responsesApiConfig(MODEL_ID),
        customConfig(MODEL_ID),
        completionsApiConfig(MODEL_ID),
        foundryApiKeyConfig(MODEL_ID),
        foundryClientCredentialsConfig(MODEL_ID),
        foundryManagedIdentityConfig(MODEL_ID));
  }

  @ParameterizedTest
  @MethodSource("timeoutConfigurations")
  void appliesDerivedTimeoutToClient(TimeoutConfiguration timeouts, Duration expectedTimeout) {
    when(httpProxySupport.okHttpProxy(any(URI.class))).thenReturn(Optional.empty());

    final var clientBuilder = spy(OpenAIOkHttpClient.builder());
    try (MockedStatic<OpenAIOkHttpClient> clientMock =
        mockStatic(OpenAIOkHttpClient.class, Answers.CALLS_REAL_METHODS)) {
      clientMock.when(OpenAIOkHttpClient::builder).thenReturn(clientBuilder);

      final ChatModel api = factory.create(responsesApiConfig(MODEL_ID, timeouts));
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
      OpenAiChatModelConfiguration config, String targetHost) {
    final ProxyConfiguration proxyConfiguration =
        scheme ->
            Optional.of(
                new ProxyDetails(
                    ProxyConfiguration.SCHEME_HTTP, "proxy.example.com", 8080, null, null));
    final var realHttpProxySupport = new AgenticAiHttpProxySupport(proxyConfiguration);
    when(httpProxySupport.okHttpProxy(any(URI.class)))
        .thenAnswer(
            invocation -> realHttpProxySupport.okHttpProxy(invocation.getArgument(0, URI.class)));

    final var clientBuilder = spy(OpenAIOkHttpClient.builder());
    try (MockedStatic<OpenAIOkHttpClient> clientMock =
            mockStatic(OpenAIOkHttpClient.class, Answers.CALLS_REAL_METHODS);
        MockedStatic<NonProxyHosts> nonProxyHostsMock = mockStatic(NonProxyHosts.class)) {
      clientMock.when(OpenAIOkHttpClient::builder).thenReturn(clientBuilder);
      nonProxyHostsMock.when(() -> NonProxyHosts.isNonProxyHost(targetHost)).thenReturn(true);

      final ChatModel api = factory.create(config);
      verify(clientBuilder, never()).proxy(any(Proxy.class));
      api.close();
    }
  }

  static Stream<Arguments> targetHosts() {
    return Stream.of(
        Arguments.of(responsesApiConfig(MODEL_ID), "api.openai.com"),
        Arguments.of(
            new OpenAiChatModelConfiguration(
                new OpenAiChatModelConfiguration.OpenAiConnection(
                    new OpenAiResponsesApi(new ResponsesParameters(null, null, null, null)),
                    new OpenAiApiBackend(
                        new OpenAiApiConnection(
                            "sk-openai-test",
                            null,
                            null,
                            "https://openai.internal.example.com/v1",
                            null,
                            null,
                            null)),
                    new OpenAiModel(MODEL_ID),
                    null)),
            "openai.internal.example.com"),
        Arguments.of(customConfig(MODEL_ID), "custom.example.com"),
        Arguments.of(foundryApiKeyConfig(MODEL_ID), "foundry-test.openai.azure.com"));
  }

  private static OpenAiChatModelConfiguration responsesApiConfig(String modelId) {
    return responsesApiConfig(modelId, null);
  }

  private static OpenAiChatModelConfiguration responsesApiConfig(
      String modelId, TimeoutConfiguration timeouts) {
    return new OpenAiChatModelConfiguration(
        new OpenAiChatModelConfiguration.OpenAiConnection(
            new OpenAiResponsesApi(new ResponsesParameters(null, null, null, null)),
            new OpenAiApiBackend(
                new OpenAiApiConnection("sk-openai-test", null, null, null, null, null, null)),
            new OpenAiModel(modelId),
            timeouts));
  }

  private static OpenAiChatModelConfiguration completionsApiConfig(String modelId) {
    return new OpenAiChatModelConfiguration(
        new OpenAiChatModelConfiguration.OpenAiConnection(
            new OpenAiCompletionsApi(new CompletionsParameters(null, null, null, null)),
            new OpenAiApiBackend(
                new OpenAiApiConnection("sk-openai-test", null, null, null, null, null, null)),
            new OpenAiModel(modelId),
            null));
  }

  private static OpenAiChatModelConfiguration customConfig(String modelId) {
    return new OpenAiChatModelConfiguration(
        new OpenAiChatModelConfiguration.OpenAiConnection(
            new OpenAiResponsesApi(new ResponsesParameters(null, null, null, null)),
            new OpenAiCustomBackend(
                new CustomBackend(
                    "https://custom.example.com",
                    null,
                    null,
                    null,
                    new ApiKeyAuthentication("sk-custom-test"))),
            new OpenAiModel(modelId),
            null));
  }

  private static OpenAiChatModelConfiguration foundryApiKeyConfig(String modelId) {
    return foundryConfig(
        modelId, new FoundryAuthentication.ApiKeyAuthentication("foundry-secret-test"));
  }

  private static OpenAiChatModelConfiguration foundryClientCredentialsConfig(String modelId) {
    return foundryConfig(
        modelId,
        new FoundryAuthentication.ClientCredentialsAuthentication(
            "client-test", "secret-test", "tenant-test", null, null));
  }

  private static OpenAiChatModelConfiguration foundryManagedIdentityConfig(String modelId) {
    return foundryConfig(
        modelId, new FoundryAuthentication.ManagedIdentityAuthentication(null, null));
  }

  private static OpenAiChatModelConfiguration foundryConfig(
      String modelId, FoundryAuthentication authentication) {
    return new OpenAiChatModelConfiguration(
        new OpenAiChatModelConfiguration.OpenAiConnection(
            new OpenAiResponsesApi(new ResponsesParameters(null, null, null, null)),
            new OpenAiFoundryBackend(
                new FoundryBackend(
                    "https://foundry-test.openai.azure.com",
                    null,
                    authentication,
                    null,
                    null,
                    null)),
            new OpenAiModel(modelId),
            null));
  }

  @ParameterizedTest
  @MethodSource("endpointsToNormalize")
  void unifiedEndpointAppendsOpenaiV1WhenMissing(String endpoint, String expected) {
    assertThat(OpenAiChatModelFactory.unifiedEndpoint(endpoint)).isEqualTo(expected);
  }

  static Stream<Arguments> endpointsToNormalize() {
    return Stream.of(
        Arguments.of(
            "https://my-resource.openai.azure.com",
            "https://my-resource.openai.azure.com/openai/v1"),
        Arguments.of(
            "https://my-resource.services.ai.azure.com",
            "https://my-resource.services.ai.azure.com/openai/v1"),
        Arguments.of(
            "https://my-resource.openai.azure.com/",
            "https://my-resource.openai.azure.com/openai/v1"),
        Arguments.of(
            "https://my-resource.openai.azure.com/openai/v1",
            "https://my-resource.openai.azure.com/openai/v1"),
        Arguments.of(
            "https://my-resource.openai.azure.com//",
            "https://my-resource.openai.azure.com/openai/v1"),
        Arguments.of(
            "https://my-resource.openai.azure.com/openai/v1//",
            "https://my-resource.openai.azure.com/openai/v1"),
        Arguments.of(
            "https://my-resource.openai.azure.com/openai/v1/",
            "https://my-resource.openai.azure.com/openai/v1"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "https://my-resource.openai.azure.com?api-version=2025-03-01-preview",
        "https://my-resource.openai.azure.com/openai/v1?token=a%26b",
        "https://my-resource.openai.azure.com#fragment",
        "https://my-resource.openai.azure.com/openai/v1?foo=bar#frag"
      })
  void unifiedEndpointRejectsQueryOrFragment(String endpoint) {
    // The openai-java SDK appends the service path directly onto the base URL string, so a query or
    // fragment on the endpoint would strand the path segment inside it -- reject rather than carry
    // it through. Request query parameters belong on the backend's dedicated queryParameters field.
    assertThatThrownBy(() -> OpenAiChatModelFactory.unifiedEndpoint(endpoint))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("query string or fragment");
  }
}
