/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.gemini;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import com.google.genai.types.Candidate;
import com.google.genai.types.Content;
import com.google.genai.types.FinishReason;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.GenerateContentResponseUsageMetadata;
import com.google.genai.types.Part;
import io.camunda.connector.agenticai.aiagent.chatmodel.ChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.ChatRequest;
import io.camunda.connector.agenticai.aiagent.memory.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.request.PromptConfiguration.SystemPromptConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.PromptConfiguration.UserPromptConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.v2.GeminiChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.v2.GeminiChatModelConfiguration.GeminiBackend;
import io.camunda.connector.agenticai.aiagent.model.request.v2.GeminiChatModelConfiguration.GeminiBackend.GeminiApiBackend;
import io.camunda.connector.agenticai.aiagent.model.request.v2.GeminiChatModelConfiguration.GeminiBackend.GeminiApiBackend.GoogleGeminiApi;
import io.camunda.connector.agenticai.aiagent.model.request.v2.GeminiChatModelConfiguration.GeminiBackend.GeminiVertexAiBackend;
import io.camunda.connector.agenticai.aiagent.model.request.v2.GeminiChatModelConfiguration.GeminiBackend.GeminiVertexAiBackend.GoogleVertexAi;
import io.camunda.connector.agenticai.aiagent.model.request.v2.GeminiChatModelConfiguration.GeminiBackend.GoogleVertexAiAuthentication.ServiceAccountCredentialsAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.v2.GeminiChatModelConfiguration.GeminiConnection;
import io.camunda.connector.agenticai.aiagent.model.request.v2.GeminiChatModelConfiguration.GeminiModel;
import io.camunda.connector.agenticai.aiagent.proxy.google.GoogleAuthHttpProxySupport;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties.ChatModelProperties;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.ApiProperties;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.AzureProperties;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.AzureProperties.CredentialCacheProperties;
import io.camunda.connector.agenticai.common.AgenticAiHttpProxySupport;
import io.camunda.connector.agenticai.common.FakeProxyServer;
import io.camunda.connector.http.client.proxy.NonProxyHosts;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import uk.org.webcompere.systemstubs.environment.EnvironmentVariables;
import uk.org.webcompere.systemstubs.jupiter.SystemStub;
import uk.org.webcompere.systemstubs.jupiter.SystemStubsExtension;
import uk.org.webcompere.systemstubs.properties.SystemProperties;

/**
 * Exercises {@link GeminiChatModelFactory}'s endpoint and <strong>proxy</strong> wiring through its
 * public surface ({@link GeminiChatModelFactory#create} + {@link ChatModel#execute}) rather than
 * reaching into the private client-building internals: the built {@link ChatModel} issues a real
 * HTTP request, and assertions verify what actually went over the wire.
 *
 * <p>This is the deliberate counterpart to {@link GeminiChatModelFactoryTest}, which asserts only
 * that we <em>configure</em> {@code ClientOptions.proxyOptions} correctly (host/port/credentials,
 * via a mocked {@link AgenticAiHttpProxySupport}). That leaves the real question untested: whether
 * the google-genai SDK actually <em>honors</em> those options on the wire. Mirrors {@code
 * AnthropicChatModelFactoryClientTest} for the sibling native provider, which exists for exactly
 * this reason.
 *
 * <p>The SDK applies {@code ProxyOptions} to its OkHttp client ({@code
 * ApiClient#applyProxyOptions}: {@code builder.proxy(...)} plus a {@code proxyAuthenticator} when
 * credentials are present), so both the credential-less and the authenticating proxy paths are
 * covered below.
 */
@WireMockTest
@ExtendWith(SystemStubsExtension.class)
class GeminiChatModelFactoryClientTest {

  @SystemStub
  private SystemProperties systemProperties = new SystemProperties().remove("http.nonProxyHosts");

  @SystemStub
  private EnvironmentVariables environmentVariables =
      new EnvironmentVariables().remove(NonProxyHosts.CONNECTOR_HTTP_NON_PROXY_HOSTS_ENV_VAR);

