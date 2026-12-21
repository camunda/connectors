/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.mcp.client.framework.mcpsdk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpTransportException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

class SessionLostAwareTransportTest {

  private final McpClientTransport delegate = mock(McpClientTransport.class);
  private final AtomicInteger sessionLost = new AtomicInteger();
  private final SessionLostAwareTransport testee =
      new SessionLostAwareTransport(delegate, sessionLost::incrementAndGet);

  private final McpSchema.JSONRPCMessage message =
      new McpSchema.JSONRPCRequest("2.0", "tools/list", 1, null);

  @Test
  void reportsASendThatTheServerAnsweredWithNotFound() {
    failSendWith(
        new McpTransportException(
            "Sending message failed with a non-OK HTTP code: 404 - Session not found: abc"));

    assertThatThrownBy(() -> testee.sendMessage(message).block())
        .isInstanceOf(McpTransportException.class)
        .hasMessageContaining("404");
    assertThat(sessionLost).hasValue(1);
  }

  @Test
  void reportsANotFoundThatIsWrapped() {
    failSendWith(
        new IllegalStateException(
            "wrapper",
            new McpTransportException("Sending message failed with a non-OK HTTP code: 404 - x")));

    assertThatThrownBy(() -> testee.sendMessage(message).block())
        .isInstanceOf(IllegalStateException.class);
    assertThat(sessionLost).hasValue(1);
  }

  @Test
  void doesNotReportOtherFailuresOfASend() {
    failSendWith(
        new McpTransportException("Sending message failed with a non-OK HTTP code: 503 - busy"));

    assertThatThrownBy(() -> testee.sendMessage(message).block())
        .isInstanceOf(McpTransportException.class);
    assertThat(sessionLost).hasValue(0);
  }

  @Test
  void doesNotReportASuccessfulSend() {
    when(delegate.sendMessage(any())).thenReturn(Mono.empty());

    testee.sendMessage(message).block();

    assertThat(sessionLost).hasValue(0);
  }

  private void failSendWith(Throwable error) {
    when(delegate.sendMessage(any())).thenReturn(Mono.error(error));
  }
}
