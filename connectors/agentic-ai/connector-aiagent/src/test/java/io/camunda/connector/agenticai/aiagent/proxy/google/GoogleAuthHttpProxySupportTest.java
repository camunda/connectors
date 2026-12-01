/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.proxy.google;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.api.client.http.GenericUrl;
import com.google.api.client.http.apache.ApacheHttpTransport;
import com.google.api.client.http.javanet.NetHttpTransport;
import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import java.io.IOException;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class GoogleAuthHttpProxySupportTest {

  @Test
  void createsTheDefaultTransportWhenNoProxyIsConfigured() {
    final var support = new GoogleAuthHttpProxySupport(ProxyConfiguration.NONE);

    assertThat(support.httpTransportFactory().create()).isInstanceOf(NetHttpTransport.class);
  }

  @Test
  void answersTheProxyAuthenticationChallengeWithTheConfiguredCredentials() throws Exception {
    try (var fakeProxy = new FakeProxyServer("proxy-user", "proxy-secret", "{}")) {
      final var transport =
          new GoogleAuthHttpProxySupport(fakeProxy.toProxyConfiguration())
              .httpTransportFactory()
              .create();

      assertThat(transport).isInstanceOf(ApacheHttpTransport.class);
      try {
        transport
            .createRequestFactory()
            .buildGetRequest(new GenericUrl("http://192.0.2.2:1/token"))
            .execute();
      } catch (IOException expected) {
        // the fake proxy does not speak the token protocol, only the recorded request matters
      }

      assertThat(
              fakeProxy.awaitRequestLineContaining(
                  "GET http://192.0.2.2:1/token", Duration.ofSeconds(3)))
          .isTrue();
      assertThat(fakeProxy.lastProxyAuthorizationHeader())
          .isEqualTo("Basic cHJveHktdXNlcjpwcm94eS1zZWNyZXQ=");
    }
  }
}
