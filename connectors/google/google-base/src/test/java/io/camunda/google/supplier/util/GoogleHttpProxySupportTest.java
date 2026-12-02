/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.google.supplier.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.google.api.client.http.GenericUrl;
import com.google.auth.oauth2.UserCredentials;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import io.camunda.connector.test.utils.proxy.RecordingProxy;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class GoogleHttpProxySupportTest {

  private final RecordingProxy proxy = RecordingProxy.start();

  @AfterEach
  void stopProxy() {
    proxy.close();
  }

  private ProxyConfiguration viaTestProxy() {
    return protocol ->
        Optional.of(new ProxyDetails("http", proxy.host(), proxy.port(), null, null));
  }

  @Test
  void httpRequestGoesThroughProxy() {
    // never resolvable: only the proxy can have received the request
    catchThrowable(() ->
        GoogleHttpProxySupport.apiTransport(viaTestProxy())
            .createRequestFactory()
            .buildGetRequest(new GenericUrl("http://google.invalid/drive"))
            .execute());

    assertThat(proxy.requestLines()).containsExactly("GET http://google.invalid/drive HTTP/1.1");
  }

  @Test
  void tokenRefreshGoesThroughProxy() {
    var credentials =
        UserCredentials.newBuilder()
            .setHttpTransportFactory(GoogleHttpProxySupport.transportFactory(viaTestProxy()))
            .setClientId("client")
            .setClientSecret("secret")
            .setRefreshToken("refresh")
            .build();

    catchThrowable(credentials::refresh);

    assertThat(proxy.requestLines())
        .isNotEmpty()
        .allMatch(l -> l.startsWith("CONNECT oauth2.googleapis.com:443"));
  }

  @Test
  void withoutConnectorProxyTheJvmProxySettingsStillApply() {
    withJvmDefaultProxy(() ->
        catchThrowable(() ->
            GoogleHttpProxySupport.apiTransport(ProxyConfiguration.NONE)
                .createRequestFactory()
                .buildGetRequest(new GenericUrl("http://google.invalid/drive"))
                .execute()));

    assertThat(proxy.requestLines()).isNotEmpty();
  }

  /** Points the JVM-wide default proxy selector at the recording proxy for one call. */
  private void withJvmDefaultProxy(Runnable call) {
    var previous = ProxySelector.getDefault();
    ProxySelector.setDefault(ProxySelector.of(new InetSocketAddress(proxy.host(), proxy.port())));
    try {
      call.run();
    } finally {
      ProxySelector.setDefault(previous);
    }
  }

  @Test
  void jvmTrustTransportGoesThroughProxy() {
    catchThrowable(() ->
        GoogleHttpProxySupport.jvmTrustTransport(viaTestProxy())
            .createRequestFactory()
            .buildGetRequest(new GenericUrl("http://google.invalid/tokeninfo"))
            .execute());

    assertThat(proxy.requestLines())
        .containsExactly("GET http://google.invalid/tokeninfo HTTP/1.1");
  }
}
