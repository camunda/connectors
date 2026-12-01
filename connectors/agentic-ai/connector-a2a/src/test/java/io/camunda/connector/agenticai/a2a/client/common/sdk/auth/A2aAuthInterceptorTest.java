/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class A2aAuthInterceptorTest {

  @Test
  void addsTheAuthenticationHeadersToTheExistingOnes() {
    final var interceptor = new A2aAuthInterceptor(() -> Map.of("Authorization", "Bearer token"));
    final var payload = new Object();

    final var result =
        interceptor.intercept("message/send", payload, Map.of("A2A-Version", "1.0"), null, null);

    assertThat(result.getPayload()).isSameAs(payload);
    assertThat(result.getHeaders())
        .containsEntry("A2A-Version", "1.0")
        .containsEntry("Authorization", "Bearer token");
  }

  @Test
  void asksForTheHeadersOnEveryCall() {
    final var calls = new AtomicInteger();
    final var interceptor =
        new A2aAuthInterceptor(
            () -> Map.of("Authorization", "Bearer token-" + calls.incrementAndGet()));

    final var first = interceptor.intercept("m", new Object(), null, null, null);
    final var second = interceptor.intercept("m", new Object(), null, null, null);

    assertThat(first.getHeaders()).containsEntry("Authorization", "Bearer token-1");
    assertThat(second.getHeaders()).containsEntry("Authorization", "Bearer token-2");
  }
}
