/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.proxy.google;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.google.api.client.http.EmptyContent;
import com.google.api.client.http.GenericUrl;
import com.google.api.client.http.HttpTransport;
import com.google.api.client.http.apache.ApacheHttpTransport;
import io.camunda.connector.agenticai.common.FakeProxyServer;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import java.io.IOException;
import java.time.Duration;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class GoogleAuthHttpProxySupportTest {

  private static final String PROXY_AUTHORIZATION = "Basic cHJveHktdXNlcjpwcm94eS1zZWNyZXQ=";

  @RegisterExtension
  static WireMockExtension proxyServer =
      WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

  @Test
  void createsTheNoRedirectTransportWhenNoProxyIsConfigured() {
    final var support = new GoogleAuthHttpProxySupport(ProxyConfiguration.NONE);

    assertThat(support.httpTransportFactory().create())
        .isInstanceOf(NoRedirectHttpTransportFactory.NoRedirectHttpTransport.class);
  }

  @Test
  void returnsTheSameTransportOnEveryCall() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}");
        var support = new GoogleAuthHttpProxySupport(fakeProxy.toProxyConfiguration())) {
      final var factory = support.httpTransportFactory();

      assertThat(factory.create()).isSameAs(factory.create());
    }
  }

  @Test
  void answersTheProxyAuthenticationChallengeWithTheConfiguredCredentials() throws Exception {
    try (var fakeProxy = new FakeProxyServer("proxy-user", "proxy-secret", "{}");
        var support = new GoogleAuthHttpProxySupport(fakeProxy.toProxyConfiguration())) {
      final var transport = support.httpTransportFactory().create();

      assertThat(transport).isInstanceOf(ApacheHttpTransport.class);
      get(transport, "http://192.0.2.2:1/token");

      assertThat(
              fakeProxy.awaitRequestLineContaining(
                  "GET http://192.0.2.2:1/token", Duration.ofSeconds(3)))
          .isTrue();
      assertThat(fakeProxy.lastProxyAuthorizationHeader()).isEqualTo(PROXY_AUTHORIZATION);
    }
  }

  @Test
  void answersTheProxyAuthenticationChallengeOfAProxyConfiguredByHostName() throws Exception {
    try (var fakeProxy = new FakeProxyServer("proxy-user", "proxy-secret", "{}");
        var support = new GoogleAuthHttpProxySupport(fakeProxy.toProxyConfiguration("localhost"))) {
      get(support.httpTransportFactory().create(), "http://192.0.2.2:1/token");

      assertThat(
              fakeProxy.awaitRequestLineContaining(
                  "GET http://192.0.2.2:1/token", Duration.ofSeconds(3)))
          .isTrue();
      assertThat(fakeProxy.lastProxyAuthorizationHeader()).isEqualTo(PROXY_AUTHORIZATION);
    }
  }

  @Test
  void tunnelsHttpsTokenRequestsThroughTheProxyWithTheConfiguredCredentials() throws Exception {
    try (var fakeProxy = new FakeProxyServer("proxy-user", "proxy-secret", "{}");
        var support = new GoogleAuthHttpProxySupport(fakeProxy.toProxyConfiguration())) {
      get(support.httpTransportFactory().create(), "https://192.0.2.2:1/token");

      assertThat(
              fakeProxy.awaitRequestLineContaining(
                  "CONNECT 192.0.2.2:1 HTTP/1.1", Duration.ofSeconds(3)))
          .isTrue();
      assertThat(fakeProxy.lastProxyAuthorizationHeader()).isEqualTo(PROXY_AUTHORIZATION);
    }
  }

  @Test
  void appliesTheCredentialsOfTheHttpsProxyWhenBothProxiesShareHostAndPort() throws Exception {
    try (var fakeProxy = new FakeProxyServer("proxy-user", "proxy-secret", "{}")) {
      final var shared = fakeProxy.toProxyConfiguration().getProxyDetails("http").orElseThrow();
      final ProxyConfiguration proxies =
          scheme ->
              Optional.of(
                  new ProxyDetails(
                      scheme,
                      shared.host(),
                      shared.port(),
                      "http".equals(scheme) ? "http-user" : "proxy-user",
                      "http".equals(scheme) ? "http-secret" : "proxy-secret"));
      try (var support = new GoogleAuthHttpProxySupport(proxies)) {
        get(support.httpTransportFactory().create(), "http://192.0.2.2:1/token");

        assertThat(
                fakeProxy.awaitRequestLineContaining(
                    "GET http://192.0.2.2:1/token", Duration.ofSeconds(3)))
            .isTrue();
        assertThat(fakeProxy.lastProxyAuthorizationHeader()).isEqualTo(PROXY_AUTHORIZATION);
      }
    }
  }

  @Test
  void usesTheJvmProxySettingsForASchemeWithoutAConnectorProxy() throws Exception {
    try (var connectorProxy = new FakeProxyServer(null, null, "{}");
        var jvmProxy = new FakeProxyServer(null, null, "{}")) {
      final var https =
          connectorProxy.toProxyConfiguration().getProxyDetails("https").orElseThrow();
      final ProxyConfiguration httpsOnly =
          scheme -> "https".equals(scheme) ? Optional.of(https) : Optional.empty();
      final var previousHost = System.getProperty("http.proxyHost");
      final var previousPort = System.getProperty("http.proxyPort");
      System.setProperty("http.proxyHost", "127.0.0.1");
      System.setProperty(
          "http.proxyPort",
          String.valueOf(
              jvmProxy.toProxyConfiguration().getProxyDetails("http").orElseThrow().port()));
      try (var support = new GoogleAuthHttpProxySupport(httpsOnly)) {
        get(support.httpTransportFactory().create(), "http://192.0.2.2:1/token");

        assertThat(
                jvmProxy.awaitRequestLineContaining(
                    "GET http://192.0.2.2:1/token", Duration.ofSeconds(3)))
            .isTrue();
        assertThat(connectorProxy.lastRequestLine()).isNull();
      } finally {
        restore("http.proxyHost", previousHost);
        restore("http.proxyPort", previousPort);
      }
    }
  }

  @Test
  void doesNotFollowARedirectOfARequestThroughTheProxy() throws Exception {
    proxyServer.stubFor(
        post("/token")
            .willReturn(
                aResponse()
                    .withStatus(307)
                    .withHeader("Location", proxyServer.baseUrl() + "/target")));
    proxyServer.stubFor(post("/target").willReturn(ok()));
    final ProxyConfiguration proxies =
        scheme ->
            Optional.of(new ProxyDetails(scheme, "localhost", proxyServer.getPort(), null, null));

    try (var support = new GoogleAuthHttpProxySupport(proxies)) {
      final var response =
          support
              .httpTransportFactory()
              .create()
              .createRequestFactory()
              .buildPostRequest(
                  new GenericUrl("http://token-endpoint.invalid/token"), new EmptyContent())
              .setThrowExceptionOnExecuteError(false)
              .execute();

      assertThat(response.getStatusCode()).isEqualTo(307);
    }

    proxyServer.verify(1, postRequestedFor(urlPathEqualTo("/token")));
    proxyServer.verify(0, anyRequestedFor(urlPathEqualTo("/target")));
  }

  private static void restore(String key, @Nullable String value) {
    if (value == null) {
      System.clearProperty(key);
    } else {
      System.setProperty(key, value);
    }
  }

  private static void get(HttpTransport transport, String url) {
    try {
      transport.createRequestFactory().buildGetRequest(new GenericUrl(url)).execute();
    } catch (IOException expected) {
      // the fake proxy does not speak the token protocol, only the recorded request matters
    }
  }
}
