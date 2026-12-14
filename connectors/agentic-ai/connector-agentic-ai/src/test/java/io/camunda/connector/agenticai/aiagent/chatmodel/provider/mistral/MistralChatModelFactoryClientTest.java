/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.mistral;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static io.camunda.connector.agenticai.aiagent.model.request.v2.MistralChatModelConfiguration.MISTRAL_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import io.camunda.connector.agenticai.aiagent.agent.AgentErrorCodes;
import io.camunda.connector.agenticai.aiagent.chatmodel.ChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.ChatRequest;
import io.camunda.connector.agenticai.aiagent.chatmodel.ContextWindowExceededException;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.OpenAiContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsResponseConverter;
import io.camunda.connector.agenticai.aiagent.memory.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.model.request.PromptConfiguration.SystemPromptConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.PromptConfiguration.UserPromptConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.v2.MistralChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.v2.MistralChatModelConfiguration.MistralBackend;
import io.camunda.connector.agenticai.aiagent.model.request.v2.MistralChatModelConfiguration.MistralBackend.MistralApiBackend;
import io.camunda.connector.agenticai.aiagent.model.request.v2.MistralChatModelConfiguration.MistralBackend.MistralApiBackend.MistralApiConnection;
import io.camunda.connector.agenticai.aiagent.model.request.v2.MistralChatModelConfiguration.MistralBackend.MistralCustomBackend;
import io.camunda.connector.agenticai.aiagent.model.request.v2.MistralChatModelConfiguration.MistralBackend.MistralCustomBackend.CustomBackend;
import io.camunda.connector.agenticai.aiagent.model.request.v2.MistralChatModelConfiguration.MistralConnection;
import io.camunda.connector.agenticai.aiagent.model.request.v2.MistralChatModelConfiguration.MistralModel;
import io.camunda.connector.agenticai.aiagent.model.request.v2.OAuthClientCredentialsAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.v2.OpenAiCustomEndpointAuthentication.ApiKeyAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.v2.OpenAiCustomEndpointAuthentication.NoAuthentication;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties.ChatModelProperties;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.ApiProperties;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.AzureProperties;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.AzureProperties.CredentialCacheProperties;
import io.camunda.connector.agenticai.common.AgenticAiHttpProxySupport;
import io.camunda.connector.agenticai.common.FakeProxyServer;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import io.camunda.connector.http.client.proxy.NonProxyHosts;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import uk.org.webcompere.systemstubs.environment.EnvironmentVariables;
import uk.org.webcompere.systemstubs.jupiter.SystemStub;
import uk.org.webcompere.systemstubs.jupiter.SystemStubsExtension;
import uk.org.webcompere.systemstubs.properties.SystemProperties;

/**
 * Exercises {@link MistralChatModelFactory}'s client-construction and proxy wiring through its
 * public surface ({@link MistralChatModelFactory#create} + {@link ChatModel#execute}), the same way
 * {@code OpenAiChatModelFactoryClientTest} does for the OpenAI provider: the built {@link
 * ChatModel} issues a real (WireMock-backed) request, and assertions verify what actually went over
 * the wire. HTTP proxy support is mandatory for this provider (camunda/connectors#8052), so the
 * proxy tests below are not optional coverage.
 */
@WireMockTest
@ExtendWith(SystemStubsExtension.class)
class MistralChatModelFactoryClientTest {

  @SystemStub
  private SystemProperties systemProperties = new SystemProperties().remove("http.nonProxyHosts");

  @SystemStub
  private EnvironmentVariables environmentVariables =
      new EnvironmentVariables().remove(NonProxyHosts.CONNECTOR_HTTP_NON_PROXY_HOSTS_ENV_VAR);

  private static final String MODEL_ID = "mistral-medium-latest";

