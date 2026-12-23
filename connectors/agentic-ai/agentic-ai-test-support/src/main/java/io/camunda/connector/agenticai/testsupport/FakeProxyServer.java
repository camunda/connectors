/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.testsupport;

import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

/**
 * Minimal HTTP forward proxy for tests that check that a client routes through the configured
 * proxy. It records the request lines and the {@code Proxy-Authorization} header, and answers
 * {@code 407} when a username is configured and the header is missing. It does not open {@code
 * CONNECT} tunnels.
 */
public final class FakeProxyServer implements AutoCloseable {
  private final ServerSocket serverSocket;
  private final Thread acceptThread;
  private final @Nullable String username;
  private final @Nullable String password;
  private final String responseBody;
  private volatile @Nullable String lastRequestLine;
  private volatile @Nullable String lastProxyAuthorizationHeader;
  private volatile @Nullable Socket currentSocket;
  private final List<String> requestLines = new CopyOnWriteArrayList<>();

  public FakeProxyServer(@Nullable String username, @Nullable String password, String responseBody)
      throws IOException {
    this.username = username;
    this.password = password;
    this.responseBody = responseBody;
    this.serverSocket = new ServerSocket(0, 0, InetAddress.getByAddress(new byte[] {127, 0, 0, 1}));
    this.acceptThread = new Thread(this::acceptLoop, "fake-proxy-accept");
    this.acceptThread.setDaemon(true);
    this.acceptThread.start();
  }

  public @Nullable String lastRequestLine() {
    return lastRequestLine;
  }

  public @Nullable String lastProxyAuthorizationHeader() {
    return lastProxyAuthorizationHeader;
  }

  public boolean awaitRequestLineContaining(String fragment, Duration timeout)
      throws InterruptedException {
    final long deadline = System.nanoTime() + timeout.toNanos();
    while (requestLines.stream().noneMatch(line -> line.contains(fragment))) {
      if (System.nanoTime() >= deadline) {
        return false;
      }
      Thread.sleep(10);
    }
    return true;
  }

  /**
   * Runs the call on a daemon thread and fails when no request line with the fragment arrives
   * within 10 seconds. A failure of the call only becomes the cause of that error, because the
   * proxy does not speak the protocol of the client. The thread keeps a call that bypasses the
   * proxy from blocking the test.
   */
  public void assertRoutes(String requestLineFragment, ThrowingRunnable call)
      throws InterruptedException {
    final var failure = new AtomicReference<@Nullable Throwable>();
    final var thread =
        new Thread(
            () -> {
              try {
                call.run();
              } catch (Throwable e) {
                failure.set(e);
              }
            },
            "fake-proxy-call");
    thread.setDaemon(true);
    thread.start();
    if (!awaitRequestLineContaining(requestLineFragment, Duration.ofSeconds(10))) {
      throw new AssertionError(
          "No request line contains '" + requestLineFragment + "'. Recorded: " + requestLines,
          failure.get());
    }
  }

  public ProxyConfiguration toProxyConfiguration() {
    return toProxyConfiguration("127.0.0.1");
  }

  /** Same as {@link #toProxyConfiguration()}, with the given host name for the proxy address. */
  public ProxyConfiguration toProxyConfiguration(String proxyHost) {
    return scheme ->
        Optional.of(
            new ProxyConfiguration.ProxyDetails(
                scheme, proxyHost, serverSocket.getLocalPort(), username, password));
  }

  private void acceptLoop() {
    while (!serverSocket.isClosed()) {
      try (Socket socket = serverSocket.accept()) {
        currentSocket = socket;
        handle(socket);
      } catch (IOException e) {
        // server socket closed (test cleanup) or connection reset -- exit the loop
        return;
      }
    }
  }

  private void handle(Socket socket) throws IOException {
    // Reads directly off the socket's InputStream rather than through a BufferedReader /
    // InputStreamReader: closing that wrapper closes the underlying socket (per Socket's
    // documented stream-close coupling), which would break the response write below.
    final InputStream in = socket.getInputStream();
    String requestLine = readLine(in);
    if (requestLine == null) {
      return;
    }
    lastRequestLine = requestLine;
    requestLines.add(requestLine);

    int contentLength = 0;
    String proxyAuthorizationHeader = null;
    String line;
    while ((line = readLine(in)) != null && !line.isEmpty()) {
      if (line.regionMatches(true, 0, "Content-Length:", 0, "Content-Length:".length())) {
        try {
          contentLength = Integer.parseInt(line.substring("Content-Length:".length()).trim());
        } catch (NumberFormatException e) {
          contentLength = 0;
        }
      }
      if (line.regionMatches(true, 0, "Proxy-Authorization:", 0, "Proxy-Authorization:".length())) {
        proxyAuthorizationHeader = line.substring("Proxy-Authorization:".length()).trim();
      }
    }

    int read = 0;
    while (read < contentLength) {
      if (in.read() < 0) {
        break;
      }
      read++;
    }

    boolean authRequired = username != null;
    boolean authSatisfied = !authRequired || proxyAuthorizationHeader != null;
    lastProxyAuthorizationHeader = proxyAuthorizationHeader;
    if (authSatisfied) {
      writeResponse(
          socket,
          200,
          "OK",
          Map.of("Content-Type", "text/event-stream"),
          responseBody.getBytes(StandardCharsets.UTF_8));
    } else {
      writeResponse(
          socket,
          407,
          "Proxy Authentication Required",
          Map.of("Proxy-Authenticate", "Basic realm=\"fake-proxy\""),
          new byte[0]);
    }
  }

  /** Reads one CRLF- or LF-terminated line as US-ASCII; returns null at end of stream. */
  private static @Nullable String readLine(InputStream in) throws IOException {
    var line = new StringBuilder();
    int c;
    while ((c = in.read()) != -1 && c != '\n') {
      if (c != '\r') {
        line.append((char) c);
      }
    }
    if (c == -1 && line.isEmpty()) {
      return null;
    }
    return line.toString();
  }

  private static void writeResponse(
      Socket socket, int status, String reason, Map<String, String> headers, byte[] body)
      throws IOException {
    var out = socket.getOutputStream();
    var responseHeaders = new StringBuilder();
    responseHeaders.append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n");
    headers.forEach(
        (name, value) -> responseHeaders.append(name).append(": ").append(value).append("\r\n"));
    responseHeaders.append("Content-Length: ").append(body.length).append("\r\n");
    responseHeaders.append("Connection: close\r\n\r\n");
    out.write(responseHeaders.toString().getBytes(StandardCharsets.US_ASCII));
    out.write(body);
    out.flush();
  }

  @Override
  public void close() throws IOException {
    serverSocket.close();
    final var socket = currentSocket;
    if (socket != null) {
      socket.close();
    }
  }

  @FunctionalInterface
  public interface ThrowingRunnable {
    void run() throws Exception;
  }
}
