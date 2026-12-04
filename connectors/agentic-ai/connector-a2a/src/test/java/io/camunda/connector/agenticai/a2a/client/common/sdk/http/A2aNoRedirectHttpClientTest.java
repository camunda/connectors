/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.http;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.a2aproject.sdk.client.http.A2AHttpClient;
import org.a2aproject.sdk.client.http.JdkA2AHttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class A2aNoRedirectHttpClientTest {

  private final List<String> requestedPaths = new CopyOnWriteArrayList<>();
  private HttpServer server;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/redirect",
        exchange -> {
          requestedPaths.add("/redirect");
          exchange.getResponseHeaders().add("Location", "/target");
          exchange.sendResponseHeaders(302, -1);
          exchange.close();
        });
    server.createContext(
        "/target",
        exchange -> {
          requestedPaths.add("/target");
          exchange.sendResponseHeaders(200, -1);
          exchange.close();
        });
    server.start();
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  private String url(String path) {
    return "http://127.0.0.1:" + server.getAddress().getPort() + path;
  }

  @Test
  void theSdkClientFollowsARedirectThatTheCallerAsksFor() throws Exception {
    // The control case: it shows that the request below can follow a redirect without the wrapper.
    final var response =
        new JdkA2AHttpClient().createGet().url(url("/redirect")).followRedirects(true).get();

    assertThat(response.status()).isEqualTo(200);
    assertThat(requestedPaths).containsExactly("/redirect", "/target");
  }

  @Test
  void followsNoRedirectEvenWhenTheCallerAsksForOne() throws Exception {
    final A2AHttpClient client = new A2aNoRedirectHttpClient(new JdkA2AHttpClient());

    final var response = client.createGet().url(url("/redirect")).followRedirects(true).get();

    assertThat(response.status()).isEqualTo(302);
    assertThat(requestedPaths).containsExactly("/redirect");
  }

  @Test
  void passesAGetThroughWhenThereIsNoRedirect() throws Exception {
    final A2AHttpClient client = new A2aNoRedirectHttpClient(new JdkA2AHttpClient());

    final var response =
        client
            .createGet()
            .url(url("/target"))
            .addHeader("X-Test", "1")
            .addHeaders(java.util.Map.of())
            .get();

    assertThat(response.status()).isEqualTo(200);
    assertThat(requestedPaths).containsExactly("/target");
  }
}
