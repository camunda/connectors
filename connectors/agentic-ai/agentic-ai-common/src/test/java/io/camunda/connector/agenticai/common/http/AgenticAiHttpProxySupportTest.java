/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.common.http;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.http.client.client.jdk.proxy.JdkHttpClientProxyConfigurator;
import io.camunda.connector.http.client.client.jdk.proxy.JdkProxyAuthenticator;
import io.camunda.connector.http.client.client.jdk.proxy.JdkProxySelector;
import io.camunda.connector.http.client.proxy.NonProxyHosts;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import java.net.Authenticator;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import uk.org.webcompere.systemstubs.environment.EnvironmentVariables;
import uk.org.webcompere.systemstubs.jupiter.SystemStub;
import uk.org.webcompere.systemstubs.jupiter.SystemStubsExtension;
import uk.org.webcompere.systemstubs.properties.SystemProperties;

@ExtendWith(SystemStubsExtension.class)
class AgenticAiHttpProxySupportTest {

  private static final URI HTTPS_TARGET = URI.create("https://api.example.com/v1");
  private static final URI HTTP_TARGET = URI.create("http://api.example.com/v1");

  @SystemStub
  private SystemProperties systemProperties = new SystemProperties().remove("http.nonProxyHosts");

  @SystemStub
  private EnvironmentVariables environmentVariables =
      new EnvironmentVariables().remove(NonProxyHosts.CONNECTOR_HTTP_NON_PROXY_HOSTS_ENV_VAR);

  @Test
  void shouldConfigureProxyOnHttpClientBuilder() throws Exception {
    var proxyConfig = testProxyConfiguration("proxy.example.com", 8080, "user", "pass");
    var httpProxySupport = new AgenticAiHttpProxySupport(proxyConfig);

    var builder = HttpClient.newBuilder();
    httpProxySupport.getJdkHttpClientProxyConfigurator().configure(builder);
    var client = builder.build();

    assertThat(client.proxy()).isPresent().get().isInstanceOf(JdkProxySelector.class);
    assertThat(client.authenticator()).isPresent().get().isInstanceOf(JdkProxyAuthenticator.class);
    var auth =
        client
            .authenticator()
            .get()
            .requestPasswordAuthenticationInstance(
                "proxy.example.com",
                InetAddress.getByAddress(new byte[] {127, 0, 0, 1}),
                8080,
                "http",
                "Proxy Authentication Required",
                null,
                null,
                Authenticator.RequestorType.PROXY);
    assertThat(auth).isNotNull();
    assertThat(auth.getUserName()).isEqualTo("user");
    assertThat(new String(auth.getPassword())).isEqualTo("pass");
  }

  @Test
  void shouldConfigureProxyWithoutCredentials() throws Exception {
    var proxyConfig = testProxyConfiguration("proxy.example.com", 3128, null, null);
    var httpProxySupport = new AgenticAiHttpProxySupport(proxyConfig);

    var builder = HttpClient.newBuilder();
    httpProxySupport.getJdkHttpClientProxyConfigurator().configure(builder);
    var client = builder.build();

    assertThat(client.proxy()).isPresent().get().isInstanceOf(JdkProxySelector.class);
    // Authenticator is always set when a proxy is configured, but it returns null credentials
    // when none are provided — the actual credential check is handled by JdkProxyAuthenticator
    assertThat(client.authenticator()).isPresent().get().isInstanceOf(JdkProxyAuthenticator.class);
    var auth =
        client
            .authenticator()
            .get()
            .requestPasswordAuthenticationInstance(
                "proxy.example.com",
                InetAddress.getByAddress(new byte[] {127, 0, 0, 1}),
                3128,
                "http",
                "Proxy Authentication Required",
                null,
                null,
                Authenticator.RequestorType.PROXY);
    assertThat(auth).isNull();
  }

  @Test
  void shouldNotConfigureProxyWhenDisabled() {
    var httpProxySupport = new AgenticAiHttpProxySupport(ProxyConfiguration.NONE);

    var builder = HttpClient.newBuilder();
    httpProxySupport.getJdkHttpClientProxyConfigurator().configure(builder);
    var client = builder.build();

    assertThat(client.proxy()).isEmpty();
    assertThat(client.authenticator()).isEmpty();
  }

  @Test
  void shouldExposeProxyConfiguration() {
    var proxyConfig = testProxyConfiguration("proxy.example.com", 8080, "user", "pass");
    var httpProxySupport = new AgenticAiHttpProxySupport(proxyConfig);

    assertThat(httpProxySupport.getProxyConfiguration()).isSameAs(proxyConfig);
  }

  @Test
  void shouldExposeJdkHttpClientProxyConfigurator() {
    var proxyConfig = testProxyConfiguration("proxy.example.com", 8080, "user", "pass");
    var httpProxySupport = new AgenticAiHttpProxySupport(proxyConfig);

    assertThat(httpProxySupport.getJdkHttpClientProxyConfigurator())
        .isNotNull()
        .isInstanceOf(JdkHttpClientProxyConfigurator.class);
  }