  private static final String MODEL_ID = "gemini-3-pro-preview";
  private static final String API_KEY = "gemini-api-secret-key";

  /**
   * Target used by the proxy tests: a non-routable address (RFC 5737 TEST-NET-1). Reaching it
   * directly would hang or fail, so a successful response proves the request actually went through
   * the configured proxy rather than straight to the (unreachable) target.
   */
  private static final String UNREACHABLE_ENDPOINT = "http://192.0.2.1:1";

  /**
   * Minimal Gemini streaming (SSE) response: a single {@code data:} line carrying one complete
   * {@link GenerateContentResponse}. {@code GeminiChatModel} always drives {@code
   * generateContentStream}, so a plain buffered JSON body would not be read as a stream; and the
   * stream assembler rejects a stream with no chunks at all.
   *
   * <p>Built through the SDK's own builders and {@code toJson()} so every field name comes from the
   * SDK's {@code @JsonProperty} annotations rather than a hand-written literal.
   */
  private static final String SSE_RESPONSE_BODY =
      "data: "
          + GenerateContentResponse.builder()
              .candidates(
                  List.of(
                      Candidate.builder()
                          .index(0)
                          .content(
                              Content.builder()
                                  .role("model")
                                  .parts(List.of(Part.builder().text("hi").build()))
                                  .build())
                          .finishReason(FinishReason.Known.STOP)
                          .build()))
              .usageMetadata(
                  GenerateContentResponseUsageMetadata.builder()
                      .promptTokenCount(1)
                      .candidatesTokenCount(1)
                      .totalTokenCount(2)
                      .build())
              .build()
              .toJson()
          + "\n\n";

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final ChatModelProperties chatModelProperties =
      new ChatModelProperties(
          new ApiProperties(Duration.ofMinutes(3)),
          new AzureProperties(new CredentialCacheProperties(true, 100L, Duration.ofMinutes(10))));

  @Test
  void hiddenEndpointOverrideRedirectsRequestAndKeepsApiKeyHeaderAndSseQueryParam(
      WireMockRuntimeInfo wireMock) throws Exception {
    stubStreamGenerateContent();

    executeAgainst(noProxy(), wireMock.getHttpBaseUrl());

    // Baseline for the proxy tests below: proves the built client really issues the request, so the
    // fake-proxy assertions are meaningful by contrast rather than vacuous.
    verify(
        postRequestedFor(urlPathMatching("/v1beta/models/.+:streamGenerateContent"))
            .withHeader("x-goog-api-key", equalTo(API_KEY))
            // The SDK requests SSE framing explicitly; without it Gemini would return a JSON array.
            .withQueryParam("alt", equalTo("sse")));
  }