  /**
   * Minimal Mistral/OpenAI-shaped Chat Completions streaming (SSE) response: a role/content delta
   * chunk followed by a finish_reason chunk, terminated by the {@code [DONE]} sentinel -- {@link
   * MistralChatModel} always drives {@code createStreaming()}, so a plain buffered JSON body isn't
   * accepted by the vendor SDK's {@code ChatCompletionAccumulator}.
   */
  private static final String COMPLETIONS_SSE_RESPONSE_BODY =
      """
      data: {"id":"chatcmpl_123","object":"chat.completion.chunk","created":0,"model":"mistral-medium-latest","choices":[{"index":0,"delta":{"role":"assistant","content":"hi"},"finish_reason":null}]}

      data: {"id":"chatcmpl_123","object":"chat.completion.chunk","created":0,"model":"mistral-medium-latest","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

      data: [DONE]

      """;

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final AgenticAiHttpProxySupport httpProxySupport = mock(AgenticAiHttpProxySupport.class);
  private final ChatModelProperties chatModelProperties =
      new ChatModelProperties(
          new ApiProperties(Duration.ofMinutes(3)),
          new AzureProperties(new CredentialCacheProperties(true, 100L, Duration.ofMinutes(10))));

  @BeforeEach
  void setUp() {
    when(httpProxySupport.okHttpProxy(any(URI.class))).thenReturn(Optional.empty());
    stubFor(
        post(urlPathMatching(".*/chat/completions"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "text/event-stream")
                    .withBody(COMPLETIONS_SSE_RESPONSE_BODY)));
  }

  @Test
  void appliesApiKeyAsBearerAuthorizationHeader(WireMockRuntimeInfo wireMock) {
    executeAgainst(
        new MistralApiBackend(
            new MistralApiConnection(
                "mistral-secret-key", wireMock.getHttpBaseUrl(), null, null, null)));

    verify(
        postRequestedFor(urlPathEqualTo("/chat/completions"))
            .withHeader("Authorization", equalTo("Bearer mistral-secret-key")));
  }

  @Test
  void usesConfiguredEndpointOverride(WireMockRuntimeInfo wireMock) {
    executeAgainst(
        new MistralApiBackend(
            new MistralApiConnection(
                "mistral-secret-key", wireMock.getHttpBaseUrl(), null, null, null)));

    verify(postRequestedFor(urlPathEqualTo("/chat/completions")));
  }

  @Test
  void appliesHiddenHeadersAndQueryParameters(WireMockRuntimeInfo wireMock) {
    executeAgainst(
        new MistralApiBackend(
            new MistralApiConnection(
                "mistral-secret-key",
                wireMock.getHttpBaseUrl(),
                Map.of("X-Custom-Header", "header-value"),
                Map.of("custom-query-param", "query-value"),
                null)));

    verify(
        postRequestedFor(urlPathEqualTo("/chat/completions"))
            .withHeader("X-Custom-Header", equalTo("header-value"))
            .withQueryParam("custom-query-param", equalTo("query-value")));
  }

  @Test
  void usesConfiguredBaseUrlForCustomBackend(WireMockRuntimeInfo wireMock) {
    executeAgainst(
        new MistralCustomBackend(
            new CustomBackend(
                wireMock.getHttpBaseUrl(),
                null,
                null,
                null,
                new ApiKeyAuthentication("custom-secret-key"))));

    verify(
        postRequestedFor(urlPathEqualTo("/chat/completions"))
            .withHeader("Authorization", equalTo("Bearer custom-secret-key")));
  }

  @Test
  void customBackendWithNoAuthenticationSendsNoAuthorizationHeader(WireMockRuntimeInfo wireMock) {
    executeAgainst(
        new MistralCustomBackend(
            new CustomBackend(
                wireMock.getHttpBaseUrl(), null, null, null, new NoAuthentication())));

    verify(
        postRequestedFor(urlPathEqualTo("/chat/completions"))
            .withHeader("Authorization", absent()));
  }

