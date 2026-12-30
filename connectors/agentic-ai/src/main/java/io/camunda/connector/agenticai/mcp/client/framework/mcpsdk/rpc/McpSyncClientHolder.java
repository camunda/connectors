/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.mcp.client.framework.mcpsdk.rpc;

import io.modelcontextprotocol.client.McpSyncClient;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Holds the SDK client of a delegate and replaces it with a new one once its transport has reported
 * that the server lost the session.
 *
 * <p>The client factory gets the callback that the transport of the new client calls then. Only the
 * SSE transport reports a lost session, the other transports never call the callback. The
 * replacement is lazy: the next request that asks for the client gets a new one. A lost session
 * fails the requests that are still running on the client, but a request that the server already
 * ran may have its response still in transit. Closing the replaced client discards that response,
 * so such a request fails although the server ran it.
 */
public final class McpSyncClientHolder implements AutoCloseable {

  private static final Logger LOGGER = LoggerFactory.getLogger(McpSyncClientHolder.class);

  private final String clientId;
  private final Function<Runnable, McpSyncClient> clientFactory;

  private Generation current;
  private boolean closed;

  public McpSyncClientHolder(String clientId, Function<Runnable, McpSyncClient> clientFactory) {
    this.clientId = clientId;
    this.clientFactory = clientFactory;
    this.current = newGeneration();
  }

  /** A holder of one client that is never replaced. */
  static McpSyncClientHolder fixed(String clientId, McpSyncClient client) {
    return new McpSyncClientHolder(clientId, ignored -> client);
  }

  public synchronized McpSyncClient get() {
    if (closed) {
      throw new IllegalStateException("MCP client '%s' is closed".formatted(clientId));
    }

    if (current.failed.get()) {
      LOGGER.info("MCP({}): Replacing client after the MCP server lost its session", clientId);
      closeQuietly(current.client);
      current = newGeneration();
    }

    return current.client;
  }

  /**
   * Whether the server lost the session of the given client, which the holder got from {@link
   * #get()}. A client that the holder has already replaced counts as lost.
   */
  synchronized boolean sessionLost(McpSyncClient client) {
    return !current.client.equals(client) || current.failed.get();
  }

  @Override
  public synchronized void close() {
    closed = true;
    current.client.close();
  }

  private Generation newGeneration() {
    final var failed = new AtomicBoolean();
    return new Generation(clientFactory.apply(() -> failed.set(true)), failed);
  }

  private void closeQuietly(McpSyncClient client) {
    try {
      client.close();
    } catch (RuntimeException e) {
      LOGGER.debug("MCP({}): Failed to close the replaced client", clientId, e);
    }
  }

  private record Generation(McpSyncClient client, AtomicBoolean failed) {}
}
