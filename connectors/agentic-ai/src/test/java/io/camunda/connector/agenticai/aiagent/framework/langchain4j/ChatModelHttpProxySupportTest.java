/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.framework.langchain4j;

import static io.camunda.connector.http.client.proxy.ProxyConfiguration.SCHEME_HTTP;
import static io.camunda.connector.http.client.proxy.ProxyConfiguration.SCHEME_HTTPS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.notNull;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.azure.core.http.ProxyOptions;
import io.camunda.connector.agenticai.aiagent.proxy.OkHttpProxyAuthenticator;
import io.camunda.connector.http.client.client.jdk.proxy.JdkHttpClientProxyConfigurator;
import io.camunda.connector.http.client.proxy.NonProxyHosts;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.util.Optional;
import java.util.stream.Stream;
import okhttp3.Authenticator;
import okhttp3.Credentials;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.http.apache.ApacheHttpClient;

@ExtendWith(MockitoExtension.class)
class ChatModelHttpProxySupportTest {

  private static final String PROXY_HOST = "proxy.example.com";
  private static final int PROXY_PORT = 8080;
  private static final String PROXY_USER = "proxyuser";
  private static final String PROXY_PASSWORD = "proxypass";

  private static final String HTTPS_ENDPOINT = "https://example.com";
  private static final String HTTP_ENDPOINT = "http://example.com";

  private static final String NON_PROXY_HOST_LOCALHOST = "localhost";
  private static final String NON_PROXY_HOST_LOCALHOST_REGEX = "localhost.*";
  private static final String NON_PROXY_HOST_127 = "127\\.0\\.0\\.1";
  private static final String NON_PROXY_HOST_INTERNAL = "*.internal.com";

  @Mock private ProxyConfiguration proxyConfiguration;
  @Mock private JdkHttpClientProxyConfigurator jdkProxyConfigurator;

  private ChatModelHttpProxySupport proxySupport;

  @BeforeEach
  void setUp() {
    proxySupport = new ChatModelHttpProxySupport(proxyConfiguration, jdkProxyConfigurator);
  }

  @Nested
  class CreateJdkHttpClientBuilder {

    @Test
    void shouldCreateJdkHttpClientBuilderWithProxyConfiguration() {
      // when
      ChatModelHttpProxySupport.CloseableJdkHttpClientBuilder result =
          proxySupport.createJdkHttpClientBuilder();

      // then
      assertThat(result).isNotNull();
      verify(jdkProxyConfigurator).configure(any(HttpClient.Builder.class));
    }
  }

  @Nested
  class CreateAwsHttpClientBuilder {

    @Test
    void shouldConfigureProxyForHttpsEndpoint() {
      // given
      when(proxyConfiguration.getProxyDetails(SCHEME_HTTPS)).thenReturn(Optional.empty());

      ApacheHttpClient.Builder httpClientBuilder =
          Mockito.mock(ApacheHttpClient.Builder.class, Answers.RETURNS_SELF);

      try (MockedStatic<ApacheHttpClient> apacheMock = mockStatic(ApacheHttpClient.class)) {
        apacheMock.when(ApacheHttpClient::builder).thenReturn(httpClientBuilder);

        // when
        ApacheHttpClient.Builder result =
            proxySupport.createAwsHttpClientBuilder(URI.create("https://bedrock.amazonaws.com"));

        // then
        assertThat(result).isSameAs(httpClientBuilder);
        verify(proxyConfiguration).getProxyDetails(SCHEME_HTTPS);
        verify(httpClientBuilder)
            .proxyConfiguration(
                notNull(software.amazon.awssdk.http.apache.ProxyConfiguration.class));
      }
    }

    @Test
    void shouldConfigureProxyForHttpEndpoint() {
      // given
      when(proxyConfiguration.getProxyDetails(SCHEME_HTTP)).thenReturn(Optional.empty());

      ApacheHttpClient.Builder httpClientBuilder =
          Mockito.mock(ApacheHttpClient.Builder.class, Answers.RETURNS_SELF);

      try (MockedStatic<ApacheHttpClient> apacheMock = mockStatic(ApacheHttpClient.class)) {
        apacheMock.when(ApacheHttpClient::builder).thenReturn(httpClientBuilder);

        // when
        proxySupport.createAwsHttpClientBuilder(URI.create("http://localhost:8080"));

        // then
        verify(proxyConfiguration).getProxyDetails(SCHEME_HTTP);
      }
    }

