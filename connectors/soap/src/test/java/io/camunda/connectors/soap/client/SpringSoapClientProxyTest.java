/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connectors.soap.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import io.camunda.connector.test.utils.proxy.RecordingProxy;
import io.camunda.connectors.soap.SoapConnectorInput.Authentication.None;
import io.camunda.connectors.soap.SoapConnectorInput.Version._1_1;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SpringSoapClientProxyTest {

  private final RecordingProxy proxy = RecordingProxy.start();

  @AfterEach
  void stopProxy() {
    proxy.close();
  }

  private ProxyConfiguration viaTestProxy() {
    return protocol ->
        Optional.of(new ProxyDetails("http", proxy.host(), proxy.port(), null, null));
  }

  private void send(String serviceUrl) {
    var client = new SpringSoapClient(SpringSoapClient.WebServiceClient::new, viaTestProxy());
    catchThrowable(() ->
        client.sendSoapRequest(
            serviceUrl, new _1_1(null), null, "<ping/>", new None(), 5, Map.of()));
  }

  @Test
  void httpServiceGoesThroughProxy() {
    // never resolvable: only the proxy can have received the request
    send("http://soap.invalid/service");

    assertThat(proxy.requestLines())
        .isNotEmpty()
        .allMatch(l -> l.startsWith("POST http://soap.invalid/service"));
  }

  @Test
  void httpsServiceIsTunneledThroughProxy() {
    send("https://soap.invalid/service");

    assertThat(proxy.requestLines())
        .isNotEmpty()
        .allMatch(l -> l.startsWith("CONNECT soap.invalid:443"));
  }

  @Test
  void withoutConnectorProxyTheJvmProxySettingsStillApply() {
    var client =
        new SpringSoapClient(SpringSoapClient.WebServiceClient::new, ProxyConfiguration.NONE);

    withJvmDefaultProxy(() ->
        catchThrowable(() ->
            client.sendSoapRequest(
                "http://soap.invalid/service",
                new _1_1(null),
                null,
                "<ping/>",
                new None(),
                5,
                Map.of())));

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
}
