/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. Camunda licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.camunda.connector.test.utils.proxy;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Minimal HTTP proxy stand-in for tests that check a client is routed through a proxy. It records
 * the request line of each connection (e.g. {@code CONNECT host:443 HTTP/1.1} or {@code GET
 * http://host/path HTTP/1.1}) and answers {@code 400 Bad Request}, so neither a tunnel nor a
 * forwarded request is ever established.
 *
 * <p>Point the client at a host that cannot resolve (e.g. {@code *.invalid}): a recorded request
 * line then proves the client went through the proxy rather than connecting directly.
 */
public final class RecordingProxy implements AutoCloseable {

  private static final byte[] RESPONSE =
      "HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
          .getBytes(StandardCharsets.US_ASCII);

  private final ServerSocket serverSocket;
  private final List<String> requestLines = new CopyOnWriteArrayList<>();
  private final List<String> proxyAuthorizations = new CopyOnWriteArrayList<>();

  private RecordingProxy(ServerSocket serverSocket) {
    this.serverSocket = serverSocket;
    Thread acceptor = new Thread(this::acceptLoop, "recording-proxy");
    acceptor.setDaemon(true);
    acceptor.start();
  }

  public static RecordingProxy start() {
    try {
      return new RecordingProxy(new ServerSocket(0, 50, InetAddress.getLoopbackAddress()));
    } catch (IOException e) {
      throw new IllegalStateException("Could not start recording proxy", e);
    }
  }

  public String host() {
    return serverSocket.getInetAddress().getHostAddress();
  }

  public int port() {
    return serverSocket.getLocalPort();
  }

  /** Request lines received so far, in arrival order. */
  public List<String> requestLines() {
    return List.copyOf(requestLines);
  }

  /**
   * {@code Proxy-Authorization} header of each request, in arrival order; empty when the request
   * carried none.
   */
  public List<String> proxyAuthorizations() {
    return List.copyOf(proxyAuthorizations);
  }

  private void acceptLoop() {
    while (!serverSocket.isClosed()) {
      try (Socket socket = serverSocket.accept();
          var reader =
              new BufferedReader(
                  new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))) {
        String requestLine = reader.readLine();
        if (requestLine != null) {
          requestLines.add(requestLine);
          String authorization = "";
          for (String header = reader.readLine();
              header != null && !header.isEmpty();
              header = reader.readLine()) {
            if (header.regionMatches(true, 0, "Proxy-Authorization:", 0, 20)) {
              authorization = header.substring(20).trim();
            }
          }
          proxyAuthorizations.add(authorization);
        }
        OutputStream out = socket.getOutputStream();
        out.write(RESPONSE);
        out.flush();
      } catch (SocketException e) {
        // closed while accepting or the client hung up: nothing to record
      } catch (IOException e) {
        // a broken test connection must not stop the proxy
      }
    }
  }

  @Override
  public void close() {
    try {
      serverSocket.close();
    } catch (IOException ignored) {
      // closing a test server
    }
  }
}
