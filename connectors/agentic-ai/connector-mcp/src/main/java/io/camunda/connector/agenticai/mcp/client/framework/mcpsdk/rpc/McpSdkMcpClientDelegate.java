/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.mcp.client.framework.mcpsdk.rpc;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.mcp.client.execution.McpClientDelegate;
import io.camunda.connector.agenticai.mcp.client.filters.AllowDenyList;
import io.camunda.connector.agenticai.mcp.client.model.result.McpClientCallToolResult;
import io.camunda.connector.agenticai.mcp.client.model.result.McpClientGetPromptResult;
import io.camunda.connector.agenticai.mcp.client.model.result.McpClientListPromptsResult;
import io.camunda.connector.agenticai.mcp.client.model.result.McpClientListResourceTemplatesResult;
import io.camunda.connector.agenticai.mcp.client.model.result.McpClientListResourcesResult;
import io.camunda.connector.agenticai.mcp.client.model.result.McpClientListToolsResult;
import io.camunda.connector.agenticai.mcp.client.model.result.McpClientReadResourceResult;
import io.modelcontextprotocol.client.McpSyncClient;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

public class McpSdkMcpClientDelegate implements McpClientDelegate {

  private final String clientId;

  private final McpSyncClientHolder clientHolder;

  private final ObjectMapper objectMapper;

  public McpSdkMcpClientDelegate(
      String clientId, McpSyncClient delegate, ObjectMapper objectMapper) {
    this(clientId, McpSyncClientHolder.fixed(clientId, delegate), objectMapper);
  }

  public McpSdkMcpClientDelegate(
      String clientId, McpSyncClientHolder clientHolder, ObjectMapper objectMapper) {
    this.clientId = clientId;
    this.clientHolder = clientHolder;
    this.objectMapper = objectMapper;
  }

  @Override
  public String clientId() {
    return clientId;
  }

  @Override
  public McpClientListToolsResult listTools(AllowDenyList filter, Map<String, Object> meta) {
    return execute(client -> new ListToolsRequest(clientId).execute(client, filter, meta));
  }

  @Override
  public McpClientCallToolResult callTool(
      Map<String, Object> params, AllowDenyList filter, Map<String, Object> meta) {
    // only a failed request runs again, not one that returned an error result of the server
    return execute(
            client ->
                new ToolCallRequest(clientId, objectMapper)
                    .executeForOutcome(client, filter, params, meta),
            outcome -> outcome instanceof ToolCallRequest.Outcome.FailedRequest)
        .result();
  }

  @Override
  public McpClientListResourcesResult listResources(
      AllowDenyList filter, Map<String, Object> meta) {
    return execute(client -> new ListResourcesRequest(clientId).execute(client, filter, meta));
  }

  @Override
  public McpClientListResourceTemplatesResult listResourceTemplates(
      AllowDenyList filter, Map<String, Object> meta) {
    return execute(
        client -> new ListResourceTemplatesRequest(clientId).execute(client, filter, meta));
  }

  @Override
  public McpClientReadResourceResult readResource(
      Map<String, Object> params, AllowDenyList filter, Map<String, Object> meta) {
    return execute(
        client -> new ReadResourceRequest(clientId).execute(client, filter, params, meta));
  }

  @Override
  public McpClientListPromptsResult listPrompts(AllowDenyList filter, Map<String, Object> meta) {
    return execute(client -> new ListPromptsRequest(clientId).execute(client, filter, meta));
  }

  @Override
  public McpClientGetPromptResult getPrompt(
      Map<String, Object> params, AllowDenyList filter, Map<String, Object> meta) {
    return execute(client -> new GetPromptRequest(clientId).execute(client, filter, params, meta));
  }

  private <T> T execute(Function<McpSyncClient, T> request) {
    return execute(request, result -> false);
  }

  /**
   * Runs the request on the client of the holder. When the server lost the session of the client
   * and the request failed, it runs once more on the new client that the holder then provides. The
   * server rejects the request that meets the lost session, so that request did not run. The holder
   * tracks the lost session per client, not per request: a request that fails on the same client at
   * the same time, for example because the restart closed its event stream, runs again too, and the
   * server may have run it before.
   *
   * @param failed whether a result stands for a failed request, for a request that does not throw
   */
  private <T> T execute(Function<McpSyncClient, T> request, Predicate<T> failed) {
    final var client = clientHolder.get();
    try {
      final var result = request.apply(client);
      if (!failed.test(result) || !clientHolder.sessionLost(client)) {
        return result;
      }
    } catch (RuntimeException e) {
      if (!clientHolder.sessionLost(client)) {
        throw e;
      }
    }

    return request.apply(clientHolder.get());
  }

  @Override
  public void close() throws Exception {
    this.clientHolder.close();
  }
}
