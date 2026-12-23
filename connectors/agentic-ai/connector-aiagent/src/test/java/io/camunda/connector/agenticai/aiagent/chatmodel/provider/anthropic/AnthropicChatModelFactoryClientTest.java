/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import io.camunda.connector.agenticai.aiagent.agent.AgentErrorCodes;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatModel;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatRequest;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.azure.EntraIdTokenCredentialFactory;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.azure.FoundryCredentialResolver;
import io.camunda.connector.agenticai.aiagent.configuration.AgenticAiConnectorsConfigurationProperties.ChatModelProperties;
import io.camunda.connector.agenticai.aiagent.configuration.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.ApiProperties;
import io.camunda.connector.agenticai.aiagent.configuration.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.AzureProperties;
import io.camunda.connector.agenticai.aiagent.configuration.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.AzureProperties.CredentialCacheProperties;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.model.request.PromptConfiguration.SystemPromptConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.PromptConfiguration.UserPromptConfiguration;
import io.camunda.connector.agenticai.aiagent.proxy.azure.AzureHttpProxySupport;
import io.camunda.connector.agenticai.aiagent.request.shared.TimeoutConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicApiBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicAwsBedrockMantleBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicCustomBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicFoundryBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicConnection;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicCustomEndpointAuthentication.ApiKeyAuthentication;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicCustomEndpointAuthentication.NoAuthentication;
import io.camunda.connector.agenticai.aiagent.request.v2.AwsAuthentication;
import io.camunda.connector.agenticai.aiagent.request.v2.FoundryAuthentication;
import io.camunda.connector.agenticai.aiagent.request.v2.OAuthClientCredentialsAuthentication;
import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Exercises {@link AnthropicChatModelFactory}'s {@code custom}-backend and proxy wiring through its
 * public surface ({@link AnthropicChatModelFactory#create} + {@link ChatModel#execute}) rather than
 * reaching into the private client-building internals: the built {@link ChatModel} issues a real
 * (WireMock-backed) request, and assertions verify what actually went over the wire.
 *
 * <p>The {@code anthropic-api} backend normally targets the production Anthropic base URL; its
 * hidden {@code endpoint} override is exercised here the same way as the {@code custom} backend's
 * endpoint.
 */
@WireMockTest
class AnthropicChatModelFactoryClientTest {

  private static final String MODEL_ID = "claude-sonnet-4-6";

  /*
   * Minimal Anthropic Messages streaming (SSE) response: message_start -> one text block -> a
   * message_delta/stop_reason -> message_stop. AnthropicChatModel always drives
   * createStreaming(), so a plain buffered JSON body (as a non-streaming stub would return) isn't
   * accepted by the vendor SDK's MessageAccumulator.
   */
  private static final String SSE_RESPONSE_BODY =
      """
      event: message_start
      data: {"type":"message_start","message":{"id":"msg_test","type":"message","role":"assistant","model":"claude-sonnet-4-6","content":[],"stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":1,"output_tokens":0}}}

      event: content_block_start
      data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}

      event: content_block_delta
      data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"hi"}}

      event: content_block_stop
      data: {"type":"content_block_stop","index":0}

      event: message_delta
      data: {"type":"message_delta","delta":{"stop_reason":"end_turn","stop_sequence":null},"usage":{"output_tokens":1}}

      event: message_stop
      data: {"type":"message_stop"}

      """;

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final AgenticAiHttpProxySupport httpProxySupport = mock(AgenticAiHttpProxySupport.class);
  private final ChatModelProperties chatModelProperties =
      new ChatModelProperties(
          new ApiProperties(Duration.ofMinutes(3)),
          new AzureProperties(new CredentialCacheProperties(true, 100L, Duration.ofMinutes(10))));

  @BeforeEach
  void setUp() {
    when(httpProxySupport.okHttpProxy(any())).thenReturn(Optional.empty());
    stubFor(
        post(urlPathMatching(".*/v1/messages"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "text/event-stream")
                    .withBody(SSE_RESPONSE_BODY)));
  }

  @Test
  void apiBackendHiddenEndpointOverrideRedirectsRequestAndKeepsApiKeyHeader(
      WireMockRuntimeInfo wireMock) {
    executeAgainst(
        new AnthropicApiBackend(
            new AnthropicApiBackend.AnthropicApi(
                "anthropic-api-secret-key", wireMock.getHttpBaseUrl(), null, null, null)));

    verify(
        postRequestedFor(urlPathEqualTo("/v1/messages"))
            .withHeader("x-api-key", equalTo("anthropic-api-secret-key")));
  }

  @Test
  void apiBackendHiddenExtensionsAreMergedOntoTheRequest(WireMockRuntimeInfo wireMock) {
    executeAgainst(
        new AnthropicApiBackend(
            new AnthropicApiBackend.AnthropicApi(
                "anthropic-api-secret-key",
                wireMock.getHttpBaseUrl(),
                Map.of("X-Hidden-Header", "hidden-value"),
                Map.of("hidden-param", "hidden-value"),
                Map.of("hidden_field", "hidden_value"))));

    verify(
        postRequestedFor(urlPathEqualTo("/v1/messages"))
            .withHeader("X-Hidden-Header", equalTo("hidden-value"))
            .withQueryParam("hidden-param", equalTo("hidden-value"))
            .withRequestBody(matchingJsonPath("$.hidden_field", equalTo("hidden_value"))));
  }

  @Test
  void customBackendUsesEndpointAndApiKeyAuthentication(WireMockRuntimeInfo wireMock) {
    executeAgainst(
        new AnthropicCustomBackend(
            new AnthropicCustomBackend.CustomBackend(
                wireMock.getHttpBaseUrl(),
                null,
                null,
                null,
                new ApiKeyAuthentication("custom-secret-key"))));

    verify(
        postRequestedFor(urlPathEqualTo("/v1/messages"))
            .withHeader("x-api-key", equalTo("custom-secret-key")));
  }

  @Test
  void customBackendWithNoAuthenticationSendsNoApiKeyHeader(WireMockRuntimeInfo wireMock) {
    executeAgainst(
        new AnthropicCustomBackend(
            new AnthropicCustomBackend.CustomBackend(
                wireMock.getHttpBaseUrl(), null, null, null, new NoAuthentication())));

    verify(postRequestedFor(urlPathEqualTo("/v1/messages")).withoutHeader("x-api-key"));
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
        new AnthropicCustomBackend(
            new AnthropicCustomBackend.CustomBackend(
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
        postRequestedFor(urlPathEqualTo("/v1/messages"))
            .withHeader("Authorization", equalTo("Bearer oauth-access-token"))
            .withoutHeader("x-api-key"));
  }

  @Test
  void foundryBackendUsesEndpointAndApiKeyHeader(WireMockRuntimeInfo wireMock) {
    executeAgainst(
        new AnthropicFoundryBackend(
            new AnthropicFoundryBackend.FoundryBackend(
                // FoundryBackend appends "/anthropic/v1/messages", matched by setUp()'s pattern.
                wireMock.getHttpBaseUrl(),
                new FoundryAuthentication.ApiKeyAuthentication("foundry-secret-key"),
                null,
                null,
                null)));

    verify(
        postRequestedFor(urlPathEqualTo("/anthropic/v1/messages"))
            .withHeader("x-api-key", equalTo("foundry-secret-key")));
  }

  @Test
  void foundryBackendHiddenExtensionsAreMergedOntoTheRequest(WireMockRuntimeInfo wireMock) {
    executeAgainst(
        new AnthropicFoundryBackend(
            new AnthropicFoundryBackend.FoundryBackend(
                wireMock.getHttpBaseUrl(),
                new FoundryAuthentication.ApiKeyAuthentication("foundry-secret-key"),
                Map.of("X-Hidden-Header", "hidden-value"),
                Map.of("hidden-param", "hidden-value"),
                Map.of("hidden_field", "hidden_value"))));

    verify(
        postRequestedFor(urlPathEqualTo("/anthropic/v1/messages"))
            .withHeader("X-Hidden-Header", equalTo("hidden-value"))
            .withQueryParam("hidden-param", equalTo("hidden-value"))
            .withRequestBody(matchingJsonPath("$.hidden_field", equalTo("hidden_value"))));
  }

  @Test
  void foundryBackendWithClientCredentialsSendsBearerToken(WireMockRuntimeInfo wireMock) {
    final var foundryCredentialResolver = mock(FoundryCredentialResolver.class);
    when(foundryCredentialResolver.bearerTokenSupplier(
            any(FoundryAuthentication.ClientCredentialsAuthentication.class), any()))
        .thenReturn(() -> "client-credentials-token");

    executeAgainst(
        foundryCredentialResolver,
        new AnthropicFoundryBackend(
            new AnthropicFoundryBackend.FoundryBackend(
                wireMock.getHttpBaseUrl(),
                new FoundryAuthentication.ClientCredentialsAuthentication(
                    "client-id", "client-secret", "tenant-id", null, null),
                null,
                null,
                null)));

    verify(
        postRequestedFor(urlPathEqualTo("/anthropic/v1/messages"))
            .withHeader("Authorization", equalTo("Bearer client-credentials-token")));
  }

  @Test
  void foundryBackendWithManagedIdentitySendsBearerToken(WireMockRuntimeInfo wireMock) {
    final var foundryCredentialResolver = mock(FoundryCredentialResolver.class);
    when(foundryCredentialResolver.bearerTokenSupplier(
            any(FoundryAuthentication.ManagedIdentityAuthentication.class), any()))
        .thenReturn(() -> "managed-identity-token");

    executeAgainst(
        foundryCredentialResolver,
        new AnthropicFoundryBackend(
            new AnthropicFoundryBackend.FoundryBackend(
                wireMock.getHttpBaseUrl(),
                new FoundryAuthentication.ManagedIdentityAuthentication(null, null),
                null,
                null,
                null)));

    verify(
        postRequestedFor(urlPathEqualTo("/anthropic/v1/messages"))
            .withHeader("Authorization", equalTo("Bearer managed-identity-token")));
  }

  @Test
  void forwardsTheConfiguredTimeoutToTheFoundryCredentialResolver(WireMockRuntimeInfo wireMock) {
    final var timeout = Duration.ofSeconds(7);
    final var foundryCredentialResolver = mock(FoundryCredentialResolver.class);
    when(foundryCredentialResolver.bearerTokenSupplier(
            any(FoundryAuthentication.ClientCredentialsAuthentication.class), eq(timeout)))
        .thenReturn(() -> "client-credentials-token");

    executeAgainst(
        foundryCredentialResolver,
        new AnthropicFoundryBackend(
            new AnthropicFoundryBackend.FoundryBackend(
                wireMock.getHttpBaseUrl(),
                new FoundryAuthentication.ClientCredentialsAuthentication(
                    "client-id", "client-secret", "tenant-id", null, null),
                null,
                null,
                null)),
        timeout);

    verify(
        postRequestedFor(urlPathEqualTo("/anthropic/v1/messages"))
            .withHeader("Authorization", equalTo("Bearer client-credentials-token")));
  }

  @Test
  void appliesConfiguredProxyToBuiltClientForFoundryBackend() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, SSE_RESPONSE_BODY)) {
      final var realHttpProxySupport =
          new AgenticAiHttpProxySupport(fakeProxy.toProxyConfiguration());

      // 192.0.2.1 is non-routable (RFC 5737): a response proves the proxy was actually used.
      executeAgainst(
          realHttpProxySupport,
          new AnthropicFoundryBackend(
              new AnthropicFoundryBackend.FoundryBackend(
                  "http://192.0.2.1:1",
                  new FoundryAuthentication.ApiKeyAuthentication("direct-secret-key"),
                  null,
                  null,
                  null)));

      assertThat(fakeProxy.lastRequestLine())
          .isEqualTo("POST http://192.0.2.1:1/anthropic/v1/messages HTTP/1.1");
    }
  }

  @Test
  void bedrockBackendWithStaticCredentialsSignsRequestWithSigV4(WireMockRuntimeInfo wireMock) {
    executeAgainstBedrock(
        wireMock,
        new AwsAuthentication.AwsStaticCredentialsAuthentication(
            "AKIAEXAMPLE", "secretExampleKey"));

    verify(
        postRequestedFor(urlPathEqualTo("/anthropic/v1/messages"))
            .withHeader("Authorization", matching("AWS4-HMAC-SHA256.*")));
  }

  @Test
  void bedrockBackendWithApiKeyAuthenticationSendsBearerToken(WireMockRuntimeInfo wireMock) {
    executeAgainstBedrock(
        wireMock, new AwsAuthentication.AwsApiKeyAuthentication("bedrock-secret-key"));

    verify(
        postRequestedFor(urlPathEqualTo("/anthropic/v1/messages"))
            .withHeader("Authorization", equalTo("Bearer bedrock-secret-key")));
  }

  private void executeAgainstBedrock(
      WireMockRuntimeInfo wireMock, AwsAuthentication authentication) {
    // the endpoint override must be the full Bedrock Mantle base URL, including the /anthropic
    // path segment BedrockMantleBackend's own default derivation appends (see
    // AnthropicChatModelFactory#applyAwsBedrockMantleBackend).
    executeAgainst(
        new AnthropicAwsBedrockMantleBackend(
            new AnthropicAwsBedrockMantleBackend.AwsBedrockMantleBackend(
                "eu-central-1",
                wireMock.getHttpBaseUrl() + "/anthropic",
                authentication,
                null,
                null,
                null)));
  }

  @Test
  void appliesConfiguredProxyToBuiltClient() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, SSE_RESPONSE_BODY)) {
      final var realHttpProxySupport =
          new AgenticAiHttpProxySupport(fakeProxy.toProxyConfiguration());

      // the target host is a non-routable address (RFC 5737 TEST-NET-1): reaching it directly
      // would hang/fail, so a successful response here proves the request actually went through
      // the configured proxy rather than straight to the (unreachable) target.
      executeAgainst(
          realHttpProxySupport,
          new AnthropicCustomBackend(
              new AnthropicCustomBackend.CustomBackend(
                  "http://192.0.2.1:1",
                  null,
                  null,
                  null,
                  new ApiKeyAuthentication("direct-secret-key"))));

      assertThat(fakeProxy.lastRequestLine())
          .isEqualTo("POST http://192.0.2.1:1/v1/messages HTTP/1.1");
    }
  }

  @Test
  void appliesProxyCredentialsViaProxyAuthenticator() throws Exception {
    try (var fakeProxy = new FakeProxyServer("proxyuser", "proxypass", SSE_RESPONSE_BODY)) {
      final var realHttpProxySupport =
          new AgenticAiHttpProxySupport(fakeProxy.toProxyConfiguration());

      executeAgainst(
          realHttpProxySupport,
          new AnthropicCustomBackend(
              new AnthropicCustomBackend.CustomBackend(
                  "http://192.0.2.1:1",
                  null,
                  null,
                  null,
                  new ApiKeyAuthentication("direct-secret-key"))));

      assertThat(fakeProxy.lastProxyAuthorizationHeader())
          .isEqualTo(
              "Basic "
                  + Base64.getEncoder()
                      .encodeToString("proxyuser:proxypass".getBytes(StandardCharsets.UTF_8)));
    }
  }

  @Test
  void appliesConfiguredProxyToBuiltClientForBedrockMantleBackend() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, SSE_RESPONSE_BODY)) {
      final var realHttpProxySupport =
          new AgenticAiHttpProxySupport(fakeProxy.toProxyConfiguration());

      fakeProxy.assertRoutes(
          "POST http://192.0.2.1:1/anthropic/v1/messages",
          () ->
              executeAgainst(
                  realHttpProxySupport,
                  new AnthropicAwsBedrockMantleBackend(
                      new AnthropicAwsBedrockMantleBackend.AwsBedrockMantleBackend(
                          "eu-central-1",
                          "http://192.0.2.1:1/anthropic",
                          new AwsAuthentication.AwsStaticCredentialsAuthentication(
                              "AKIAEXAMPLE", "secretExampleKey"),
                          null,
                          null,
                          null))));
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"anthropic-api", "custom", "foundry", "aws-bedrock-mantle"})
  void doesNotFollowRedirects(String backendType, WireMockRuntimeInfo wireMock) {
    stubFor(
        post(urlPathMatching("/redirecting/.*"))
            .willReturn(
                aResponse()
                    .withStatus(302)
                    .withHeader("Location", wireMock.getHttpBaseUrl() + "/target/v1/messages")));
    final var endpoint = wireMock.getHttpBaseUrl() + "/redirecting";
    final AnthropicBackend backend =
        switch (backendType) {
          case "anthropic-api" ->
              new AnthropicApiBackend(
                  new AnthropicApiBackend.AnthropicApi("api-key", endpoint, null, null, null));
          case "custom" ->
              new AnthropicCustomBackend(
                  new AnthropicCustomBackend.CustomBackend(
                      endpoint, null, null, null, new ApiKeyAuthentication("api-key")));
          case "foundry" ->
              new AnthropicFoundryBackend(
                  new AnthropicFoundryBackend.FoundryBackend(
                      endpoint,
                      new FoundryAuthentication.ApiKeyAuthentication("api-key"),
                      null,
                      null,
                      null));
          default ->
              new AnthropicAwsBedrockMantleBackend(
                  new AnthropicAwsBedrockMantleBackend.AwsBedrockMantleBackend(
                      "eu-central-1",
                      endpoint + "/anthropic",
                      new AwsAuthentication.AwsApiKeyAuthentication("api-key"),
                      null,
                      null,
                      null));
        };

    assertThatThrownBy(() -> executeAgainst(backend))
        .isInstanceOf(ConnectorException.class)
        .hasFieldOrPropertyWithValue("errorCode", AgentErrorCodes.ERROR_CODE_FAILED_MODEL_CALL);

    verify(1, anyRequestedFor(urlPathMatching("/redirecting/.*")));
    verify(0, anyRequestedFor(urlPathMatching("/target/.*")));
  }

  private static OAuthClientCredentialsTokenResolver oAuthClientCredentialsTokenResolver() {
    return new OAuthClientCredentialsTokenResolver(
        new io.camunda.connector.http.client.authentication.OAuthService(),
        new io.camunda.connector.http.client.authentication.cacheimpl.CaffeineOAuthTokenCache(),
        new io.camunda.connector.http.client.client.apache.CustomApacheHttpClient());
  }

  private void executeAgainst(AnthropicBackend backend) {
    executeAgainst(httpProxySupport, backend);
  }

  private void executeAgainst(
      AgenticAiHttpProxySupport httpProxySupport, AnthropicBackend backend) {
    executeAgainst(
        httpProxySupport,
        new FoundryCredentialResolver(
            new EntraIdTokenCredentialFactory(
                new AzureHttpProxySupport(ProxyConfiguration.NONE),
                new CredentialCacheProperties(true, 100L, Duration.ofMinutes(10)))),
        backend,
        null);
  }

  private void executeAgainst(
      FoundryCredentialResolver foundryCredentialResolver, AnthropicBackend backend) {
    executeAgainst(httpProxySupport, foundryCredentialResolver, backend, null);
  }

  private void executeAgainst(
      FoundryCredentialResolver foundryCredentialResolver,
      AnthropicBackend backend,
      @Nullable Duration timeout) {
    executeAgainst(httpProxySupport, foundryCredentialResolver, backend, timeout);
  }

  private void executeAgainst(
      AgenticAiHttpProxySupport httpProxySupport,
      FoundryCredentialResolver foundryCredentialResolver,
      AnthropicBackend backend,
      @Nullable Duration timeout) {
    final var factory =
        new AnthropicChatModelFactory(
            chatModelProperties,
            httpProxySupport,
            new AnthropicMessageRequestConverter(new AnthropicContentConverter(objectMapper)),
            new AnthropicMessageResponseConverter(objectMapper),
            oAuthClientCredentialsTokenResolver(),
            foundryCredentialResolver);
    final var configuration =
        new AnthropicChatModelConfiguration(
            new AnthropicConnection(
                backend,
                new AnthropicModel(MODEL_ID, null),
                timeout != null ? new TimeoutConfiguration(timeout) : null));

    try (ChatModel chatModel = factory.create(configuration)) {
      chatModel.execute(new ChatRequest(executionContext(configuration), snapshot()));
    }
  }

  private static AgentExecutionContext executionContext(AnthropicChatModelConfiguration model) {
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