  @Test
  void shouldConfigureProxyForHttpOnly() throws Exception {
    ProxyConfiguration httpOnlyProxy =
        protocol -> {
          if (ProxyConfiguration.SCHEME_HTTP.equals(protocol)) {
            return Optional.of(
                new ProxyDetails(
                    ProxyConfiguration.SCHEME_HTTP, "proxy.example.com", 8080, null, null));
          }
          return Optional.empty();
        };
    var httpProxySupport = new AgenticAiHttpProxySupport(httpOnlyProxy);

    var builder = HttpClient.newBuilder();
    httpProxySupport.getJdkHttpClientProxyConfigurator().configure(builder);
    var client = builder.build();

    assertThat(client.proxy()).isPresent().get().isInstanceOf(JdkProxySelector.class);
    assertThat(httpProxySupport.getProxyConfiguration().getProxyDetails("http")).isPresent();
    assertThat(httpProxySupport.getProxyConfiguration().getProxyDetails("https")).isEmpty();
  }

  @Test
  void okHttpProxyReturnsEmptyWhenNoProxyConfiguredForScheme() {
    var httpProxySupport = new AgenticAiHttpProxySupport(ProxyConfiguration.NONE);

    assertThat(httpProxySupport.okHttpProxy(HTTPS_TARGET)).isEmpty();
  }

  @Test
  void okHttpProxyDerivesProxyWithoutCredentials() {
    var proxyConfig = testProxyConfiguration("proxy.example.com", 8080, null, null);
    var httpProxySupport = new AgenticAiHttpProxySupport(proxyConfig);

    var result = httpProxySupport.okHttpProxy(HTTPS_TARGET);

    assertThat(result).isPresent();
    var okHttpProxy = result.get();
    var proxyAddress = (InetSocketAddress) okHttpProxy.proxy().address();
    assertThat(okHttpProxy.proxy().type()).isEqualTo(Proxy.Type.HTTP);
    assertThat(proxyAddress.getHostString()).isEqualTo("proxy.example.com");
    assertThat(proxyAddress.getPort()).isEqualTo(8080);
    assertThat(okHttpProxy.hasCredentials()).isFalse();
    assertThat(okHttpProxy.username()).isNull();
    assertThat(okHttpProxy.password()).isNull();
  }

  @Test
  void okHttpProxyDerivesProxyWithCredentials() {
    var proxyConfig = testProxyConfiguration("proxy.example.com", 8080, "user", "pass");
    var httpProxySupport = new AgenticAiHttpProxySupport(proxyConfig);

    var result = httpProxySupport.okHttpProxy(HTTPS_TARGET);

    assertThat(result).isPresent();
    var okHttpProxy = result.get();
    assertThat(okHttpProxy.hasCredentials()).isTrue();
    assertThat(okHttpProxy.username()).isEqualTo("user");
    assertThat(okHttpProxy.password()).isEqualTo("pass");
  }

  @Test
  void okHttpProxyQueriesProxyDetailsForTheRequestedSchemeOnly() {
    ProxyConfiguration httpOnlyProxy =
        protocol -> {
          if (ProxyConfiguration.SCHEME_HTTP.equals(protocol)) {
            return Optional.of(
                new ProxyDetails(
                    ProxyConfiguration.SCHEME_HTTP, "proxy.example.com", 8080, null, null));
          }
          return Optional.empty();
        };
    var httpProxySupport = new AgenticAiHttpProxySupport(httpOnlyProxy);

    assertThat(httpProxySupport.okHttpProxy(HTTPS_TARGET)).isEmpty();
    assertThat(httpProxySupport.okHttpProxy(HTTP_TARGET)).isPresent();
  }

  @Test
  void okHttpProxyReturnsNoProxyOnlyForANonProxyHost() {
    var httpProxySupport =
        new AgenticAiHttpProxySupport(
            testProxyConfiguration("proxy.example.com", 8080, null, null));

    systemProperties.set("http.nonProxyHosts", "*.internal.example.com");

    assertThat(httpProxySupport.okHttpProxy(URI.create("https://llm.internal.example.com")))
        .contains(new AgenticAiHttpProxySupport.OkHttpProxy(Proxy.NO_PROXY, null, null));
    assertThat(httpProxySupport.okHttpProxy(HTTPS_TARGET).orElseThrow().proxy())
        .isNotEqualTo(Proxy.NO_PROXY);
  }

  @Test
  void okHttpProxyReturnsNoProxyForANonProxyHostFromTheEnvironmentWithoutConnectorProxy() {
    var httpProxySupport = new AgenticAiHttpProxySupport(ProxyConfiguration.NONE);
    environmentVariables.set(
        NonProxyHosts.CONNECTOR_HTTP_NON_PROXY_HOSTS_ENV_VAR, "api.example.com");

    assertThat(httpProxySupport.okHttpProxy(HTTPS_TARGET))
        .contains(new AgenticAiHttpProxySupport.OkHttpProxy(Proxy.NO_PROXY, null, null));
  }

  @Test
  void okHttpProxyReturnsProxyForTargetWithoutParsedHost() {
    var httpProxySupport =
        new AgenticAiHttpProxySupport(
            testProxyConfiguration("proxy.example.com", 8080, null, null));

    systemProperties.set("http.nonProxyHosts", "*");

    assertThat(
            httpProxySupport.okHttpProxy(URI.create("http://my_llm:8080/v1")).orElseThrow().proxy())
        .isNotEqualTo(Proxy.NO_PROXY);
  }

  private static ProxyConfiguration testProxyConfiguration(
      String host, int port, @Nullable String user, @Nullable String password) {
    return protocol -> {
      if (ProxyConfiguration.SCHEME_HTTP.equals(protocol)
          || ProxyConfiguration.SCHEME_HTTPS.equals(protocol)) {
        return Optional.of(
            new ProxyDetails(ProxyConfiguration.SCHEME_HTTP, host, port, user, password));
      }
      return Optional.empty();
    };
  }
}
