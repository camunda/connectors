/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.mcp.client.framework.mcpsdk.rpc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import io.modelcontextprotocol.client.McpSyncClient;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class McpSyncClientHolderTest {

  private final List<McpSyncClient> clients = new ArrayList<>();
  private final List<Runnable> failureCallbacks = new ArrayList<>();

  private final McpSyncClientHolder holder =
      new McpSyncClientHolder(
          "client",
          onSessionLost -> {
            final var client = mock(McpSyncClient.class);
            clients.add(client);
            failureCallbacks.add(onSessionLost);
            return client;
          });

  @Test
  void keepsTheClientWhileNoSendFailed() {
    assertThat(holder.get()).isSameAs(holder.get());
    assertThat(clients).hasSize(1);
  }

  @Test
  void replacesTheClientAfterAFailedSend() {
    final var first = holder.get();

    failureCallbacks.getFirst().run();

    final var second = holder.get();
    assertThat(second).isNotSameAs(first);
    assertThat(holder.get()).isSameAs(second);
    verify(first).close();
    verifyNoInteractions(second);
  }

  @Test
  void replacesTheClientEvenWhenClosingTheFailedOneFails() {
    final var first = holder.get();
    doThrow(new IllegalStateException("closing failed")).when(first).close();
    failureCallbacks.getFirst().run();

    assertThat(holder.get()).isNotSameAs(first);
  }

  @Test
  void ignoresAFailureOfAClientThatWasAlreadyReplaced() {
    holder.get();
    failureCallbacks.getFirst().run();
    final var second = holder.get();

    failureCallbacks.getFirst().run();

    assertThat(holder.get()).isSameAs(second);
  }

  @Test
  void reportsTheSessionOfAReplacedClientAsLost() {
    final var first = holder.get();
    assertThat(holder.sessionLost(first)).isFalse();

    failureCallbacks.getFirst().run();
    assertThat(holder.sessionLost(first)).isTrue();

    final var second = holder.get();
    assertThat(holder.sessionLost(first)).isTrue();
    assertThat(holder.sessionLost(second)).isFalse();
  }

  @Test
  void closesTheCurrentClient() {
    holder.get();
    failureCallbacks.getFirst().run();
    final var second = holder.get();

    holder.close();

    verify(second).close();
    assertThatThrownBy(holder::get).isInstanceOf(IllegalStateException.class);
  }
}
