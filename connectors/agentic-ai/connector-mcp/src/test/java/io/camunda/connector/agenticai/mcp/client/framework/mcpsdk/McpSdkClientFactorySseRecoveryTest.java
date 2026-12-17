/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.mcp.client.framework.mcpsdk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.camunda.connector.agenticai.mcp.client.configuration.McpClientConfigurationProperties.AuthenticationConfiguration;
import io.camunda.connector.agenticai.mcp.client.configuration.McpClientConfigurationProperties.AuthenticationConfiguration.AuthenticationType;
import io.camunda.connector.agenticai.mcp.client.configuration.McpClientConfigurationProperties.McpClientConfiguration;
import io.camunda.connector.agenticai.mcp.client.configuration.McpClientConfigurationProperties.McpClientConfiguration.McpClientType;
import io.camunda.connector.agenticai.mcp.client.configuration.McpClientConfigurationProperties.SseHttpMcpClientTransportConfiguration;
import io.camunda.connector.agenticai.mcp.client.execution.McpClientDelegate;
import io.camunda.connector.agenticai.mcp.client.filters.AllowDenyList;
import io.camunda.connector.agenticai.mcp.client.framework.bootstrap.McpClientHeadersSupplierFactory;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import io.camunda.connector.http.client.client.jdk.proxy.JdkHttpClientProxyConfigurator;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Runs the SDK client against a stub MCP server that loses its sessions like a restarted one. */
class McpSdkClientFactorySseRecoveryTest {

  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

  private StubSseServer server;

  @BeforeEach
  void startServer() throws IOException {
    server = new StubSseServer();
  }

  @AfterEach
  void stopServer() {
    server.stop();
  }

  @Test
  void recoversAfterTheServerLostItsSessions() throws Exception {
    try (var client = createClient()) {
      assertThat(client.listTools(AllowDenyList.allowingEverything(), Map.of()).toolDefinitions())
          .hasSize(1);

      server.forgetSessions();

      // the request that meets the lost session fails, the client is replaced for the next one
      assertThatThrownBy(() -> client.listTools(AllowDenyList.allowingEverything(), Map.of()))
          .hasMessageContaining("404");

      assertThat(client.listTools(AllowDenyList.allowingEverything(), Map.of()).toolDefinitions())
          .hasSize(1);
      assertThat(server.sessionsOpened()).isEqualTo(2);
    }
  }

  private McpClientDelegate createClient() {
    final var factory =
        new McpSdkClientFactory(
            OBJECT_MAPPER,
            mock(JdkHttpClientProxyConfigurator.class),
            new McpClientHeadersSupplierFactory(mock(OAuthClientCredentialsTokenResolver.class)));

    return factory.createClient(
        "sse-client",
        new McpClientConfiguration(
            true,
            McpClientType.SSE,
            null,
            null,
            new SseHttpMcpClientTransportConfiguration(
                server.url(),
                Map.of(),
                new AuthenticationConfiguration(AuthenticationType.NONE, null, null, null),
                Duration.ofSeconds(5)),
            Duration.ofSeconds(5),
            Duration.ofSeconds(5),
            Duration.ofSeconds(5)));
  }

  /** An MCP server on the legacy SSE transport, with a single tool. */
  private static final class StubSseServer {
    private final HttpServer httpServer;
    private final Set<String> sessions = ConcurrentHashMap.newKeySet();
    private final Map<String, OutputStream> streams = new ConcurrentHashMap<>();
    private final AtomicInteger sessionsOpened = new AtomicInteger();

    StubSseServer() throws IOException {
      httpServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      httpServer.createContext("/sse", this::openSession);
      httpServer.createContext("/message", this::receiveMessage);
      httpServer.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
      httpServer.start();
    }

    String url() {
      return "http://127.0.0.1:%d/sse".formatted(httpServer.getAddress().getPort());
    }

    int sessionsOpened() {
      return sessionsOpened.get();
    }

    /** Drops the sessions and closes their event streams, like a server that restarted. */
    void forgetSessions() {
      sessions.clear();
      streams.values().forEach(StubSseServer::closeQuietly);
      streams.clear();
    }

    void stop() {
      httpServer.stop(0);
    }

    private void openSession(HttpExchange exchange) throws IOException {
      final var sessionId = UUID.randomUUID().toString();
      sessions.add(sessionId);
      sessionsOpened.incrementAndGet();
      exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
      exchange.sendResponseHeaders(200, 0);
      final var stream = exchange.getResponseBody();
      streams.put(sessionId, stream);
      write(stream, "event: endpoint\ndata: /message?sessionId=" + sessionId + "\n\n");
    }

    private void receiveMessage(HttpExchange exchange) throws IOException {
      final var sessionId = exchange.getRequestURI().getQuery().replace("sessionId=", "");
      final var request = OBJECT_MAPPER.readTree(exchange.getRequestBody().readAllBytes());

      if (!sessions.contains(sessionId)) {
        final var body =
            "{\"jsonRpcError\":{\"code\":-32603,\"message\":\"Session not found: %s\"}}"
                .formatted(sessionId)
                .getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(404, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
        return;
      }

      exchange.sendResponseHeaders(202, -1);
      exchange.close();

      if (request.has("id")) {
        write(
            Objects.requireNonNull(streams.get(sessionId)),
            "event: message\ndata: " + response(request) + "\n\n");
      }
    }

    private String response(JsonNode request) {
      final var result =
          switch (request.get("method").asText()) {
            case "initialize" ->
                "{\"protocolVersion\":\"2024-11-05\",\"capabilities\":{\"tools\":{}},"
                    + "\"serverInfo\":{\"name\":\"stub\",\"version\":\"1\"}}";
            case "tools/list" ->
                "{\"tools\":[{\"name\":\"echo\",\"inputSchema\":{\"type\":\"object\"}}]}";
            default -> "{}";
          };

      return "{\"jsonrpc\":\"2.0\",\"id\":%s,\"result\":%s}".formatted(request.get("id"), result);
    }

    private static void closeQuietly(OutputStream stream) {
      try {
        stream.close();
      } catch (IOException ignored) {
        // the stream is gone either way
      }
    }

    private static synchronized void write(OutputStream stream, String event) throws IOException {
      stream.write(event.getBytes(StandardCharsets.UTF_8));
      stream.flush();
    }
  }
}