  @Test
  void customBackendWithNoAuthenticationAndCustomAuthorizationHeaderSendsCustomHeader(
      WireMockRuntimeInfo wireMock) {
    executeAgainst(
        new MistralCustomBackend(
            new CustomBackend(
                wireMock.getHttpBaseUrl(),
                Map.of("Authorization", "Bearer explicit-custom-value"),
                null,
                null,
                new NoAuthentication())));

    verify(
        postRequestedFor(urlPathEqualTo("/chat/completions"))
            .withHeader("Authorization", equalTo("Bearer explicit-custom-value")));
  }

  @Test
  void customBackendAppliesHeadersAndQueryParameters(WireMockRuntimeInfo wireMock) {
    executeAgainst(
        new MistralCustomBackend(
            new CustomBackend(
                wireMock.getHttpBaseUrl(),
                Map.of("X-Custom-Header", "header-value"),
                Map.of("custom-query-param", "query-value"),
                null,
                new ApiKeyAuthentication("custom-secret-key"))));

    verify(
        postRequestedFor(urlPathEqualTo("/chat/completions"))
            .withHeader("X-Custom-Header", equalTo("header-value"))
            .withQueryParam("custom-query-param", equalTo("query-value")));
  }

  @Test
  void customBackendResolvesOAuthClientCredentialsBearerToken(WireMockRuntimeInfo wireMock) {
    stubFor(
        post(urlPathEqualTo("/oauth/token"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        """
                        {
                          "access_token": "oauth-access-token",
                          "expires_in": 3600
                        }
                        """)));

    executeAgainst(
        new MistralCustomBackend(
            new CustomBackend(
                wireMock.getHttpBaseUrl(),
                null,
                null,
                null,
                new OAuthClientCredentialsAuthentication(
                    wireMock.getHttpBaseUrl() + "/oauth/token",
                    "client-123",
                    "secret-123",
                    null,
                    OAuthClientCredentialsAuthentication.ClientAuthenticationMethod
                        .BASIC_AUTH_HEADER,
                    null))));

    verify(
        postRequestedFor(urlPathEqualTo("/chat/completions"))
            .withHeader("Authorization", equalTo("Bearer oauth-access-token")));
  }

