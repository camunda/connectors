/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.mcp.client.framework.mcpsdk.rpc;

import static io.camunda.connector.agenticai.mcp.client.model.content.McpTextContent.textContent;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.mcp.client.filters.AllowDenyList;
import io.camunda.connector.agenticai.mcp.client.model.result.McpClientCallToolResult;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpTransportException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The delegate runs a failed request once more on a new client when the server lost the session.
 */
class McpSdkMcpClientDelegateSessionLossTest {

  private static final AllowDenyList EVERYTHING = AllowDenyList.allowingEverything();
  private static final Map<String, Object> TOOL_CALL =
      Map.of("name", "tool", "arguments", Map.of());

  private final List<McpSyncClient> clients = new ArrayList<>();

  /** Sets up the client that the holder makes, with the callback of its transport. */
  private interface ClientBehavior {
    void apply(McpSyncClient client, Runnable sessionLost);
  }

  @Test
  void runsAThrowingRequestOnANewClientAfterTheSessionWasLost() {
    final var testee =
        delegate(
            (client, sessionLost) -> failListToolsWithLostSession(client, sessionLost),
            (client, sessionLost) -> when(client.listTools()).thenReturn(noTools()));

    assertThat(testee.listTools(EVERYTHING, Map.of()).toolDefinitions()).isEmpty();

    assertThat(clients).hasSize(2);
    verify(clients.get(0)).listTools();
    verify(clients.get(0)).close();
    verify(clients.get(1)).listTools();
  }

  @Test
  void runsAToolCallThatFailedWithAnErrorResultOnANewClientAfterTheSessionWasLost() {
    final var testee =
        delegate(
            (client, sessionLost) -> failToolCallWithLostSession(client, sessionLost),
            (client, sessionLost) ->
                when(client.callTool(any(McpSchema.CallToolRequest.class)))
                    .thenReturn(toolResult("done")));

    assertThat(testee.callTool(TOOL_CALL, EVERYTHING, Map.of()))
        .isEqualTo(new McpClientCallToolResult("tool", List.of(textContent("done")), false));

    assertThat(clients).hasSize(2);
    verify(clients.get(0)).callTool(any(McpSchema.CallToolRequest.class));
    verify(clients.get(1)).callTool(any(McpSchema.CallToolRequest.class));
  }

  @Test
  void doesNotRetryAToolCallWithAnErrorThatTheServerReportedAfterTheSessionWasLost() {
    final var testee =
        delegate(
            (client, sessionLost) ->
                reportToolErrorWithLostSession(client, sessionLost, "File not found"),
            (client, sessionLost) ->
                when(client.callTool(any(McpSchema.CallToolRequest.class)))
                    .thenReturn(toolResult("done")));

    assertThat(testee.callTool(TOOL_CALL, EVERYTHING, Map.of()))
        .isEqualTo(
            new McpClientCallToolResult("tool", List.of(textContent("File not found")), true));

    assertThat(clients).hasSize(1);
    verify(clients.get(0)).callTool(any(McpSchema.CallToolRequest.class));
  }

  @Test
  void doesNotRetryAThrowingRequestWhenTheSessionWasNotLost() {
    final var testee =
        delegate((client, sessionLost) ->
            when(client.listTools()).thenThrow(new McpTransportException("busy")));

    assertThatThrownBy(() -> testee.listTools(EVERYTHING, Map.of()))
        .isInstanceOf(McpTransportException.class)
        .hasMessage("busy");

    assertThat(clients).hasSize(1);
    verify(clients.get(0)).listTools();
  }

  @Test
  void doesNotRetryAToolCallThatFailedWithoutALostSession() {
    final var testee =
        delegate((client, sessionLost) ->
            when(client.callTool(any(McpSchema.CallToolRequest.class)))
                .thenThrow(new McpTransportException("busy")));

    final var result = testee.callTool(TOOL_CALL, EVERYTHING, Map.of());

    assertThat(result.isError()).isTrue();
    assertThat(clients).hasSize(1);
    verify(clients.get(0)).callTool(any(McpSchema.CallToolRequest.class));
  }

  @Test
  void runsARequestOnlyOnceMoreWhenTheNewClientLosesTheSessionToo() {
    final var testee =
        delegate(
            (client, sessionLost) -> failListToolsWithLostSession(client, sessionLost),
            (client, sessionLost) -> failListToolsWithLostSession(client, sessionLost));

    assertThatThrownBy(() -> testee.listTools(EVERYTHING, Map.of()))
        .isInstanceOf(McpTransportException.class);

    assertThat(clients).hasSize(2);
    verify(clients.get(0)).listTools();
    verify(clients.get(1)).listTools();
  }

  private McpSdkMcpClientDelegate delegate(ClientBehavior... behaviors) {
    return new McpSdkMcpClientDelegate(
        "testClient",
        new McpSyncClientHolder(
            "testClient",
            onSessionLost -> {
              final var client = mock(McpSyncClient.class);
              behaviors[clients.size()].apply(client, onSessionLost);
              clients.add(client);
              return client;
            }),
        new ObjectMapper());
  }

  private static void failListToolsWithLostSession(McpSyncClient client, Runnable sessionLost) {
    doAnswer(
            invocation -> {
              sessionLost.run();
              throw new McpTransportException(
                  "Sending message failed with a non-OK HTTP code: 404");
            })
        .when(client)
        .listTools();
  }

  private static void failToolCallWithLostSession(McpSyncClient client, Runnable sessionLost) {
    doAnswer(
            invocation -> {
              sessionLost.run();
              throw new McpTransportException(
                  "Sending message failed with a non-OK HTTP code: 404");
            })
        .when(client)
        .callTool(any(McpSchema.CallToolRequest.class));
  }

  /** The server answers the tool call with an error result while the client loses the session. */
  private static void reportToolErrorWithLostSession(
      McpSyncClient client, Runnable sessionLost, String text) {
    doAnswer(
            invocation -> {
              sessionLost.run();
              return new McpSchema.CallToolResult(
                  List.of(McpSchema.TextContent.builder(text).build()), true, null, null);
            })
        .when(client)
        .callTool(any(McpSchema.CallToolRequest.class));
  }

  private static McpSchema.CallToolResult toolResult(String text) {
    return new McpSchema.CallToolResult(
        List.of(McpSchema.TextContent.builder(text).build()), false, null, null);
  }

  private static McpSchema.ListToolsResult noTools() {
    return McpSchema.ListToolsResult.builder(Collections.emptyList()).build();
  }
}