    @Test
    void shouldDefaultToHttpsSchemeWhenEndpointIsNull() {
      // given
      when(proxyConfiguration.getProxyDetails(SCHEME_HTTPS)).thenReturn(Optional.empty());

      ApacheHttpClient.Builder httpClientBuilder =
          Mockito.mock(ApacheHttpClient.Builder.class, Answers.RETURNS_SELF);

      try (MockedStatic<ApacheHttpClient> apacheMock = mockStatic(ApacheHttpClient.class)) {
        apacheMock.when(ApacheHttpClient::builder).thenReturn(httpClientBuilder);

        // when
        proxySupport.createAwsHttpClientBuilder(null);

        // then
        verify(proxyConfiguration).getProxyDetails(SCHEME_HTTPS);
      }
    }

    @Test
    void shouldCreateAwsProxyConfigurationWithoutProxy() {
      // given
      when(proxyConfiguration.getProxyDetails(SCHEME_HTTPS)).thenReturn(Optional.empty());

      // when
      var result = proxySupport.createAwsProxyConfiguration(SCHEME_HTTPS);

      // then
      assertThat(result).isNotNull();
      assertThat(result.host()).isNull();
      assertThat(result.username()).isNull();
      assertThat(result.password()).isNull();
      // Default scheme is HTTP when no proxy configured and useSystemPropertyValues is true
      assertThat(result.scheme()).isEqualTo(SCHEME_HTTP);
      verify(proxyConfiguration).getProxyDetails(SCHEME_HTTPS);
    }

    @Test
    void shouldCreateAwsProxyConfigurationWithProxy() {
      // given
      var proxyDetails = new ProxyDetails(SCHEME_HTTPS, PROXY_HOST, PROXY_PORT, null, null);
      when(proxyConfiguration.getProxyDetails(SCHEME_HTTPS)).thenReturn(Optional.of(proxyDetails));

      try (MockedStatic<NonProxyHosts> nonProxyHostsMock = mockStatic(NonProxyHosts.class)) {
        nonProxyHostsMock
            .when(NonProxyHosts::getNonProxyHostRegexPatterns)
            .thenReturn(Stream.of(NON_PROXY_HOST_LOCALHOST_REGEX, NON_PROXY_HOST_127));

        // when
        var result = proxySupport.createAwsProxyConfiguration(SCHEME_HTTPS);

        // then
        assertThat(result).isNotNull();
        assertThat(result.host()).isEqualTo(PROXY_HOST);
        assertThat(result.port()).isEqualTo(PROXY_PORT);
        assertThat(result.scheme()).isEqualTo(SCHEME_HTTPS);
        assertThat(result.nonProxyHosts())
            .containsExactlyInAnyOrder(NON_PROXY_HOST_LOCALHOST_REGEX, NON_PROXY_HOST_127);
        assertThat(result.username()).isNull();
        assertThat(result.password()).isNull();
        verify(proxyConfiguration).getProxyDetails(SCHEME_HTTPS);
        nonProxyHostsMock.verify(NonProxyHosts::getNonProxyHostRegexPatterns);
      }
    }

    @Test
    void shouldCreateAwsProxyConfigurationProxyAndCredentials() {
      // given
      var proxyDetails =
          new ProxyDetails(SCHEME_HTTPS, PROXY_HOST, PROXY_PORT, PROXY_USER, PROXY_PASSWORD);
      when(proxyConfiguration.getProxyDetails(SCHEME_HTTPS)).thenReturn(Optional.of(proxyDetails));

      try (MockedStatic<NonProxyHosts> nonProxyHostsMock = mockStatic(NonProxyHosts.class)) {
        nonProxyHostsMock
            .when(NonProxyHosts::getNonProxyHostRegexPatterns)
            .thenReturn(Stream.of(NON_PROXY_HOST_LOCALHOST_REGEX));

        // when
        var result = proxySupport.createAwsProxyConfiguration(SCHEME_HTTPS);

        // then
        assertThat(result).isNotNull();
        assertThat(result.host()).isEqualTo(PROXY_HOST);
        assertThat(result.port()).isEqualTo(PROXY_PORT);
        assertThat(result.scheme()).isEqualTo(SCHEME_HTTPS);
        assertThat(result.nonProxyHosts()).containsExactly(NON_PROXY_HOST_LOCALHOST_REGEX);
        assertThat(result.username()).isEqualTo(PROXY_USER);
        assertThat(result.password()).isEqualTo(PROXY_PASSWORD);
        verify(proxyConfiguration).getProxyDetails(SCHEME_HTTPS);
      }
    }

