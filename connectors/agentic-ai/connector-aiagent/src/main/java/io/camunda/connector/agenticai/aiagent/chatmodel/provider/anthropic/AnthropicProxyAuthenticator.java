/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic;

import com.anthropic.core.http.HttpRequest;
import com.anthropic.core.http.HttpResponse;
import com.anthropic.core.http.ProxyAuthenticator;
import io.camunda.connector.agenticai.aiagent.proxy.OkHttpProxyAuthenticator;
import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;
import java.util.Optional;

/**
 * Answers {@code 407} challenges with Basic credentials (ISO-8859-1), but only when the challenge
 * comes from the proxy: for the {@code CONNECT} request that opens the tunnel and for a request to
 * a plain http target. The response type of the SDK carries no TLS handshake, so the request
 * decides. Returns {@link Optional#empty()} for any other challenge and when the request already
 * carries a {@code Proxy-Authorization} header, so the caller gets the {@code 407}.
 */
final class AnthropicProxyAuthenticator implements ProxyAuthenticator {

  private static final String PROXY_AUTHORIZATION = "Proxy-Authorization";
  private static final String HTTP_SCHEME_PREFIX = "http://";

  private final String headerValue;

  /** Uses the credentials of the proxy, which must have some, with an empty password if unset. */
  AnthropicProxyAuthenticator(AgenticAiHttpProxySupport.OkHttpProxy proxy) {
    final var userPassword =
        Objects.requireNonNull(proxy.username())
            + ":"
            + Objects.requireNonNullElse(proxy.password(), "");
    this.headerValue =
        "Basic "
            + Base64.getEncoder()
                .encodeToString(userPassword.getBytes(StandardCharsets.ISO_8859_1));
  }

  @Override
  public Optional<HttpRequest> authenticate(
      Proxy proxy, HttpRequest request, HttpResponse response) {
    if (!request.headers().values(PROXY_AUTHORIZATION).isEmpty()
        || !OkHttpProxyAuthenticator.isFromProxy(
            request.method().name(), !isPlainHttp(request), false)) {
      return Optional.empty();
    }
    return Optional.of(request.toBuilder().putHeader(PROXY_AUTHORIZATION, headerValue).build());
  }

  private static boolean isPlainHttp(HttpRequest request) {
    final var baseUrl = request.baseUrl();
    return baseUrl != null
        && baseUrl.regionMatches(true, 0, HTTP_SCHEME_PREFIX, 0, HTTP_SCHEME_PREFIX.length());
  }
}
