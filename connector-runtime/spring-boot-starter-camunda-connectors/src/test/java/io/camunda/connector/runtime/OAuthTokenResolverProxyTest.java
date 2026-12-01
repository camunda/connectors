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
package io.camunda.connector.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.camunda.connector.http.client.authentication.OAuthConstants;
import io.camunda.connector.http.client.authentication.OAuthTokenCache;
import io.camunda.connector.http.client.authentication.cacheimpl.CaffeineOAuthTokenCache;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/**
 * The proxy variables are read once from the process environment, so the bean runs in a child JVM
 * started with only the plain variables set.
 */
class OAuthTokenResolverProxyTest {

  private static final String TOKEN_ENDPOINT = "http://192.0.2.1:1/oauth/token";

  @Test
  void tokenRequestRoutesThroughProxyConfiguredWithPlainVariablesOnly() throws Exception {
    final BlockingQueue<String> requestLines = new LinkedBlockingQueue<>();
    try (var proxySocket = new ServerSocket(0)) {
      final var proxyThread =
          new Thread(
              () -> {
                try (var socket = proxySocket.accept();
                    var reader =
                        new BufferedReader(
                            new InputStreamReader(
                                socket.getInputStream(), StandardCharsets.UTF_8))) {
                  requestLines.add(reader.readLine());
                  socket
                      .getOutputStream()
                      .write(
                          "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}"
                              .getBytes(StandardCharsets.UTF_8));
                } catch (Exception ignored) {
                  // closed by the test
                }
              },
              "fake-proxy");
      proxyThread.setDaemon(true);
      proxyThread.start();

      final var builder =
          new ProcessBuilder(
                  System.getProperty("java.home")
                      + File.separator
                      + "bin"
                      + File.separator
                      + "java",
                  "-cp",
                  System.getProperty("java.class.path"),
                  TokenRequest.class.getName(),
                  TOKEN_ENDPOINT)
              .redirectErrorStream(true);
      builder.environment().keySet().removeIf(name -> name.startsWith("CONNECTOR_HTTP"));
      builder.environment().put("CONNECTOR_HTTP_PLAIN_PROXY_HOST", "127.0.0.1");
      builder
          .environment()
          .put("CONNECTOR_HTTP_PLAIN_PROXY_PORT", String.valueOf(proxySocket.getLocalPort()));
      final var child = builder.start();
      try {
        assertThat(requestLines.poll(20, TimeUnit.SECONDS)).startsWith("POST " + TOKEN_ENDPOINT);
      } finally {
        child.destroyForcibly();
      }
    }
  }

  /** Requests a token from the bean of {@link ConnectorsAutoConfiguration}. */
  public static final class TokenRequest {
    @SuppressWarnings("unchecked")
    public static void main(String[] args) {
      final OAuthTokenCache cache = new CaffeineOAuthTokenCache();
      final var resolver =
          new ConnectorsAutoConfiguration(mock(ObjectProvider.class))
              .oAuthClientCredentialsTokenResolver(cache);
      try {
        resolver.resolveAccessToken(
            args[0], "client-id", "client-secret", null, OAuthConstants.BASIC_AUTH_HEADER, null);
      } catch (RuntimeException expected) {
        // the fake proxy does not issue tokens, only the recorded request line matters
      }
    }
  }
}
