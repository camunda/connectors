/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.common.http;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport.OkHttpProxy;
import io.camunda.connector.http.client.client.jdk.proxy.JdkHttpClientProxyConfigurator;
import io.camunda.connector.http.client.client.jdk.proxy.JdkProxyAuthenticator;
import io.camunda.connector.http.client.client.jdk.proxy.JdkProxySelector;
import io.camunda.connector.http.client.proxy.NonProxyHosts;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import java.net.Authenticator;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.Proxy;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import uk.org.webcompere.systemstubs.environment.EnvironmentVariables;
import uk.org.webcompere.systemstubs.jupiter.SystemStub;
import uk.org.webcompere.systemstubs.jupiter.SystemStubsExtension;
import uk.org.webcompere.systemstubs.properties.SystemProperties;

@ExtendWith(SystemStubsExtension.class)
class AgenticAiHttpProxySupportTest {

  private static final URI HTTPS_TARGET = URI.create("https://api.example.com/v1");
  private static final URI HTTP_TARGET = URI.create("http://api.example.com/v1");
  private static final URI INTERNAL_TARGET = URI.create("https://llm.internal.example.com/v1");
  private static final String INTERNAL_PATTERN = "*.internal.example.com";

  private static final OkHttpProxy DIRECT = new OkHttpProxy(Proxy.NO_PROXY, null, null);

  enum NonProxyHostsSource {
    JVM_PROPERTY,
    ENVIRONMENT_VARIABLE
  }

  @SystemStub
  private SystemProperties systemProperties = new SystemProperties().remove("http.nonProxyHosts");

  @SystemStub
  private EnvironmentVariables environmentVariables =
      new EnvironmentVariables().remove(NonProxyHosts.CONNECTOR_HTTP_NON_PROXY_HOSTS_ENV_VAR);

  @Test
  void shouldConfigureProxyOnHttpClientBuilder() throws Exception {
    var proxyConfig = testProxyConfiguration("proxy.example.com", 8080, "user", "pass");

    var client = buildJdkClient(new AgenticAiHttpProxySupport(proxyConfig));

    assertThat(client.proxy()).isPresent().get().isInstanceOf(JdkProxySelector.class);
    assertThat(client.authenticator()).isPresent().get().isInstanceOf(JdkProxyAuthenticator.class);
    var auth = requestProxyCredentials(client, 8080);
    assertThat(auth).isNotNull();
    assertThat(auth.getUserName()).isEqualTo("user");
    assertThat(new String(auth.getPassword())).isEqualTo("pass");
  }

  @Test
  void shouldConfigureProxyWithoutCredentials() throws Exception {
    var proxyConfig = testProxyConfiguration("proxy.example.com", 3128, null, null);

    var client = buildJdkClient(new AgenticAiHttpProxySupport(proxyConfig));

    assertThat(client.proxy()).isPresent().get().isInstanceOf(JdkProxySelector.class);
    // The authenticator is always set when a proxy is configured and returns null credentials
    // when none are provided.
    assertThat(client.authenticator()).isPresent().get().isInstanceOf(JdkProxyAuthenticator.class);
    assertThat(requestProxyCredentials(client, 3128)).isNull();
  }

  @Test
  void shouldNotConfigureProxyWhenDisabled() {
    var client = buildJdkClient(new AgenticAiHttpProxySupport(ProxyConfiguration.NONE));

    assertThat(client.proxy()).isEmpty();
    assertThat(client.authenticator()).isEmpty();
  }

  @Test
  void shouldConfigureProxyForHttpOnly() {
    var httpProxySupport = new AgenticAiHttpProxySupport(httpOnlyProxyConfiguration());

    var client = buildJdkClient(httpProxySupport);

    assertThat(client.proxy()).isPresent().get().isInstanceOf(JdkProxySelector.class);
    assertThat(httpProxySupport.getProxyConfiguration().getProxyDetails("http")).isPresent();
    assertThat(httpProxySupport.getProxyConfiguration().getProxyDetails("https")).isEmpty();
  }

