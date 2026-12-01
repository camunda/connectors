/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.proxy.google;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.api.client.http.GenericUrl;
import com.google.api.client.http.HttpTransport;
import com.google.api.client.http.apache.ApacheHttpTransport;
import com.google.api.client.http.javanet.NetHttpTransport;
import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import java.io.IOException;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class GoogleAuthHttpProxySupportTest {

  private static final String PROXY_AUTHORIZATION = "Basic cHJveHktdXNlcjpwcm94eS1zZWNyZXQ=";

  @Test
  void createsTheDefaultTransportWhenNoProxyIsConfigured() {
    final var support = new GoogleAuthHttpProxySupport(ProxyConfiguration.NONE);

    assertThat(support.httpTransportFactory().create()).isInstanceOf(NetHttpTransport.class);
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
  void createsANewTransportAfterClose() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}");
        var support = new GoogleAuthHttpProxySupport(fakeProxy.toProxyConfiguration())) {
      final var factory = support.httpTransportFactory();
      final var first = factory.create();

      support.close();

      assertThat(factory.create()).isNotSameAs(first);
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

  private static void get(HttpTransport transport, String url) {
    try {
      transport.createRequestFactory().buildGetRequest(new GenericUrl(url)).execute();
    } catch (IOException expected) {
      // the fake proxy does not speak the token protocol, only the recorded request matters
    }
  }
}