  @Test
  void appliesConfiguredProxyToBuiltClient() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, COMPLETIONS_SSE_RESPONSE_BODY)) {
      final var realHttpProxySupport =
          new AgenticAiHttpProxySupport(fakeProxy.toProxyConfiguration());

      // the target host is a non-routable address (RFC 5737 TEST-NET-1): reaching it directly
      // would hang/fail, so a successful response here proves the request actually went through
      // the configured proxy rather than straight to the (unreachable) target.
      executeAgainst(
          realHttpProxySupport,
          new MistralApiBackend(
              new MistralApiConnection(
                  "mistral-secret-key", "http://192.0.2.1:1", null, null, null)));

      assertThat(fakeProxy.lastRequestLine()).contains("192.0.2.1");
    }
  }

  @Test
  void appliesProxyCredentialsViaProxyAuthenticator() throws Exception {
    try (var fakeProxy =
        new FakeProxyServer("proxyuser", "proxypass", COMPLETIONS_SSE_RESPONSE_BODY)) {
      final var realHttpProxySupport =
          new AgenticAiHttpProxySupport(fakeProxy.toProxyConfiguration());

      executeAgainst(
          realHttpProxySupport,
          new MistralApiBackend(
              new MistralApiConnection(
                  "mistral-secret-key", "http://192.0.2.1:1", null, null, null)));

      assertThat(fakeProxy.lastProxyAuthorizationHeader())
          .isEqualTo(
              "Basic "
                  + Base64.getEncoder()
                      .encodeToString("proxyuser:proxypass".getBytes(StandardCharsets.UTF_8)));
    }
  }

  private void executeAgainst(MistralBackend backend) {
    executeAgainst(httpProxySupport, backend);
  }

  @Test
  void keepsProviderMessageOfNumericErrorCode(WireMockRuntimeInfo wireMock) {
    stubBadRequest("{\"error\":{\"message\":\"Provider rejected the request.\",\"code\":400}}");

    assertThatThrownBy(() -> executeAgainst(apiBackend(wireMock)))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e -> {
              assertThat(e.getErrorCode()).isEqualTo(AgentErrorCodes.ERROR_CODE_FAILED_MODEL_CALL);
              assertThat(e.getMessage())
                  .isEqualTo("Model call failed: 400: Provider rejected the request.");
            });
  }

  @Test
  void mapsStringContextLengthErrorCodeToContextWindowExceeded(WireMockRuntimeInfo wireMock) {
    stubBadRequest("{\"error\":{\"message\":\"Too long.\",\"code\":\"context_length_exceeded\"}}");

    assertThatThrownBy(() -> executeAgainst(apiBackend(wireMock)))
        .isInstanceOf(ContextWindowExceededException.class);
  }

  @Test
  void doesNotFollowRedirects(WireMockRuntimeInfo wireMock) {
    stubFor(
        post(urlPathEqualTo("/chat/completions"))
            .willReturn(aResponse().withStatus(302).withHeader("Location", "/redirect-target")));
    stubFor(
        get(urlPathEqualTo("/redirect-target"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "text/event-stream")
                    .withBody(COMPLETIONS_SSE_RESPONSE_BODY)));

    final var thrown = catchThrowable(() -> executeAgainst(apiBackend(wireMock)));

    assertThat(thrown).isNotNull();
    verify(1, postRequestedFor(urlPathEqualTo("/chat/completions")));
    verify(0, anyRequestedFor(urlPathEqualTo("/redirect-target")));
  }

  private static MistralApiBackend apiBackend(WireMockRuntimeInfo wireMock) {
    return new MistralApiBackend(
        new MistralApiConnection(
            "mistral-secret-key", wireMock.getHttpBaseUrl(), null, null, null));
  }

  private static void stubBadRequest(String errorBody) {
    stubFor(
        post(urlPathEqualTo("/chat/completions"))
            .willReturn(
                aResponse()
                    .withStatus(400)
                    .withHeader("Content-Type", "application/json")
                    .withBody(errorBody)));
  }

  private static OAuthClientCredentialsTokenResolver oAuthClientCredentialsTokenResolver() {
    return new OAuthClientCredentialsTokenResolver(
        new io.camunda.connector.http.client.authentication.OAuthService(),
        new io.camunda.connector.http.client.authentication.cacheimpl.CaffeineOAuthTokenCache(),
        new io.camunda.connector.http.client.client.apache.CustomApacheHttpClient());
  }

  private void executeAgainst(AgenticAiHttpProxySupport httpProxySupport, MistralBackend backend) {
    final var contentConverter = new OpenAiContentConverter(objectMapper);
    final var factory =
        new MistralChatModelFactory(
            chatModelProperties,
            httpProxySupport,
            new OpenAiCompletionsRequestConverter(
                MISTRAL_ID,
                contentConverter,
                new MistralDocumentUrlContentChunkStrategy(objectMapper),
                objectMapper,
                new MistralReasoningContentDialect()),
            new OpenAiCompletionsResponseConverter(
                MISTRAL_ID, objectMapper, new MistralReasoningContentDialect()),
            new MistralCompletionsStreamAssembler(),
            oAuthClientCredentialsTokenResolver());
    final var configuration =
        new MistralChatModelConfiguration(
            new MistralConnection(backend, new MistralModel(MODEL_ID), null, null));

    try (ChatModel chatModel = factory.create(configuration)) {
      chatModel.execute(new ChatRequest(executionContext(configuration), snapshot()));
    }
  }

  private static AgentExecutionContext executionContext(MistralChatModelConfiguration model) {
    final var agentConfiguration =
        new AgentConfiguration(
            model,
            new SystemPromptConfiguration("system prompt"),
            new UserPromptConfiguration("user prompt", null),
            null,
            null,
            null,
            null);

    final var executionContext = mock(AgentExecutionContext.class);
    when(executionContext.configuration()).thenReturn(agentConfiguration);
    return executionContext;
  }

  private static ConversationSnapshot snapshot() {
    return new ConversationSnapshot(List.of(), List.of());
  }
}
