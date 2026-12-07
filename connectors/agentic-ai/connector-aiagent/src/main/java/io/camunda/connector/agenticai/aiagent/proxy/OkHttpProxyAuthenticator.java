/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.proxy;

import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
import java.util.Objects;
import okhttp3.Authenticator;
import okhttp3.Credentials;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.Route;
import org.jspecify.annotations.Nullable;

/**
 * An OkHttp proxy authenticator that answers {@code 407} challenges with Basic credentials, but
 * only when the challenge comes from the proxy itself. OkHttp calls a proxy authenticator for each
 * {@code 407} on a route through an HTTP proxy. For an https target, the proxy speaks only while it
 * sets up the {@code CONNECT} tunnel, so a {@code 407} that arrives through the tunnel comes from
 * the target server.
 */
public final class OkHttpProxyAuthenticator implements Authenticator {

  private static final String CONNECT = "CONNECT";
  private static final String PROXY_AUTHORIZATION = "Proxy-Authorization";

  private final String credential;

  /** Uses the credentials of the proxy, which must have some, with an empty password if unset. */
  public OkHttpProxyAuthenticator(AgenticAiHttpProxySupport.OkHttpProxy proxy) {
    this.credential =
        Credentials.basic(
            Objects.requireNonNull(proxy.username()),
            Objects.requireNonNullElse(proxy.password(), ""));
  }

  /**
   * Returns whether a challenge for a request through an HTTP proxy comes from the proxy. This is
   * the case for the {@code CONNECT} request that opens the tunnel and for a request to a plain
   * http target, as long as the response does not come through a TLS connection.
   *
   * @param method the HTTP method of the request that the challenge answers
   * @param httpsTarget whether the request targets an https URL
   * @param tlsHandshakeCompleted whether the response comes through a completed TLS handshake with
   *     the target
   */
  public static boolean isFromProxy(
      String method, boolean httpsTarget, boolean tlsHandshakeCompleted) {
    return !tlsHandshakeCompleted && (CONNECT.equals(method) || !httpsTarget);
  }

  /**
   * Returns the request with the {@code Proxy-Authorization} header for a challenge from the proxy,
   * and {@code null} for any other challenge, which OkHttp then returns to the caller. Also returns
   * {@code null} when the request already carries the header, because the proxy rejected those
   * credentials.
   */
  @Override
  public @Nullable Request authenticate(@Nullable Route route, Response response) {
    final var request = response.request();
    if (request.header(PROXY_AUTHORIZATION) != null
        || !isFromProxy(request.method(), request.isHttps(), response.handshake() != null)) {
      return null;
    }
    return request.newBuilder().header(PROXY_AUTHORIZATION, credential).build();
  }
}
