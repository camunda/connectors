/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.http;

import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class A2aHttpClientFactoryClientTest {

  @ParameterizedTest
  @CsvSource({"http, GET http://192.0.2.1:1/resource", "https, CONNECT 192.0.2.1:1"})
  void createdClientRoutesThroughConfiguredProxy(String scheme, String requestLine)
      throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}")) {
      final var httpClient =
          new A2aHttpClientFactory(new AgenticAiHttpProxySupport(fakeProxy.toProxyConfiguration()))
              .createHttpClient();

      fakeProxy.assertRoutes(
          requestLine, () -> httpClient.createGet().url(scheme + "://192.0.2.1:1/resource").get());
    }
  }
}
