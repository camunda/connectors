/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.auth;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallContext;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.PayloadAndHeaders;
import org.a2aproject.sdk.spec.AgentCard;
import org.jspecify.annotations.Nullable;

/**
 * Adds the authentication headers to every call. The SDK applies the interceptor chain to the
 * JSON-RPC and HTTP+JSON transports, and copies the headers into the metadata of gRPC calls, so one
 * interceptor authenticates all three transports.
 */
public class A2aAuthInterceptor extends ClientCallInterceptor {

  private final Supplier<Map<String, String>> headersSupplier;

  public A2aAuthInterceptor(Supplier<Map<String, String>> headersSupplier) {
    this.headersSupplier = headersSupplier;
  }

  @Override
  public PayloadAndHeaders intercept(
      String methodName,
      @Nullable Object payload,
      @Nullable Map<String, String> headers,
      @Nullable AgentCard agentCard,
      @Nullable ClientCallContext clientCallContext) {
    final Map<String, String> merged = new LinkedHashMap<>();
    if (headers != null) {
      merged.putAll(headers);
    }
    merged.putAll(headersSupplier.get());
    return new PayloadAndHeaders(payload, merged);
  }
}
