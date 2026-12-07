/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.proxy;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import java.util.List;
import okhttp3.CipherSuite;
import okhttp3.Handshake;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.TlsVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class OkHttpProxyAuthenticatorTest {

  private static final String BASIC = "Basic realm=\"proxy\"";
  private static final String EXPECTED_CREDENTIAL = "Basic cHJveHl1c2VyOnByb3h5cGFzcw==";

  private final OkHttpProxyAuthenticator authenticator =
      new OkHttpProxyAuthenticator(
          new ProxyDetails("http", "localhost", 3128, "proxyuser", "proxypass"));

  @Test
  void answersPreemptiveChallengeOfTheConnectRequest() {
    final var connect = request("CONNECT", "https://api.example.com:443/");

    final var retry =
        authenticator.authenticate(null, challenge(connect, false, "OkHttp-Preemptive"));

    assertThat(retry).isNotNull();
    assertThat(retry.header("Proxy-Authorization")).isEqualTo(EXPECTED_CREDENTIAL);
  }

  @Test
  void answersChallengeOfTheProxyToTheConnectRequest() {
    final var connect = request("CONNECT", "https://api.example.com:443/");

    final var retry = authenticator.authenticate(null, challenge(connect, false, BASIC));

    assertThat(retry).isNotNull();
    assertThat(retry.method()).isEqualTo("CONNECT");
    assertThat(retry.header("Proxy-Authorization")).isEqualTo(EXPECTED_CREDENTIAL);
  }

  @Test
  void answersChallengeForPlainHttpTargetThroughTheProxy() {
    final var post = post("http://api.example.com/v1/messages");

    final var retry = authenticator.authenticate(null, challenge(post, false, BASIC));

    assertThat(retry).isNotNull();
    assertThat(retry.header("Proxy-Authorization")).isEqualTo(EXPECTED_CREDENTIAL);
  }

  @Test
  void leavesChallengeThroughTlsTunnelToTheCaller() {
    final var post = post("https://api.example.com/v1/messages");

    assertThat(authenticator.authenticate(null, challenge(post, true, BASIC))).isNull();
  }

  @Test
  void leavesChallengeOfHttpsRequestWithoutHandshakeToTheCaller() {
    final var get = request("GET", "https://api.example.com/v1/messages");

    assertThat(authenticator.authenticate(null, challenge(get, false, BASIC))).isNull();
  }

  @Test
  void doesNotRetryRequestThatAlreadyCarriesTheCredential() {
    final var connect =
        request("CONNECT", "https://api.example.com:443/")
            .newBuilder()
            .header("Proxy-Authorization", EXPECTED_CREDENTIAL)
            .build();

    assertThat(authenticator.authenticate(null, challenge(connect, false, BASIC))).isNull();
  }

  @Test
  void usesEmptyPasswordWhenTheProxyHasNone() {
    final var userOnly =
        new OkHttpProxyAuthenticator(
            new ProxyDetails("http", "localhost", 3128, "proxyuser", null));
    final var connect = request("CONNECT", "https://api.example.com:443/");

    final var retry = userOnly.authenticate(null, challenge(connect, false, BASIC));

    assertThat(retry).isNotNull();
    assertThat(retry.header("Proxy-Authorization")).isEqualTo("Basic cHJveHl1c2VyOg==");
  }

  @ParameterizedTest
  @CsvSource({
    "CONNECT, true,  false, true",
    "CONNECT, true,  true,  false",
    "POST,    false, false, true",
    "POST,    false, true,  false",
    "POST,    true,  false, false",
    "GET,     true,  true,  false",
  })
  void isFromProxyForRequestAndHandshake(
      String method, boolean httpsTarget, boolean tlsHandshakeCompleted, boolean expected) {
    assertThat(OkHttpProxyAuthenticator.isFromProxy(method, httpsTarget, tlsHandshakeCompleted))
        .isEqualTo(expected);
  }

  private static Request request(String method, String url) {
    return new Request.Builder().url(url).method(method, null).build();
  }

  private static Request post(String url) {
    return new Request.Builder().url(url).post(RequestBody.create(new byte[0])).build();
  }

  private static Response challenge(
      Request request, boolean withHandshake, String proxyAuthenticate) {
    final var builder =
        new Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(407)
            .message("Proxy Authentication Required")
            .header("Proxy-Authenticate", proxyAuthenticate);
    if (withHandshake) {
      builder.handshake(
          Handshake.get(
              TlsVersion.TLS_1_3, CipherSuite.TLS_AES_128_GCM_SHA256, List.of(), List.of()));
    }
    return builder.build();
  }
}
