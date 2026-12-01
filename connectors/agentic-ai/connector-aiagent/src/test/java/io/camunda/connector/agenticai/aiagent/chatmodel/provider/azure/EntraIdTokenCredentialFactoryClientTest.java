/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.azure;

import static org.assertj.core.api.Assertions.assertThat;

import com.azure.core.credential.TokenRequestContext;
import io.camunda.connector.agenticai.aiagent.configuration.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.AzureProperties.CredentialCacheProperties;
import io.camunda.connector.agenticai.aiagent.proxy.azure.AzureHttpProxySupport;
import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

class EntraIdTokenCredentialFactoryClientTest {

  @Test
  void appliesConfiguredProxyToClientCredentialsTokenExchange() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}")) {
      final var factory =
          new EntraIdTokenCredentialFactory(
              new AzureHttpProxySupport(fakeProxy.toProxyConfiguration()),
              new CredentialCacheProperties(true, 100L, Duration.ofMinutes(10)));
      final var credential =
          factory.clientCredentials(
              "tenant-id",
              "client-id",
              "client-secret",
              "https://192.0.2.1:1",
              Duration.ofSeconds(5));

      final ExecutorService executor = Executors.newSingleThreadExecutor();
      try {
        executor.submit(() ->
            credential.getTokenSync(
                new TokenRequestContext().addScopes("https://example.com/.default")));

        assertThat(
                fakeProxy.awaitRequestLineContaining(
                        "CONNECT login.microsoftonline.com:443 HTTP/1.1", Duration.ofSeconds(5))
                    || fakeProxy.awaitRequestLineContaining(
                        "CONNECT 192.0.2.1:1 HTTP/1.1", Duration.ofSeconds(5)))
            .isTrue();
      } finally {
        executor.shutdownNow();
      }
    }
  }
}
