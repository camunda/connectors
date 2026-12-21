/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.mcp.client.framework.mcpsdk;

import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpTransportException;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import reactor.core.publisher.Mono;

/**
 * Reports a send that the server rejected because it does not know the session, and otherwise
 * delegates every call.
 *
 * <p>The legacy SSE transport binds a client to the message endpoint that the server announced on
 * its event stream, and keeps that endpoint for the life of the transport. When the server restarts
 * and loses its session, it answers every later request of the client with {@code 404} and the SDK
 * does not recover. Any other send failure, for example a server that is not reachable for a
 * moment, leaves the session usable and is not reported.
 */
final class SessionLostAwareTransport implements McpClientTransport {

  private static final String NOT_FOUND_MESSAGE_PREFIX =
      "Sending message failed with a non-OK HTTP code: 404";

  private final McpClientTransport delegate;
  private final Runnable onSessionLost;

  SessionLostAwareTransport(McpClientTransport delegate, Runnable onSessionLost) {
    this.delegate = delegate;
    this.onSessionLost = onSessionLost;
  }

  @Override
  public Mono<Void> connect(
      Function<Mono<McpSchema.JSONRPCMessage>, Mono<McpSchema.JSONRPCMessage>> handler) {
    return delegate.connect(handler);
  }

  @Override
  public Mono<Void> sendMessage(McpSchema.JSONRPCMessage message) {
    return delegate
        .sendMessage(message)
        .doOnError(error -> {
          if (isSessionLost(error)) {
            onSessionLost.run();
          }
        });
  }

  @Override
  public void setExceptionHandler(Consumer<Throwable> handler) {
    delegate.setExceptionHandler(handler);
  }

  @Override
  public void close() {
    delegate.close();
  }

  @Override
  public Mono<Void> closeGracefully() {
    return delegate.closeGracefully();
  }

  @Override
  public <T> T unmarshalFrom(Object data, TypeRef<T> typeRef) {
    return delegate.unmarshalFrom(data, typeRef);
  }

  @Override
  public List<String> protocolVersions() {
    return delegate.protocolVersions();
  }

  private static boolean isSessionLost(Throwable error) {
    for (var cause = error; cause != null; cause = cause.getCause()) {
      if (cause instanceof McpTransportException
          && cause.getMessage() != null
          && cause.getMessage().startsWith(NOT_FOUND_MESSAGE_PREFIX)) {
        return true;
      }
    }
    return false;
  }
}