  @Test
  void shouldExposeProxyConfiguration() {
    var proxyConfig = testProxyConfiguration("proxy.example.com", 8080, "user", "pass");
    var httpProxySupport = new AgenticAiHttpProxySupport(proxyConfig);

    assertThat(httpProxySupport.getProxyConfiguration()).isSameAs(proxyConfig);
  }

  @Test
  void shouldExposeJdkHttpClientProxyConfigurator() {
    var httpProxySupport = new AgenticAiHttpProxySupport(ProxyConfiguration.NONE);

    assertThat(httpProxySupport.getJdkHttpClientProxyConfigurator())
        .isNotNull()
        .isInstanceOf(JdkHttpClientProxyConfigurator.class);
  }

  @Test
  void shouldReturnEmptyOkHttpProxyWhenNoProxyIsConfigured() {
    var httpProxySupport = new AgenticAiHttpProxySupport(ProxyConfiguration.NONE);

    assertThat(httpProxySupport.okHttpProxy(HTTPS_TARGET)).isEmpty();
  }

  @Test
  void shouldDeriveOkHttpProxyWithoutCredentials() {
    var httpProxySupport =
        new AgenticAiHttpProxySupport(
            testProxyConfiguration("proxy.example.com", 8080, null, null));

    var okHttpProxy = httpProxySupport.okHttpProxy(HTTPS_TARGET).orElseThrow();

    var proxyAddress = (InetSocketAddress) okHttpProxy.proxy().address();
    assertThat(okHttpProxy.proxy().type()).isEqualTo(Proxy.Type.HTTP);
    assertThat(proxyAddress.getHostString()).isEqualTo("proxy.example.com");
    assertThat(proxyAddress.getPort()).isEqualTo(8080);
    assertThat(okHttpProxy.hasCredentials()).isFalse();
    assertThat(okHttpProxy.username()).isNull();
    assertThat(okHttpProxy.password()).isNull();
  }

  @Test
  void shouldDeriveOkHttpProxyWithCredentials() {
    var httpProxySupport =
        new AgenticAiHttpProxySupport(
            testProxyConfiguration("proxy.example.com", 8080, "user", "pass"));

    var okHttpProxy = httpProxySupport.okHttpProxy(HTTPS_TARGET).orElseThrow();

    assertThat(okHttpProxy.hasCredentials()).isTrue();
    assertThat(okHttpProxy.username()).isEqualTo("user");
    assertThat(okHttpProxy.password()).isEqualTo("pass");
  }

  @Test
  void shouldDeriveOkHttpProxyWithoutCredentialsWhenThePasswordIsMissing() {
    var httpProxySupport =
        new AgenticAiHttpProxySupport(
            testProxyConfiguration("proxy.example.com", 8080, "user", null));

    var okHttpProxy = httpProxySupport.okHttpProxy(HTTPS_TARGET).orElseThrow();

    assertThat(okHttpProxy.hasCredentials()).isFalse();
    assertThat(okHttpProxy.username()).isNull();
    assertThat(okHttpProxy.password()).isNull();
  }

  @ParameterizedTest
  @NullAndEmptySource
  void shouldNotHaveCredentialsWithoutAPassword(@Nullable String password) {
    assertThat(new OkHttpProxy(Proxy.NO_PROXY, "user", password).hasCredentials()).isFalse();
  }

  @Test
  void shouldQueryOkHttpProxyForTheSchemeOfTheTargetOnly() {
    var httpProxySupport = new AgenticAiHttpProxySupport(httpOnlyProxyConfiguration());

    assertThat(httpProxySupport.okHttpProxy(HTTPS_TARGET)).isEmpty();
    assertThat(httpProxySupport.okHttpProxy(HTTP_TARGET)).isPresent();
  }

