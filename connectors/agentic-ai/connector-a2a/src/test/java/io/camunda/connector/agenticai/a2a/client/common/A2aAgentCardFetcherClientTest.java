/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.agenticai.a2a.client.common.model.A2aConnectionConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.sdk.http.A2aHttpClientFactory;
import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class A2aAgentCardFetcherClientTest {

  @Test
  void agentCardRequestRoutesThroughConfiguredProxy() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}")) {
      final var fetcher =
          new A2aAgentCardFetcherImpl(
              new A2aHttpClientFactory(
                  new AgenticAiHttpProxySupport(fakeProxy.toProxyConfiguration())));

      // a fetch that bypasses the proxy waits for a non-routable address, so it must not block
      final var thread =
          new Thread(
              () -> {
                try {
                  fetcher.fetchAgentCardRaw(
                      new A2aConnectionConfiguration("http://192.0.2.1:1", null));
                } catch (RuntimeException expected) {
                  // the fake proxy does not serve an agent card, only the request line matters
                }
              },
              "a2a-agent-card-fetch");
      thread.setDaemon(true);
      thread.start();

      assertThat(
              fakeProxy.awaitRequestLineContaining(
                  "GET http://192.0.2.1:1/.well-known/agent-card.json", Duration.ofSeconds(3)))
          .isTrue();
    }
  }
}
