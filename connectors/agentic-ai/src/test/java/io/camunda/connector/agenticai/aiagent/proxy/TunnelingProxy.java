/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.proxy;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jspecify.annotations.Nullable;

/**
 * Accepts a {@code CONNECT} request only with the expected {@code Proxy-Authorization} header, then
 * forwards the bytes of the tunnel to the requested target.
 */
public final class TunnelingProxy implements AutoCloseable {
  private final ServerSocket serverSocket;
  private final String expectedCredential;
  private final List<String> connectProxyAuthorizationHeaders = new CopyOnWriteArrayList<>();

  public TunnelingProxy(String expectedCredential) throws IOException {
    this.expectedCredential = expectedCredential;
    this.serverSocket = new ServerSocket(0, 0, InetAddress.getByAddress(new byte[] {127, 0, 0, 1}));
    startDaemon("tunnel-proxy-accept", this::acceptLoop);
  }

  public InetSocketAddress address() {
    return new InetSocketAddress(serverSocket.getInetAddress(), serverSocket.getLocalPort());
  }

  public List<String> connectProxyAuthorizationHeaders() {
    return connectProxyAuthorizationHeaders;
  }

  private void acceptLoop() {
    while (!serverSocket.isClosed()) {
      try {
        final var client = serverSocket.accept();
        startDaemon("tunnel-proxy-connection", () -> handle(client));
      } catch (IOException e) {
        return;
      }
    }
  }

  private void handle(Socket client) {
    try (client) {
      final var in = client.getInputStream();
      final var requestLine = readLine(in);
      @Nullable String credential = null;
      String line;
      while ((line = readLine(in)) != null && !line.isEmpty()) {
        if (line.regionMatches(true, 0, "Proxy-Authorization:", 0, 20)) {
          credential = line.substring(20).trim();
        }
      }
      if (requestLine == null || !requestLine.startsWith("CONNECT ")) {
        return;
      }
      connectProxyAuthorizationHeaders.add(String.valueOf(credential));

      final var out = client.getOutputStream();
      if (!expectedCredential.equals(credential)) {
        out.write(
            """
            HTTP/1.1 407 Proxy Authentication Required\r
            Proxy-Authenticate: Basic realm="proxy"\r
            Content-Length: 0\r
            Connection: close\r
            \r
            """
                .getBytes(StandardCharsets.US_ASCII));
        return;
      }

      final var target = requestLine.substring("CONNECT ".length(), requestLine.indexOf(' ', 8));
      final int separator = target.lastIndexOf(':');
      try (var upstream =
          new Socket(
              target.substring(0, separator), Integer.parseInt(target.substring(separator + 1)))) {
        out.write(
            "HTTP/1.1 200 Connection established\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        out.flush();
        startDaemon("tunnel-proxy-upstream", () -> copy(client, upstream));
        copy(upstream, client);
      }
    } catch (IOException | NumberFormatException e) {
      // connection closed by the client or the target, or a CONNECT request without a valid port
    }
  }

  private static void copy(Socket from, Socket to) {
    try {
      final InputStream in = from.getInputStream();
      final OutputStream out = to.getOutputStream();
      final byte[] buffer = new byte[8192];
      int read;
      while ((read = in.read(buffer)) != -1) {
        out.write(buffer, 0, read);
        out.flush();
      }
    } catch (IOException e) {
      // connection closed by either side
    }
  }

  private static @Nullable String readLine(InputStream in) throws IOException {
    final var line = new StringBuilder();
    int c;
    while ((c = in.read()) != -1 && c != '\n') {
      if (c != '\r') {
        line.append((char) c);
      }
    }
    return c == -1 && line.isEmpty() ? null : line.toString();
  }

  private static void startDaemon(String name, Runnable task) {
    final var thread = new Thread(task, name);
    thread.setDaemon(true);
    thread.start();
  }

  @Override
  public void close() throws IOException {
    serverSocket.close();
  }
}