  @Test
  void appliesConfiguredProxyToBuiltClient() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, SSE_RESPONSE_BODY)) {
      executeAgainst(
          new AgenticAiHttpProxySupport(fakeProxy.toProxyConfiguration()), UNREACHABLE_ENDPOINT);

      assertThat(fakeProxy.lastRequestLine())
          .isEqualTo(
              "POST http://192.0.2.1:1/v1beta/models/gemini-3-pro-preview:streamGenerateContent?alt=sse HTTP/1.1");
    }
  }

  @Test
  void appliesProxyCredentialsViaProxyAuthenticator() throws Exception {
    try (var fakeProxy = new FakeProxyServer("proxyuser", "proxypass", SSE_RESPONSE_BODY)) {
      executeAgainst(
          new AgenticAiHttpProxySupport(fakeProxy.toProxyConfiguration()), UNREACHABLE_ENDPOINT);

      assertThat(fakeProxy.lastProxyAuthorizationHeader())
          .isEqualTo(
              "Basic "
                  + Base64.getEncoder()
                      .encodeToString("proxyuser:proxypass".getBytes(StandardCharsets.UTF_8)));
    }
  }

  @Test
  void appliesConfiguredProxyToServiceAccountTokenRequest() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, SSE_RESPONSE_BODY)) {
      final var backend =
          new GeminiVertexAiBackend(
              new GoogleVertexAi(
                  "project-id",
                  "europe-west1",
                  UNREACHABLE_ENDPOINT,
                  new ServiceAccountCredentialsAuthentication(
                      serviceAccountKeyJson("http://192.0.2.2:1/token"))));

      fakeProxy.assertRoutes(
          "POST http://192.0.2.2:1/token",
          () ->
              executeAgainst(
                  new AgenticAiHttpProxySupport(fakeProxy.toProxyConfiguration()), backend));
    }
  }

  private static String serviceAccountKeyJson(String tokenUri) throws Exception {
    final var generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    final var privateKeyPem =
        "-----BEGIN PRIVATE KEY-----\n"
            + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(generator.generateKeyPair().getPrivate().getEncoded())
            + "\n-----END PRIVATE KEY-----\n";
    return objectMapperForKey()
        .writeValueAsString(
            Map.of(
                "type", "service_account",
                "project_id", "project-id",
                "private_key_id", "key-id",
                "private_key", privateKeyPem,
                "client_email", "sa@project-id.iam.gserviceaccount.com",
                "client_id", "1",
                "token_uri", tokenUri));
  }

  private static ObjectMapper objectMapperForKey() {
    return new ObjectMapper();
  }

  @Test
  void doesNotFollowRedirects(WireMockRuntimeInfo wireMock) {
    stubFor(
        post(urlPathMatching("/v1beta/models/.+:streamGenerateContent"))
            .willReturn(aResponse().withStatus(302).withHeader("Location", "/redirect-target")));
    stubFor(
        get(urlPathEqualTo("/redirect-target"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "text/event-stream")
                    .withBody(SSE_RESPONSE_BODY)));

    final var thrown = catchThrowable(() -> executeAgainst(noProxy(), wireMock.getHttpBaseUrl()));

    assertThat(thrown).isNotNull();
    verify(1, postRequestedFor(urlPathMatching("/v1beta/models/.+:streamGenerateContent")));
    verify(0, anyRequestedFor(urlPathEqualTo("/redirect-target")));
  }

  private static void stubStreamGenerateContent() {
    stubFor(
        post(urlPathMatching(".*/v1beta/models/.+:streamGenerateContent"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "text/event-stream")
                    .withBody(SSE_RESPONSE_BODY)));
  }

  private static AgenticAiHttpProxySupport noProxy() {
    final var httpProxySupport = mock(AgenticAiHttpProxySupport.class);
    when(httpProxySupport.okHttpProxy(any(URI.class))).thenReturn(Optional.empty());
    when(httpProxySupport.getProxyConfiguration()).thenReturn(ProxyConfiguration.NONE);
    return httpProxySupport;
  }

  private void executeAgainst(AgenticAiHttpProxySupport httpProxySupport, String endpoint)
      throws Exception {
    executeAgainst(httpProxySupport, new GeminiApiBackend(new GoogleGeminiApi(API_KEY, endpoint)));
  }

  private void executeAgainst(AgenticAiHttpProxySupport httpProxySupport, GeminiBackend backend)
      throws Exception {
    try (var googleAuthHttpProxySupport =
        new GoogleAuthHttpProxySupport(httpProxySupport.getProxyConfiguration())) {
      final var factory =
          new GeminiChatModelFactory(
              chatModelProperties,
              httpProxySupport,
              googleAuthHttpProxySupport,
              new GeminiContentRequestConverter(new GeminiContentConverter(objectMapper)),
              new GeminiContentResponseConverter());
      final var configuration =
          new GeminiChatModelConfiguration(
              new GeminiConnection(backend, new GeminiModel(MODEL_ID, null), null));

      try (ChatModel chatModel = factory.create(configuration)) {
        chatModel.execute(new ChatRequest(executionContext(configuration), snapshot()));
      }
    }
  }

  private static AgentExecutionContext executionContext(GeminiChatModelConfiguration model) {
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
    return new ConversationSnapshot(
        List.of(UserMessage.builder().content(List.of(TextContent.textContent("hi"))).build()),
        List.of());
  }
}