    @Test
    void shouldHandleHttpScheme() {
      // given
      var proxyDetails = new ProxyDetails(SCHEME_HTTP, PROXY_HOST, PROXY_PORT, null, null);
      when(proxyConfiguration.getProxyDetails(SCHEME_HTTP)).thenReturn(Optional.of(proxyDetails));

      try (MockedStatic<NonProxyHosts> nonProxyHostsMock = mockStatic(NonProxyHosts.class)) {
        nonProxyHostsMock
            .when(NonProxyHosts::getNonProxyHostRegexPatterns)
            .thenReturn(Stream.empty());

        // when
        var result = proxySupport.createAwsProxyConfiguration(SCHEME_HTTP);

        // then
        assertThat(result).isNotNull();
        assertThat(result.host()).isEqualTo(PROXY_HOST);
        assertThat(result.port()).isEqualTo(PROXY_PORT);
        assertThat(result.scheme()).isEqualTo(SCHEME_HTTP);
        assertThat(result.nonProxyHosts()).isEmpty();
        assertThat(result.username()).isNull();
        assertThat(result.password()).isNull();
        verify(proxyConfiguration).getProxyDetails(SCHEME_HTTP);
      }
    }
  }

  @Nested
  class CreateAzureProxyOptions {

    @Test
    void shouldReturnEmptyWhenNoProxyConfigured() {
      // given
      when(proxyConfiguration.getProxyDetails(SCHEME_HTTPS)).thenReturn(Optional.empty());

      // when
      Optional<ProxyOptions> result = proxySupport.createAzureProxyOptions(HTTPS_ENDPOINT);

      // then
      assertThat(result).isEmpty();
    }

    @Test
    void shouldCreateProxyOptionsWithProxy() {
      // given
      var proxyDetails = new ProxyDetails(SCHEME_HTTPS, PROXY_HOST, PROXY_PORT, null, null);
      when(proxyConfiguration.getProxyDetails(SCHEME_HTTPS)).thenReturn(Optional.of(proxyDetails));

      try (MockedStatic<NonProxyHosts> nonProxyHostsMock = mockStatic(NonProxyHosts.class)) {
        nonProxyHostsMock
            .when(NonProxyHosts::getNonProxyHostsPatterns)
            .thenReturn(Stream.of(NON_PROXY_HOST_LOCALHOST, NON_PROXY_HOST_INTERNAL));

        // when
        Optional<ProxyOptions> result = proxySupport.createAzureProxyOptions(HTTPS_ENDPOINT);

        // then
        assertThat(result).isPresent();
        ProxyOptions proxyOptions = result.get();
        assertThat(proxyOptions.getType()).isEqualTo(ProxyOptions.Type.HTTP);
        assertThat(proxyOptions.getAddress().getHostName()).isEqualTo(PROXY_HOST);
        assertThat(proxyOptions.getAddress().getPort()).isEqualTo(PROXY_PORT);
        // Non-proxy hosts are joined with pipe separator
        String nonProxyHosts = proxyOptions.getNonProxyHosts();
        assertThat(nonProxyHosts).isNotEmpty();
        assertThat(nonProxyHosts.split("\\|")).hasSize(2);
        // Credentials should not be set
        assertThat(proxyOptions.getUsername()).isNull();
      }
    }

