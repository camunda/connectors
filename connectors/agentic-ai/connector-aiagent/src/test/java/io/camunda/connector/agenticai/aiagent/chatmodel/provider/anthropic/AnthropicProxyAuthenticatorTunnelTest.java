/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.errors.UnexpectedStatusCodeException;
import com.anthropic.models.messages.MessageCreateParams;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.camunda.connector.agenticai.aiagent.proxy.TunnelingProxy;
import io.camunda.connector.agenticai.aiagent.proxy.WireMockTls;
import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport.OkHttpProxy;
import java.net.Proxy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * Sends a request of the Anthropic client over a real {@code CONNECT} tunnel through a proxy that
 * requires Basic credentials to a TLS server that answers {@code 407} itself.
 */
class AnthropicProxyAuthenticatorTunnelTest {

  private static final String EXPECTED_CREDENTIAL = "Basic cHJveHl1c2VyOnByb3h5cGFzcw==";

  @RegisterExtension static WireMockExtension wireMock = WireMockTls.extension();

  @Test
  void sendsCredentialsOnlyToTheProxyAndFailsWithTheChallengeOfTheTargetServer() throws Exception {
    wireMock.stubFor(
        post(urlPathEqualTo("/v1/messages"))
            .willReturn(
                aResponse()
                    .withStatus(407)
                    .withHeader("Proxy-Authenticate", "Basic realm=\"target\"")));

    try (var proxy = new TunnelingProxy(EXPECTED_CREDENTIAL)) {
      final var trustManager = WireMockTls.trustManager();
      final var client =
          AnthropicOkHttpClient.builder()
              .apiKey("test-api-key")
              .baseUrl("https://localhost:" + wireMock.getHttpsPort())
              .maxRetries(0)
              .proxy(new Proxy(Proxy.Type.HTTP, proxy.address()))
              .proxyAuthenticator(
                  new AnthropicProxyAuthenticator(
                      new OkHttpProxy(Proxy.NO_PROXY, "proxyuser", "proxypass")))
              .sslSocketFactory(WireMockTls.sslContext(trustManager).getSocketFactory())
              .trustManager(trustManager)
              .build();
      final var params =
          MessageCreateParams.builder()
              .model("claude-sonnet-4-5")
              .maxTokens(16L)
              .addUserMessage("Hello")
              .build();

      assertThatThrownBy(() -> client.messages().create(params))
          .isInstanceOfSatisfying(
              UnexpectedStatusCodeException.class, e -> assertThat(e.statusCode()).isEqualTo(407));

      assertThat(proxy.connectProxyAuthorizationHeaders()).containsExactly(EXPECTED_CREDENTIAL);
      assertThat(
              wireMock.getAllServeEvents().stream()
                  .map(event -> event.getRequest().containsHeader("Proxy-Authorization")))
          .containsExactly(false);
    }
  }
}
