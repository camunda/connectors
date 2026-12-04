/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.http;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Local HTTP server whose {@code /start} path answers {@code 302} with a redirect to {@code
 * /target}. It counts every request to {@code /target}, whatever its method.
 */
class RedirectingHttpServer implements AutoCloseable {

  private final HttpServer server;
  private final AtomicInteger targetRequests = new AtomicInteger();

  RedirectingHttpServer() throws IOException {
    var loopback = InetAddress.getByAddress(new byte[] {127, 0, 0, 1});
    server = HttpServer.create(new InetSocketAddress(loopback, 0), 0);
    server.createContext(
        "/start",
        exchange -> {
          exchange.getResponseHeaders().add("Location", "/target");
          exchange.sendResponseHeaders(302, -1);
          exchange.close();
        });
    server.createContext(
        "/target",
        exchange -> {
          targetRequests.incrementAndGet();
          exchange.sendResponseHeaders(200, -1);
          exchange.close();
        });
    server.start();
  }

  String startUrl() {
    return "http://127.0.0.1:%d/start".formatted(server.getAddress().getPort());
  }

  int targetRequests() {
    return targetRequests.get();
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