    @Test
    void shouldCreateProxyOptionsWithProxyAndCredentials() {
      // given
      var proxyDetails =
          new ProxyDetails(SCHEME_HTTPS, PROXY_HOST, PROXY_PORT, PROXY_USER, PROXY_PASSWORD);
      when(proxyConfiguration.getProxyDetails(SCHEME_HTTPS)).thenReturn(Optional.of(proxyDetails));

      try (MockedStatic<NonProxyHosts> nonProxyHostsMock = mockStatic(NonProxyHosts.class)) {
        nonProxyHostsMock
            .when(NonProxyHosts::getNonProxyHostsPatterns)
            .thenReturn(Stream.of(NON_PROXY_HOST_LOCALHOST));

        // when
        Optional<ProxyOptions> result = proxySupport.createAzureProxyOptions(HTTPS_ENDPOINT);

        // then
        assertThat(result).isPresent();
        ProxyOptions proxyOptions = result.get();
        assertThat(proxyOptions.getType()).isEqualTo(ProxyOptions.Type.HTTP);
        assertThat(proxyOptions.getAddress().getHostName()).isEqualTo(PROXY_HOST);
        assertThat(proxyOptions.getAddress().getPort()).isEqualTo(PROXY_PORT);
        assertThat(proxyOptions.getNonProxyHosts()).isNotEmpty();
        // Verify credentials were set correctly
        assertThat(proxyOptions.getUsername()).isEqualTo(PROXY_USER);
        assertThat(proxyOptions.getPassword()).isEqualTo(PROXY_PASSWORD);
      }
    }

    @Test
    void shouldHandleHttpScheme() {
      // given
      var proxyDetails = new ProxyDetails(SCHEME_HTTP, PROXY_HOST, PROXY_PORT, null, null);
      when(proxyConfiguration.getProxyDetails(SCHEME_HTTP)).thenReturn(Optional.of(proxyDetails));

      try (MockedStatic<NonProxyHosts> nonProxyHostsMock = mockStatic(NonProxyHosts.class)) {
        nonProxyHostsMock.when(NonProxyHosts::getNonProxyHostsPatterns).thenReturn(Stream.empty());

        // when
        Optional<ProxyOptions> result = proxySupport.createAzureProxyOptions(HTTP_ENDPOINT);

        // then
        assertThat(result).isPresent();
        ProxyOptions proxyOptions = result.get();
        assertThat(proxyOptions.getType()).isEqualTo(ProxyOptions.Type.HTTP);
        assertThat(proxyOptions.getAddress().getHostName()).isEqualTo(PROXY_HOST);
        assertThat(proxyOptions.getAddress().getPort()).isEqualTo(PROXY_PORT);
        verify(proxyConfiguration).getProxyDetails(SCHEME_HTTP);
      }
    }

    @Test
    void shouldThrowExceptionWhenEndpointHasNoScheme() {
      // when/then
      String endpointWithoutScheme = "example.com";
      assertThatThrownBy(() -> proxySupport.createAzureProxyOptions(endpointWithoutScheme))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("Invalid endpoint URI: " + endpointWithoutScheme);
    }

    @Test
    void shouldHandleDuplicateNonProxyHosts() {
      // given
      var proxyDetails = new ProxyDetails(SCHEME_HTTPS, PROXY_HOST, PROXY_PORT, null, null);
      when(proxyConfiguration.getProxyDetails(SCHEME_HTTPS)).thenReturn(Optional.of(proxyDetails));

      try (MockedStatic<NonProxyHosts> nonProxyHostsMock = mockStatic(NonProxyHosts.class)) {
        // Simulate duplicates that should be removed by .distinct()
        nonProxyHostsMock
            .when(NonProxyHosts::getNonProxyHostsPatterns)
            .thenReturn(
                Stream.of(
                    NON_PROXY_HOST_LOCALHOST,
                    NON_PROXY_HOST_LOCALHOST,
                    NON_PROXY_HOST_INTERNAL,
                    NON_PROXY_HOST_LOCALHOST));

        // when
        Optional<ProxyOptions> result = proxySupport.createAzureProxyOptions(HTTPS_ENDPOINT);

        // then
        assertThat(result).isPresent();
        ProxyOptions proxyOptions = result.get();
        // Verify duplicates were removed - nonProxyHosts should contain unique patterns only
        String nonProxyHosts = proxyOptions.getNonProxyHosts();
        assertThat(nonProxyHosts).isNotEmpty();
        // After distinct(), should only have 2 unique patterns
        String[] patterns = nonProxyHosts.split("\\|");
        assertThat(patterns).hasSize(2);
      }
    }
  }

