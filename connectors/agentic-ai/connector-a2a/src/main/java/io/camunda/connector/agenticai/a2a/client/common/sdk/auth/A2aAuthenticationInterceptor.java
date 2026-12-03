/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.auth;

import io.camunda.connector.agenticai.a2a.client.common.model.auth.A2aAuthentication;
import java.util.LinkedHashMap;
import java.util.Map;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallContext;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.PayloadAndHeaders;
import org.a2aproject.sdk.spec.AgentCard;
import org.jspecify.annotations.Nullable;

/**
 * Adds the authentication headers to each call. The JSON-RPC and HTTP+JSON transports send them as
 * HTTP headers, and the gRPC transport sends them as call metadata.
 */
public class A2aAuthenticationInterceptor extends ClientCallInterceptor {

  private final A2aAuthenticationHeadersResolver headersResolver;
  private final A2aAuthentication authentication;

  public A2aAuthenticationInterceptor(
      A2aAuthenticationHeadersResolver headersResolver, A2aAuthentication authentication) {
    this.headersResolver = headersResolver;
    this.authentication = authentication;
  }

  @Override
  public PayloadAndHeaders intercept(
      String methodName,
      @Nullable Object payload,
      Map<String, String> headers,
      @Nullable AgentCard agentCard,
      @Nullable ClientCallContext clientCallContext) {
    final Map<String, String> merged = new LinkedHashMap<>(headers);
    merged.putAll(headersResolver.resolveHeaders(authentication));
    return new PayloadAndHeaders(payload, merged);
  }
}
