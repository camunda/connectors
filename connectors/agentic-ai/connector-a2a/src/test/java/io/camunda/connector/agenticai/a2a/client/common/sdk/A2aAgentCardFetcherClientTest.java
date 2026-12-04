/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk;

import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.mockito.Mockito.mock;

import io.camunda.connector.agenticai.a2a.client.common.model.A2aConnectionConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.NoAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.sdk.auth.A2aAuthenticationHeadersResolver;
import io.camunda.connector.agenticai.a2a.client.common.sdk.http.A2aHttpClientFactory;
import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import org.junit.jupiter.api.Test;

class A2aAgentCardFetcherClientTest {

  @Test
  void agentCardRequestRoutesThroughConfiguredProxy() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}")) {
      final var fetcher =
          new A2aAgentCardFetcherImpl(
              new A2aHttpClientFactory(
                  new AgenticAiHttpProxySupport(fakeProxy.toProxyConfiguration())),
              new A2aAuthenticationHeadersResolver(
                  mock(OAuthClientCredentialsTokenResolver.class)));

      fakeProxy.assertRoutes(
          "GET http://192.0.2.1:1/.well-known/agent-card.json",
          () ->
              fetcher.fetchAgentCardRaw(
                  new A2aConnectionConfiguration("http://192.0.2.1:1", castToNonNull(null)),
                  new NoAuthentication()));
    }
  }
}
