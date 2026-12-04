/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.azure.blobstorage.model.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.camunda.connector.azure.blobstorage.model.request.auth.Authentication;
import io.camunda.connector.azure.blobstorage.model.request.auth.OAuthAuthentication;
import io.camunda.connector.azure.blobstorage.model.request.auth.SASAuthentication;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import io.camunda.connector.test.utils.proxy.RecordingProxy;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class BlobStorageExecutorProxyTest {

  private final RecordingProxy proxy = RecordingProxy.start();

  @AfterEach
  void stopProxy() {
    proxy.close();
  }

  private ProxyConfiguration viaTestProxy() {
    return protocol ->
        Optional.of(new ProxyDetails("http", proxy.host(), proxy.port(), null, null));
  }

  /**
   * The SDK retries with a long backoff, so the call runs in the background and the test only waits
   * for the first request to reach the proxy.
   */
  private void callContainer(Authentication authentication) throws InterruptedException {
    callContainer(authentication, viaTestProxy());
  }

  private void callContainer(Authentication authentication, ProxyConfiguration configuration)
      throws InterruptedException {
    var executor = new BlobStorageExecutor(authentication, request -> null, configuration);
    Thread call =
        Thread.ofVirtual()
            .start(() -> catchThrowable(() -> executor.getClient("container").exists()));
    long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
    while (proxy.requestLines().isEmpty() && System.nanoTime() < deadline) {
      Thread.sleep(50);
    }
    call.interrupt();
  }

  @Test
  void nonProxyHostsUseTheSharedMatcher() {
    var clients = new BlobStorageExecutor.ProxiedHttpClients(viaTestProxy());
    String previous = System.getProperty("http.nonProxyHosts");
    try {
      // azure-core's own parser would drop the character before the wildcard and match this host
      System.setProperty("http.nonProxyHosts", "blobX*");
      assertThat(clients.forUrl("https://blob.invalid")).isPresent();

      System.setProperty("http.nonProxyHosts", "*.invalid");
      assertThat(clients.forUrl("https://blob.invalid")).isEmpty();
    } finally {
      if (previous == null) {
        System.clearProperty("http.nonProxyHosts");
      } else {
        System.setProperty("http.nonProxyHosts", previous);
      }
    }
  }

  @Test
  void suffixWildcardThatDoesNotNameTheHostKeepsTheProxy() throws Exception {
    String previous = System.getProperty("http.nonProxyHosts");
    try {
      // azure-core's parser would read this as "blob*" and connect directly
      System.setProperty("http.nonProxyHosts", "blobX*");
      callContainer(new SASAuthentication("sv=2024&sig=x", "https://blob.invalid"));
    } finally {
      if (previous == null) {
        System.clearProperty("http.nonProxyHosts");
      } else {
        System.setProperty("http.nonProxyHosts", previous);
      }
    }

    assertThat(proxy.requestLines())
        .isNotEmpty()
        .allMatch(l -> l.startsWith("CONNECT blob.invalid:443"));
  }

  @Test
  void sasRequestsGoThroughProxy() throws Exception {
    // never resolvable: only the proxy can have received the request
    callContainer(new SASAuthentication("sv=2024&sig=x", "https://blob.invalid"));

    assertThat(proxy.requestLines())
        .isNotEmpty()
        .allMatch(l -> l.startsWith("CONNECT blob.invalid:443"));
  }

  @Test
  void entraIdTokenRequestGoesThroughProxy() throws Exception {
    callContainer(new OAuthAuthentication("tenant", "client", "secret", "https://account.invalid"));

    assertThat(proxy.requestLines())
        .isNotEmpty()
        .allMatch(l -> l.startsWith("CONNECT login.microsoftonline.com:443"));
  }

  @Test
  void httpSasEndpointUsesTheHttpProxy() throws Exception {
    ProxyConfiguration httpOnly =
        protocol ->
            "http".equals(protocol)
                ? Optional.of(new ProxyDetails("http", proxy.host(), proxy.port(), null, null))
                : Optional.empty();

    callContainer(new SASAuthentication("sv=2024&sig=x", "http://blob.invalid"), httpOnly);

    assertThat(proxy.requestLines()).isNotEmpty().allMatch(l -> l.contains("blob.invalid"));
  }
}