  @Nested
  class CreateGoogleGenAiHttpClient {

    private static final String REGION = "us-central1";
    private static final String GLOBAL_REGION = "global";

    @Test
    void shouldReturnEmptyWhenNoProxyConfigured() {
      // given
      when(proxyConfiguration.getProxyDetails(SCHEME_HTTPS)).thenReturn(Optional.empty());

      try (MockedStatic<NonProxyHosts> nonProxyHostsMock = mockStatic(NonProxyHosts.class)) {
        nonProxyHostsMock.when(() -> NonProxyHosts.isNonProxyHost(any())).thenReturn(false);

        // when
        var result = proxySupport.createGoogleGenAiHttpClient(HTTPS_ENDPOINT, REGION);

        // then
        assertThat(result).isEmpty();
      }
    }

    @Test
    void shouldCreateClientForCustomEndpoint() {
      // given
      var proxyDetails = new ProxyDetails(SCHEME_HTTPS, PROXY_HOST, PROXY_PORT, null, null);
      when(proxyConfiguration.getProxyDetails(SCHEME_HTTPS)).thenReturn(Optional.of(proxyDetails));

      try (MockedStatic<NonProxyHosts> nonProxyHostsMock = mockStatic(NonProxyHosts.class)) {
        nonProxyHostsMock.when(() -> NonProxyHosts.isNonProxyHost(any())).thenReturn(false);

        // when
        var result = proxySupport.createGoogleGenAiHttpClient(HTTPS_ENDPOINT, REGION);

        // then
        assertThat(result).isPresent();
        var client = result.get();
        assertThat(client.proxy()).isNotNull();
        assertThat(client.proxy().type()).isEqualTo(Proxy.Type.HTTP);
        assertThat(client.proxy().address())
            .isEqualTo(new InetSocketAddress(PROXY_HOST, PROXY_PORT));
        assertThat(client.proxyAuthenticator()).isSameAs(Authenticator.NONE);
        assertThat(client.followRedirects()).isFalse();
        nonProxyHostsMock.verify(() -> NonProxyHosts.isNonProxyHost("example.com"));
      }
    }

    @Test
    void shouldCreateClientWithoutProxyAuthenticatorWhenThePasswordIsMissing() {
      // given
      var proxyDetails = new ProxyDetails(SCHEME_HTTPS, PROXY_HOST, PROXY_PORT, PROXY_USER, null);
      when(proxyConfiguration.getProxyDetails(SCHEME_HTTPS)).thenReturn(Optional.of(proxyDetails));

      try (MockedStatic<NonProxyHosts> nonProxyHostsMock = mockStatic(NonProxyHosts.class)) {
        nonProxyHostsMock.when(() -> NonProxyHosts.isNonProxyHost(any())).thenReturn(false);

        // when
        var result = proxySupport.createGoogleGenAiHttpClient(HTTPS_ENDPOINT, REGION);

        // then
        assertThat(result).isPresent();
        assertThat(result.get().proxyAuthenticator()).isSameAs(Authenticator.NONE);
      }
    }

    @Test
    void shouldCreateClientWithoutTimeouts() {
      // given
      var proxyDetails = new ProxyDetails(SCHEME_HTTPS, PROXY_HOST, PROXY_PORT, null, null);
      when(proxyConfiguration.getProxyDetails(SCHEME_HTTPS)).thenReturn(Optional.of(proxyDetails));

      try (MockedStatic<NonProxyHosts> nonProxyHostsMock = mockStatic(NonProxyHosts.class)) {
        nonProxyHostsMock.when(() -> NonProxyHosts.isNonProxyHost(any())).thenReturn(false);

        // when
        var result = proxySupport.createGoogleGenAiHttpClient(HTTPS_ENDPOINT, REGION);

        // then
        assertThat(result).isPresent();
        var client = result.get();
        assertThat(client.connectTimeoutMillis()).isZero();
        assertThat(client.readTimeoutMillis()).isZero();
        assertThat(client.writeTimeoutMillis()).isZero();
        assertThat(client.callTimeoutMillis()).isZero();
      }
    }

