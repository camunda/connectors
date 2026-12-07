/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.anthropic.core.http.HttpMethod;
import com.anthropic.core.http.HttpRequest;
import com.anthropic.core.http.HttpResponse;
import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport.OkHttpProxy;
import java.net.Proxy;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class AnthropicProxyAuthenticatorTest {

  private static final String EXPECTED_CREDENTIAL = "Basic cHJveHl1c2VyOnByb3h5cGFzcw==";

  private final AnthropicProxyAuthenticator authenticator =
      new AnthropicProxyAuthenticator(new OkHttpProxy(Proxy.NO_PROXY, "proxyuser", "proxypass"));

  @Test
  void answersChallengeOfTheConnectRequest() {
    final var connect = request(HttpMethod.CONNECT, "https://api.example.com");

    final var retry = authenticate(connect);

    assertThat(retry).isPresent();
    assertThat(retry.get().method()).isEqualTo(HttpMethod.CONNECT);
    assertThat(retry.get().headers().values("Proxy-Authorization"))
        .containsExactly(EXPECTED_CREDENTIAL);
  }

  @Test
  void answersChallengeForPlainHttpTargetThroughTheProxy() {
    final var post = request(HttpMethod.POST, "http://api.example.com");

    final var retry = authenticate(post);

    assertThat(retry).isPresent();
    assertThat(retry.get().headers().values("Proxy-Authorization"))
        .containsExactly(EXPECTED_CREDENTIAL);
  }

  @Test
  void leavesChallengeOfHttpsRequestToTheCaller() {
    final var post = request(HttpMethod.POST, "https://api.example.com");

    assertThat(authenticate(post)).isEmpty();
  }

  @Test
  void doesNotRetryRequestThatAlreadyCarriesTheCredential() {
    final var connect =
        request(HttpMethod.CONNECT, "https://api.example.com").toBuilder()
            .putHeader("proxy-authorization", EXPECTED_CREDENTIAL)
            .build();

    assertThat(authenticate(connect)).isEmpty();
  }

  @Test
  void encodesCredentialsAsIso88591() {
    final var umlaut =
        new AnthropicProxyAuthenticator(new OkHttpProxy(Proxy.NO_PROXY, "user", "pässwörd"));

    final var retry =
        umlaut.authenticate(
            Proxy.NO_PROXY,
            request(HttpMethod.CONNECT, "https://api.example.com"),
            mock(HttpResponse.class));

    assertThat(retry.orElseThrow().headers().values("Proxy-Authorization"))
        .containsExactly("Basic dXNlcjpw5HNzd/ZyZA==");
  }

  @Test
  void usesEmptyPasswordWhenTheProxyHasNone() {
    final var userOnly =
        new AnthropicProxyAuthenticator(new OkHttpProxy(Proxy.NO_PROXY, "proxyuser", null));

    final var retry =
        userOnly.authenticate(
            Proxy.NO_PROXY,
            request(HttpMethod.CONNECT, "https://api.example.com"),
            mock(HttpResponse.class));

    assertThat(retry.orElseThrow().headers().values("Proxy-Authorization"))
        .containsExactly("Basic cHJveHl1c2VyOg==");
  }

  private Optional<HttpRequest> authenticate(HttpRequest request) {
    return authenticator.authenticate(Proxy.NO_PROXY, request, mock(HttpResponse.class));
  }

  private static HttpRequest request(HttpMethod method, String baseUrl) {
    return HttpRequest.builder().method(method).baseUrl(baseUrl).build();
  }
}