  @ParameterizedTest
  @EnumSource(NonProxyHostsSource.class)
  void shouldConnectDirectlyToANonProxyHostWhenAProxyIsConfigured(NonProxyHostsSource source) {
    var httpProxySupport =
        new AgenticAiHttpProxySupport(
            testProxyConfiguration("proxy.example.com", 8080, null, null));
    setNonProxyHosts(source, INTERNAL_PATTERN);

    assertThat(httpProxySupport.okHttpProxy(INTERNAL_TARGET)).contains(DIRECT);
    assertThat(httpProxySupport.okHttpProxy(HTTPS_TARGET).orElseThrow().proxy())
        .isNotEqualTo(Proxy.NO_PROXY);
  }

  @ParameterizedTest
  @EnumSource(NonProxyHostsSource.class)
  void shouldMatchANonProxyHostIgnoringCase(NonProxyHostsSource source) {
    var httpProxySupport =
        new AgenticAiHttpProxySupport(
            testProxyConfiguration("proxy.example.com", 8080, null, null));

    setNonProxyHosts(source, INTERNAL_PATTERN);
    assertThat(httpProxySupport.okHttpProxy(URI.create("https://LLM.Internal.Example.COM/v1")))
        .contains(DIRECT);

    setNonProxyHosts(source, "*.Internal.Example.COM");
    assertThat(httpProxySupport.okHttpProxy(URI.create("https://LLM.Internal.Example.COM/v1")))
        .contains(DIRECT);
    assertThat(httpProxySupport.okHttpProxy(INTERNAL_TARGET)).contains(DIRECT);
  }

  @ParameterizedTest
  @EnumSource(NonProxyHostsSource.class)
  void shouldConnectDirectlyToANonProxyHostWhenNoProxyIsConfigured(NonProxyHostsSource source) {
    var httpProxySupport = new AgenticAiHttpProxySupport(ProxyConfiguration.NONE);
    setNonProxyHosts(source, INTERNAL_PATTERN);

    assertThat(httpProxySupport.okHttpProxy(INTERNAL_TARGET)).contains(DIRECT);
    assertThat(httpProxySupport.okHttpProxy(HTTPS_TARGET)).isEmpty();
  }

  @ParameterizedTest
  @EnumSource(NonProxyHostsSource.class)
  void shouldUseTheProxyForATargetWithoutParsedHost(NonProxyHostsSource source) {
    var httpProxySupport =
        new AgenticAiHttpProxySupport(
            testProxyConfiguration("proxy.example.com", 8080, null, null));
    setNonProxyHosts(source, "*");

    assertThat(
            httpProxySupport.okHttpProxy(URI.create("http://my_llm:8080/v1")).orElseThrow().proxy())
        .isNotEqualTo(Proxy.NO_PROXY);
  }

  private void setNonProxyHosts(NonProxyHostsSource source, String pattern) {
    switch (source) {
      case JVM_PROPERTY -> systemProperties.set("http.nonProxyHosts", pattern);
      case ENVIRONMENT_VARIABLE ->
          environmentVariables.set(NonProxyHosts.CONNECTOR_HTTP_NON_PROXY_HOSTS_ENV_VAR, pattern);
    }
  }

  private static HttpClient buildJdkClient(AgenticAiHttpProxySupport httpProxySupport) {
    var builder = HttpClient.newBuilder();
    httpProxySupport.getJdkHttpClientProxyConfigurator().configure(builder);
    return builder.build();
  }

  private static PasswordAuthentication requestProxyCredentials(HttpClient client, int port) {
    try {
      return client
          .authenticator()
          .orElseThrow()
          .requestPasswordAuthenticationInstance(
              "proxy.example.com",
              InetAddress.getByAddress(new byte[] {127, 0, 0, 1}),
              port,
              "http",
              "Proxy Authentication Required",
              null,
              null,
              Authenticator.RequestorType.PROXY);
    } catch (UnknownHostException e) {
      throw new IllegalStateException(e);
    }
  }

  private static ProxyConfiguration httpOnlyProxyConfiguration() {
    return protocol -> {
      if (ProxyConfiguration.SCHEME_HTTP.equals(protocol)) {
        return Optional.of(
            new ProxyDetails(
                ProxyConfiguration.SCHEME_HTTP, "proxy.example.com", 8080, null, null));
      }
      return Optional.empty();
    };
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
