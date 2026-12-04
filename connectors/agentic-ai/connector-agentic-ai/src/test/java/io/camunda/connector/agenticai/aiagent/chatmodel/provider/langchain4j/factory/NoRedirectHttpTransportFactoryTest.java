/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.factory;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static io.camunda.connector.agenticai.testutil.GoogleServiceAccountKeys.serviceAccountKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.google.api.client.http.ByteArrayContent;
import com.google.api.client.http.HttpResponseException;
import com.google.auth.oauth2.ServiceAccountCredentials;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class NoRedirectHttpTransportFactoryTest {

  private static final String TOKEN_RESPONSE =
      "{\"access_token\":\"token-value\",\"expires_in\":3600,\"token_type\":\"Bearer\"}";

  @RegisterExtension
  static WireMockExtension server =
      WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

  @RegisterExtension
  static WireMockExtension proxy =
      WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

  @Test
  void tokenRequestFailsOnARedirectWithoutFollowingIt() throws IOException {
    server.stubFor(
        post("/token")
            .willReturn(
                aResponse().withStatus(307).withHeader("Location", server.baseUrl() + "/target")));
    server.stubFor(post("/target").willReturn(okJson(TOKEN_RESPONSE)));
    final var credentials = credentialsWithTokenUri(server.baseUrl() + "/token");

    assertThatThrownBy(credentials::refresh)
        .isInstanceOf(IOException.class)
        .cause()
        .isInstanceOfSatisfying(
            HttpResponseException.class, e -> assertThat(e.getStatusCode()).isEqualTo(307));

    server.verify(1, postRequestedFor(urlPathEqualTo("/token")));
    server.verify(0, anyRequestedFor(urlPathEqualTo("/target")));
  }

  @Test
  void tokenRequestReturnsTheTokenOfTheTokenEndpoint() throws IOException {
    server.stubFor(
        post("/token")
            .withHeader("Content-Type", containing("application/x-www-form-urlencoded"))
            .withRequestBody(containing("grant_type=urn"))
            .willReturn(okJson(TOKEN_RESPONSE)));
    final var credentials = credentialsWithTokenUri(server.baseUrl() + "/token");

    credentials.refresh();

    assertThat(credentials.getAccessToken().getTokenValue()).isEqualTo("token-value");
  }

  @Test
  void tokenRequestUsesTheHttpsProxyPropertiesWhenTheGoogleProxyFlagIsSet() throws IOException {
    proxy.stubFor(post(urlPathEqualTo("/token")).willReturn(okJson(TOKEN_RESPONSE)));
    final var credentials = credentialsWithTokenUri("http://token-endpoint.invalid/token");

    final var shouldUseProxy = System.getProperty("com.google.api.client.should_use_proxy");
    final var proxyHost = System.getProperty("https.proxyHost");
    final var proxyPort = System.getProperty("https.proxyPort");
    System.setProperty("com.google.api.client.should_use_proxy", "true");
    System.setProperty("https.proxyHost", "localhost");
    System.setProperty("https.proxyPort", String.valueOf(proxy.getPort()));
    try {
      credentials.refresh();
    } finally {
      restoreProperty("com.google.api.client.should_use_proxy", shouldUseProxy);
      restoreProperty("https.proxyHost", proxyHost);
      restoreProperty("https.proxyPort", proxyPort);
    }

    assertThat(credentials.getAccessToken().getTokenValue()).isEqualTo("token-value");
    proxy.verify(1, postRequestedFor(urlPathEqualTo("/token")));
  }

  @ParameterizedTest
  @ValueSource(strings = {"file://localhost/tmp/token", "ftp://localhost/token"})
  void tokenRequestFailsForANonHttpTokenUri(String tokenUri) throws IOException {
    final var credentials = credentialsWithTokenUri(tokenUri);

    assertThatThrownBy(credentials::refresh)
        .isInstanceOf(IOException.class)
        .rootCause()
        .isInstanceOf(IOException.class)
        .hasMessage("The token request supports only HTTP and HTTPS URLs");
  }

  @Test
  void requestDisconnectsWhenWritingTheContentFails() throws IOException {
    final var connection = mock(HttpURLConnection.class);
    when(connection.getOutputStream()).thenThrow(new IOException("write failed"));
    final var request = new NoRedirectHttpTransportFactory.NoRedirectHttpRequest(connection);
    request.setStreamingContent(
        new ByteArrayContent(
            "application/x-www-form-urlencoded", "a=b".getBytes(StandardCharsets.UTF_8)));

    assertThatThrownBy(request::execute).hasMessage("write failed");

    verify(connection).disconnect();
  }

  @Test
  void requestDisconnectsWhenReadingTheResponseFails() throws IOException {
    final var connection = mock(HttpURLConnection.class);
    when(connection.getResponseCode()).thenThrow(new IOException("read failed"));
    final var request = new NoRedirectHttpTransportFactory.NoRedirectHttpRequest(connection);

    assertThatThrownBy(request::execute).hasMessage("read failed");

    verify(connection).disconnect();
  }

  private static ServiceAccountCredentials credentialsWithTokenUri(String tokenUri)
      throws IOException {
    return ServiceAccountCredentials.fromStream(
        new ByteArrayInputStream(serviceAccountKey(tokenUri).getBytes(StandardCharsets.UTF_8)),
        new NoRedirectHttpTransportFactory());
  }

  private static void restoreProperty(String name, @Nullable String value) {
    if (value == null) {
      System.clearProperty(name);
    } else {
      System.setProperty(name, value);
    }
  }
}
