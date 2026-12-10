/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.framework.langchain4j;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import io.camunda.connector.agenticai.aiagent.model.request.provider.AnthropicProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.provider.AnthropicProviderConfiguration.AnthropicAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.provider.AnthropicProviderConfiguration.AnthropicConnection;
import io.camunda.connector.agenticai.aiagent.model.request.provider.AnthropicProviderConfiguration.AnthropicModel;
import io.camunda.connector.agenticai.aiagent.model.request.provider.GoogleVertexAiProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.provider.GoogleVertexAiProviderConfiguration.GoogleVertexAiAuthentication.ServiceAccountCredentialsAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.provider.GoogleVertexAiProviderConfiguration.GoogleVertexAiConnection;
import io.camunda.connector.agenticai.aiagent.model.request.provider.GoogleVertexAiProviderConfiguration.GoogleVertexAiModel;
import io.camunda.connector.agenticai.aiagent.model.request.provider.OpenAiCompatibleProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.provider.OpenAiCompatibleProviderConfiguration.OpenAiCompatibleAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.provider.OpenAiCompatibleProviderConfiguration.OpenAiCompatibleConnection;
import io.camunda.connector.agenticai.aiagent.model.request.provider.OpenAiCompatibleProviderConfiguration.OpenAiCompatibleModel;
import io.camunda.connector.agenticai.aiagent.model.request.provider.ProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.proxy.google.GoogleAuthHttpProxySupport;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties;
import io.camunda.connector.agenticai.common.FakeProxyServer;
import io.camunda.connector.http.client.client.jdk.proxy.JdkHttpClientProxyConfigurator;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;

@WireMockTest
class ChatModelFactoryClientTest {

  @Test
  void appliesConfiguredProxyToVertexAiServiceAccountTokenRequest() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}");
        var googleAuthHttpProxySupport =
            new GoogleAuthHttpProxySupport(fakeProxy.toProxyConfiguration())) {
      final var proxyConfiguration = fakeProxy.toProxyConfiguration();
      final var factory =
          new ChatModelFactoryImpl(
              new Binder(List.of())
                  .bindOrCreate(
                      "camunda.connector.agenticai",
                      Bindable.of(AgenticAiConnectorsConfigurationProperties.class)),
              new ChatModelHttpProxySupport(
                  proxyConfiguration, new JdkHttpClientProxyConfigurator(proxyConfiguration)),
              googleAuthHttpProxySupport);
      final var providerConfiguration =
          new GoogleVertexAiProviderConfiguration(
              new GoogleVertexAiConnection(
                  "project-id",
                  "europe-west1",
                  "http://192.0.2.1:1",
                  new ServiceAccountCredentialsAuthentication(
                      serviceAccountKeyJson("http://192.0.2.2:1/token")),
                  null,
                  new GoogleVertexAiModel("gemini-2.5-pro", null)));

      fakeProxy.assertRoutes(
          "POST http://192.0.2.2:1/token",
          () -> {
            try (var chatModel = factory.createChatModel(providerConfiguration)) {
              chatModel.chat("hi");
            }
          });
    }
  }

  @Test
  void anthropicDoesNotFollowRedirects(WireMockRuntimeInfo wireMock) throws Exception {
    assertDoesNotFollowRedirects(
        wireMock,
        new AnthropicProviderConfiguration(
            new AnthropicConnection(
                wireMock.getHttpBaseUrl() + "/redirecting",
                new AnthropicAuthentication("api-key"),
                null,
                new AnthropicModel("claude-sonnet-4-5", null))));
  }

  @Test
  void openAiCompatibleDoesNotFollowRedirects(WireMockRuntimeInfo wireMock) throws Exception {
    assertDoesNotFollowRedirects(
        wireMock,
        new OpenAiCompatibleProviderConfiguration(
            new OpenAiCompatibleConnection(
                wireMock.getHttpBaseUrl() + "/redirecting",
                new OpenAiCompatibleAuthentication("api-key"),
                null,
                null,
                null,
                new OpenAiCompatibleModel("gpt-4o", null))));
  }

  @Test
  void googleVertexAiDoesNotFollowRedirects(WireMockRuntimeInfo wireMock) throws Exception {
    stubFor(
        post(urlPathEqualTo("/token"))
            .willReturn(
                okJson(
                    "{\"access_token\":\"token\",\"expires_in\":3600,\"token_type\":\"Bearer\"}")));

    assertDoesNotFollowRedirects(
        wireMock,
        new GoogleVertexAiProviderConfiguration(
            new GoogleVertexAiConnection(
                "project-id",
                "europe-west1",
                wireMock.getHttpBaseUrl() + "/redirecting",
                new ServiceAccountCredentialsAuthentication(
                    serviceAccountKeyJson(wireMock.getHttpBaseUrl() + "/token")),
                null,
                new GoogleVertexAiModel("gemini-2.5-pro", null))));
  }

  private static void assertDoesNotFollowRedirects(
      WireMockRuntimeInfo wireMock, ProviderConfiguration providerConfiguration) throws Exception {
    stubFor(
        post(urlPathMatching("/redirecting/.*"))
            .willReturn(
                aResponse()
                    .withStatus(302)
                    .withHeader("Location", wireMock.getHttpBaseUrl() + "/target")));

    try (var googleAuthHttpProxySupport = new GoogleAuthHttpProxySupport(ProxyConfiguration.NONE)) {
      final var factory =
          new ChatModelFactoryImpl(
              new Binder(List.of())
                  .bindOrCreate(
                      "camunda.connector.agenticai",
                      Bindable.of(AgenticAiConnectorsConfigurationProperties.class)),
              new ChatModelHttpProxySupport(
                  ProxyConfiguration.NONE,
                  new JdkHttpClientProxyConfigurator(ProxyConfiguration.NONE)),
              googleAuthHttpProxySupport);

      assertThatThrownBy(
              () -> {
                try (var chatModel = factory.createChatModel(providerConfiguration)) {
                  chatModel.chat("hi");
                }
              })
          .isInstanceOf(RuntimeException.class);
    }

    verify(anyRequestedFor(urlPathMatching("/redirecting/.*")));
    verify(0, anyRequestedFor(urlPathEqualTo("/target")));
  }

  private static String serviceAccountKeyJson(String tokenUri) throws Exception {
    final var generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    final var privateKeyPem =
        "-----BEGIN PRIVATE KEY-----\n"
            + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(generator.generateKeyPair().getPrivate().getEncoded())
            + "\n-----END PRIVATE KEY-----\n";
    return new ObjectMapper()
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
}
