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
import com.sun.net.httpserver.HttpServer;
import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import java.io.IOException;
import java.net.Authenticator;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.http.auth.AuthScope;
import org.apache.http.auth.UsernamePasswordCredentials;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class GoogleAuthHttpProxySupportTest {

  private static final String PROXY_AUTHORIZATION = "Basic cHJveHktdXNlcjpwcm94eS1zZWNyZXQ=";

  private static final Authenticator JVM_AUTHENTICATOR =
      new Authenticator() {
        @Override
        protected PasswordAuthentication getPasswordAuthentication() {
          return getRequestorType() == RequestorType.PROXY
              ? new PasswordAuthentication("jvm-user", "jvm-secret".toCharArray())
              : new PasswordAuthentication("server-user", "server-secret".toCharArray());
        }
      };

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
  void answersTheJvmProxyChallengeWithTheProxyCredentialsOfTheJvmAuthenticator() throws Exception {
    try (var connectorProxy = new FakeProxyServer(null, null, "{}");
        var jvmProxy = new FakeProxyServer("jvm-user", "jvm-secret", "{}")) {
      final var http = connectorProxy.toProxyConfiguration().getProxyDetails("http").orElseThrow();
      final ProxyConfiguration httpOnly =
          scheme -> "http".equals(scheme) ? Optional.of(http) : Optional.empty();
      final var previousHost = System.getProperty("https.proxyHost");
      final var previousPort = System.getProperty("https.proxyPort");
      final var previousAuthenticator = Authenticator.getDefault();
      System.setProperty("https.proxyHost", "127.0.0.1");
      System.setProperty(
          "https.proxyPort",
          String.valueOf(
              jvmProxy.toProxyConfiguration().getProxyDetails("https").orElseThrow().port()));
      Authenticator.setDefault(JVM_AUTHENTICATOR);
      try (var support = new GoogleAuthHttpProxySupport(httpOnly)) {
        get(support.httpTransportFactory().create(), "https://192.0.2.2:1/token");

        assertThat(
                jvmProxy.awaitRequestLineContaining(
                    "CONNECT 192.0.2.2:1 HTTP/1.1", Duration.ofSeconds(3)))
            .isTrue();
        assertThat(jvmProxy.lastProxyAuthorizationHeader())
            .isEqualTo("Basic anZtLXVzZXI6anZtLXNlY3JldA==");
        assertThat(connectorProxy.lastRequestLine()).isNull();
      } finally {
        restore("https.proxyHost", previousHost);
        restore("https.proxyPort", previousPort);
        Authenticator.setDefault(previousAuthenticator);
      }
    }
  }

  @Test
  void doesNotAnswerTheChallengeOfAConnectorProxyWithoutCredentialsWithJvmCredentials()
      throws Exception {
    try (var connectorProxy = new FakeProxyServer("connector-user", "connector-secret", "{}")) {
      final var port = connectorProxy.toProxyConfiguration().getProxyDetails("http").orElseThrow();
      final ProxyConfiguration withoutCredentials =
          scheme -> Optional.of(new ProxyDetails(scheme, port.host(), port.port(), null, null));
      final var previousAuthenticator = Authenticator.getDefault();
      Authenticator.setDefault(JVM_AUTHENTICATOR);
      try (var support = new GoogleAuthHttpProxySupport(withoutCredentials)) {
        get(support.httpTransportFactory().create(), "http://192.0.2.2:1/token");

        assertThat(
                connectorProxy.awaitRequestLineContaining(
                    "GET http://192.0.2.2:1/token", Duration.ofSeconds(3)))
            .isTrue();
        assertThat(connectorProxy.lastProxyAuthorizationHeader()).isNull();
      } finally {
        Authenticator.setDefault(previousAuthenticator);
      }
    }
  }

  @Test
  void doesNotAnswerAServerChallengeWithTheJvmProxyCredentials() throws Exception {
    final List<Boolean> authorized = new CopyOnWriteArrayList<>();
    final var server =
        HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/token",
        exchange -> {
          authorized.add(exchange.getRequestHeaders().containsKey("Authorization"));
          exchange.getResponseHeaders().add("WWW-Authenticate", "Basic realm=\"token\"");
          exchange.sendResponseHeaders(401, -1);
          exchange.close();
        });
    server.start();
    final var previousAuthenticator = Authenticator.getDefault();
    Authenticator.setDefault(JVM_AUTHENTICATOR);
    try (var connectorProxy = new FakeProxyServer(null, null, "{}")) {
      final var https =
          connectorProxy.toProxyConfiguration().getProxyDetails("https").orElseThrow();
      final ProxyConfiguration httpsOnly =
          scheme -> "https".equals(scheme) ? Optional.of(https) : Optional.empty();
      try (var support = new GoogleAuthHttpProxySupport(httpsOnly)) {
        get(
            support.httpTransportFactory().create(),
            "http://127.0.0.1:" + server.getAddress().getPort() + "/token");

        assertThat(authorized).containsExactly(false);
      }
    } finally {
      Authenticator.setDefault(previousAuthenticator);
      server.stop(0);
    }
  }

  @Test
  void doesNotAnswerAProxyChallengeOfADirectlyReachedServerWithTheJvmProxyCredentials()
      throws Exception {
    final List<Boolean> authorized = new CopyOnWriteArrayList<>();
    final var server =
        HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/token",
        exchange -> {
          authorized.add(exchange.getRequestHeaders().containsKey("Proxy-Authorization"));
          exchange.getResponseHeaders().add("Proxy-Authenticate", "Basic realm=\"token\"");
          exchange.sendResponseHeaders(407, -1);
          exchange.close();
        });
    server.start();
    final var previousAuthenticator = Authenticator.getDefault();
    Authenticator.setDefault(JVM_AUTHENTICATOR);
    try (var connectorProxy = new FakeProxyServer(null, null, "{}")) {
      final var https =
          connectorProxy.toProxyConfiguration().getProxyDetails("https").orElseThrow();
      final ProxyConfiguration httpsOnly =
          scheme -> "https".equals(scheme) ? Optional.of(https) : Optional.empty();
      try (var support = new GoogleAuthHttpProxySupport(httpsOnly)) {
        get(
            support.httpTransportFactory().create(),
            "http://127.0.0.1:" + server.getAddress().getPort() + "/token");

        assertThat(authorized).containsExactly(false);
      }
    } finally {
      Authenticator.setDefault(previousAuthenticator);
      server.stop(0);
    }
  }

  @Test
  void appliesTheDefaultPortOfTheJvmProxyWhenTheProxyPortPropertyIsMissing() {
    final var keys =
        List.of("https.proxyHost", "https.proxyPort", "https.proxyUser", "https.proxyPassword");
    final var previous = keys.stream().map(System::getProperty).toList();
    final var previousAuthenticator = Authenticator.getDefault();
    System.setProperty("https.proxyHost", "jvm-proxy.example");
    System.clearProperty("https.proxyPort");
    System.setProperty("https.proxyUser", "jvm-user");
    System.setProperty("https.proxyPassword", "jvm-secret");
    Authenticator.setDefault(null);
    try {
      final var provider =
          new GoogleAuthHttpProxySupport.ProxyCredentialsProvider(Set.of("jvm-proxy.example:443"));

      assertThat(provider.getCredentials(new AuthScope("jvm-proxy.example", 443)))
          .isEqualTo(new UsernamePasswordCredentials("jvm-user", "jvm-secret"));
    } finally {
      for (int i = 0; i < keys.size(); i++) {
        restore(keys.get(i), previous.get(i));
      }
      Authenticator.setDefault(previousAuthenticator);
    }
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
