/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.slack.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.slack.api.Slack;
import com.slack.api.SlackConfig;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import io.camunda.connector.test.utils.proxy.RecordingProxy;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SlackClientsTest {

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
  void defaultEndpointGoesThroughProxy() throws Exception {
    try (Slack slack = SlackClients.create(new SlackConfig(), viaTestProxy())) {
      catchThrowable(() -> slack.methods("xoxb-token").authTest(r -> r));
    }

    assertThat(proxy.requestLines())
        .isNotEmpty()
        .allMatch(l -> l.startsWith("CONNECT slack.com:443"));
  }

  @Test
  void customBaseUrlGoesThroughProxy() throws Exception {
    var config = new SlackConfig();
    // never resolvable: only the proxy can have received the request
    config.setMethodsEndpointUrlPrefix("http://slack.invalid/api/");

    try (Slack slack = SlackClients.create(config, viaTestProxy())) {
      catchThrowable(() -> slack.methods("xoxb-token").authTest(r -> r));
    }

    assertThat(proxy.requestLines())
        .isNotEmpty()
        .allMatch(l -> l.startsWith("POST http://slack.invalid/api/auth.test"));
  }

  @Test
  void withoutConnectorProxyTheJvmProxySettingsStillApply() {
    var config = new SlackConfig();
    config.setMethodsEndpointUrlPrefix("http://slack.invalid/api/");

    withJvmDefaultProxy(() -> {
      try (Slack slack = SlackClients.create(config, ProxyConfiguration.NONE)) {
        catchThrowable(() -> slack.methods("xoxb-token").authTest(r -> r));
      } catch (Exception e) {
        throw new IllegalStateException(e);
      }
    });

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
