/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.http;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class A2aHttpClientFactoryClientTest {

  @Test
  void createdClientRoutesThroughConfiguredProxy() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}")) {
      final var httpClient =
          new A2aHttpClientFactory(new AgenticAiHttpProxySupport(fakeProxy.toProxyConfiguration()))
              .createHttpClient();

      callInBackground(() -> httpClient.createGet().url("http://192.0.2.1:1/resource").get());

      assertThat(
              fakeProxy.awaitRequestLineContaining(
                  "GET http://192.0.2.1:1/resource", Duration.ofSeconds(3)))
          .isTrue();
    }
  }

  @Test
  void createdClientOpensConnectTunnelForHttpsTargets() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}")) {
      final var httpClient =
          new A2aHttpClientFactory(new AgenticAiHttpProxySupport(fakeProxy.toProxyConfiguration()))
              .createHttpClient();

      callInBackground(() -> httpClient.createGet().url("https://192.0.2.1:1/resource").get());

      assertThat(fakeProxy.awaitRequestLineContaining("CONNECT 192.0.2.1:1", Duration.ofSeconds(3)))
          .isTrue();
    }
  }

  private interface Call {
    void run() throws Exception;
  }

  // a call that bypasses the proxy waits for a non-routable address, so it must not block the test
  private static void callInBackground(Call call) {
    final var thread =
        new Thread(
            () -> {
              try {
                call.run();
              } catch (Exception expected) {
                // the fake proxy does not speak the protocol, only the recorded request line
                // matters
              }
            },
            "a2a-http-call");
    thread.setDaemon(true);
    thread.start();
  }
}
