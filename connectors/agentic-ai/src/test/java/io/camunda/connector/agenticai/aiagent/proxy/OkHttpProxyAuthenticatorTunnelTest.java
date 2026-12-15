/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.proxy;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.camunda.connector.agenticai.testutil.TunnelingProxy;
import io.camunda.connector.agenticai.testutil.WireMockTls;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import java.io.IOException;
import java.net.Proxy;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * Sends a request over a real {@code CONNECT} tunnel through a proxy that requires Basic
 * credentials to a TLS server that answers {@code 407} itself.
 */
class OkHttpProxyAuthenticatorTunnelTest {

  private static final String EXPECTED_CREDENTIAL = "Basic cHJveHl1c2VyOnByb3h5cGFzcw==";

  @RegisterExtension static WireMockExtension wireMock = WireMockTls.extension();

  @BeforeEach
  void stubTargetServerChallenge() {
    wireMock.stubFor(
        any(anyUrl())
            .willReturn(
                aResponse()
                    .withStatus(407)
                    .withHeader("Proxy-Authenticate", "Basic realm=\"target\"")));
  }

  @Test
  void sendsCredentialsOnlyToTheProxyAndReturnsTheChallengeOfTheTargetServer() throws Exception {
    try (var proxy = new TunnelingProxy(EXPECTED_CREDENTIAL);
        var response = client(proxy).newCall(requestToTarget()).execute()) {
      assertThat(response.code()).isEqualTo(407);

      assertThat(proxy.connectProxyAuthorizationHeaders()).containsExactly(EXPECTED_CREDENTIAL);
      assertThat(
              wireMock.getAllServeEvents().stream()
                  .map(event -> event.getRequest().containsHeader("Proxy-Authorization")))
          .containsExactly(false);
    }
  }

  @Test
  void doesNotRepeatTheConnectRequestWhenTheProxyRejectsTheCredentials() throws Exception {
    try (var proxy = new TunnelingProxy("Basic b3RoZXI6Y3JlZGVudGlhbHM=")) {
      assertThatThrownBy(() -> client(proxy).newCall(requestToTarget()).execute())
          .isInstanceOf(IOException.class)
          .hasMessageContaining("Failed to authenticate with proxy");

      assertThat(proxy.connectProxyAuthorizationHeaders()).containsExactly(EXPECTED_CREDENTIAL);
      assertThat(wireMock.getAllServeEvents()).isEmpty();
    }
  }

  private static OkHttpClient client(TunnelingProxy proxy) {
    final var trustManager = WireMockTls.trustManager();
    return new OkHttpClient.Builder()
        .proxy(new Proxy(Proxy.Type.HTTP, proxy.address()))
        .proxyAuthenticator(
            new OkHttpProxyAuthenticator(
                new ProxyDetails("http", "localhost", 3128, "proxyuser", "proxypass")))
        .sslSocketFactory(WireMockTls.sslContext(trustManager).getSocketFactory(), trustManager)
        .build();
  }

  private static Request requestToTarget() {
    return new Request.Builder()
        .url("https://localhost:" + wireMock.getHttpsPort() + "/v1/messages")
        .build();
  }
}