    @Test
    void shouldCreateClientWithOkHttpProxyAuthenticatorWhenCredentialsConfigured()
        throws Exception {
      // given
      var proxyDetails =
          new ProxyDetails(SCHEME_HTTPS, PROXY_HOST, PROXY_PORT, PROXY_USER, PROXY_PASSWORD);
      when(proxyConfiguration.getProxyDetails(SCHEME_HTTPS)).thenReturn(Optional.of(proxyDetails));

      try (MockedStatic<NonProxyHosts> nonProxyHostsMock = mockStatic(NonProxyHosts.class)) {
        nonProxyHostsMock.when(() -> NonProxyHosts.isNonProxyHost(any())).thenReturn(false);

        // when
        var result = proxySupport.createGoogleGenAiHttpClient(HTTPS_ENDPOINT, REGION);

        // then
        assertThat(result).isPresent();
        var client = result.get();
        assertThat(client.proxyAuthenticator()).isInstanceOf(OkHttpProxyAuthenticator.class);

        var connect =
            new Request.Builder().url("https://example.com:443/").method("CONNECT", null).build();
        var challenge =
            new Response.Builder()
                .request(connect)
                .protocol(Protocol.HTTP_1_1)
                .code(407)
                .message("Proxy Authentication Required")
                .build();
        var retry = client.proxyAuthenticator().authenticate(null, challenge);
        assertThat(retry).isNotNull();
        assertThat(retry.header("Proxy-Authorization"))
            .isEqualTo(Credentials.basic(PROXY_USER, PROXY_PASSWORD));
      }
    }

    @Test
    void shouldResolveDefaultRegionalHostWhenEndpointNotConfigured() {
      // given
      when(proxyConfiguration.getProxyDetails(SCHEME_HTTPS)).thenReturn(Optional.empty());

      try (MockedStatic<NonProxyHosts> nonProxyHostsMock = mockStatic(NonProxyHosts.class)) {
        nonProxyHostsMock.when(() -> NonProxyHosts.isNonProxyHost(any())).thenReturn(false);

        // when
        proxySupport.createGoogleGenAiHttpClient(null, REGION);

        // then
        nonProxyHostsMock.verify(
            () -> NonProxyHosts.isNonProxyHost(REGION + "-aiplatform.googleapis.com"));
      }
    }

    @Test
    void shouldResolveDefaultGlobalHostWhenEndpointNotConfiguredAndRegionIsGlobal() {
      // given
      when(proxyConfiguration.getProxyDetails(SCHEME_HTTPS)).thenReturn(Optional.empty());

      try (MockedStatic<NonProxyHosts> nonProxyHostsMock = mockStatic(NonProxyHosts.class)) {
        nonProxyHostsMock.when(() -> NonProxyHosts.isNonProxyHost(any())).thenReturn(false);

        // when
        proxySupport.createGoogleGenAiHttpClient(null, GLOBAL_REGION);

        // then
        nonProxyHostsMock.verify(() -> NonProxyHosts.isNonProxyHost("aiplatform.googleapis.com"));
      }
    }

    @Test
    void shouldSkipProxyForNonProxyHostViaCustomEndpoint() {
      try (MockedStatic<NonProxyHosts> nonProxyHostsMock = mockStatic(NonProxyHosts.class)) {
        nonProxyHostsMock.when(() -> NonProxyHosts.isNonProxyHost("example.com")).thenReturn(true);

        // when
        var result = proxySupport.createGoogleGenAiHttpClient(HTTPS_ENDPOINT, REGION);

        // then
        assertThat(result).isEmpty();
        verify(proxyConfiguration, Mockito.never()).getProxyDetails(any());
      }
    }

    @Test
    void shouldSkipProxyForNonProxyDefaultHost() {
      try (MockedStatic<NonProxyHosts> nonProxyHostsMock = mockStatic(NonProxyHosts.class)) {
        nonProxyHostsMock
            .when(() -> NonProxyHosts.isNonProxyHost(REGION + "-aiplatform.googleapis.com"))
            .thenReturn(true);

        // when
        var result = proxySupport.createGoogleGenAiHttpClient(null, REGION);

        // then
        assertThat(result).isEmpty();
        verify(proxyConfiguration, Mockito.never()).getProxyDetails(any());
      }
    }
  }
}
