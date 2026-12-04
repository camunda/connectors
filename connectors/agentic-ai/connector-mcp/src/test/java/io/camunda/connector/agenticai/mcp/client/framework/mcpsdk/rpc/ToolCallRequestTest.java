/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.mcp.client.framework.mcpsdk.rpc;

import static io.camunda.connector.agenticai.mcp.client.model.content.McpTextContent.textContent;
import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.argumentSet;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.mcp.client.filters.AllowDenyList;
import io.camunda.connector.agenticai.mcp.client.filters.AllowDenyListBuilder;
import io.camunda.connector.agenticai.mcp.client.model.content.McpBlobContent;
import io.camunda.connector.agenticai.mcp.client.model.content.McpEmbeddedResourceContent;
import io.camunda.connector.agenticai.mcp.client.model.content.McpObjectContent;
import io.camunda.connector.agenticai.mcp.client.model.content.McpResourceLinkContent;
import io.camunda.connector.agenticai.mcp.client.model.content.McpTextContent;
import io.camunda.connector.agenticai.mcp.client.model.result.McpClientCallToolResult;
import io.camunda.connector.api.error.ConnectorException;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ToolCallRequestTest {

  private static final AllowDenyList EMPTY_FILTER = AllowDenyList.allowingEverything();

  @Mock private McpSyncClient mcpClient;

  private final ToolCallRequest testee = new ToolCallRequest("testClient", new ObjectMapper());

  @Test
  void executesTool_whenToolAllowedByFilter() {
    when(mcpClient.callTool(any(McpSchema.CallToolRequest.class)))
        .thenReturn(callToolResult("Tool execution result"));

    final var result =
        testee.execute(
            mcpClient,
            EMPTY_FILTER,
            Map.of("name", "test-tool", "arguments", Map.of("arg1", "value1")),
            Map.of());

    assertThat(result)
        .isInstanceOfSatisfying(
            McpClientCallToolResult.class,
            res -> {
              assertThat(res.name()).isEqualTo("test-tool");
              assertThat(res.isError()).isFalse();
              assertThat(res.content()).containsExactly(textContent("Tool execution result"));
            });
  }

  @ParameterizedTest
  @MethodSource("variousContents")
  void returnsProperlyMappedToolContent_whenDifferentContentTypesReturned(
      ToolCallExpectation expectation) {
    when(mcpClient.callTool(any(McpSchema.CallToolRequest.class))).thenReturn(expectation.result);

    final var result =
        testee.execute(
            mcpClient,
            EMPTY_FILTER,
            Map.of("name", "a-name", "arguments", Map.of("arg1", "value1")),
            Map.of());

    assertThat(result)
        .isInstanceOfSatisfying(
            McpClientCallToolResult.class,
            toolCallResult ->
                assertThat(toolCallResult)
                    .usingRecursiveComparison()
                    .isEqualTo(expectation.domainResult));
  }

  @ParameterizedTest
  @NullAndEmptySource
  void handlesEmptyArguments(Map<String, Object> arguments) {
    when(mcpClient.callTool(any(McpSchema.CallToolRequest.class)))
        .thenReturn(callToolResult("Success with no args"));

    final var parameters = new LinkedHashMap<String, Object>();
    parameters.put("name", "test-tool");
    if (arguments != null) {
      parameters.put("arguments", arguments);
    }

    final var result = testee.execute(mcpClient, EMPTY_FILTER, parameters, Map.of());

    assertThat(result)
        .isInstanceOfSatisfying(
            McpClientCallToolResult.class,
            res -> {
              assertThat(res.name()).isEqualTo("test-tool");
              assertThat(res.isError()).isFalse();
              assertThat(res.content()).containsExactly(textContent("Success with no args"));
            });
  }

  @ParameterizedTest
  @MethodSource("toolExecutionArguments")
  void handlesDifferentTypesOfArguments(String toolName, Map<String, Object> arguments) {
    when(mcpClient.callTool(any(McpSchema.CallToolRequest.class)))
        .thenReturn(callToolResult("Successful result"));

    final var result =
        testee.execute(
            mcpClient, EMPTY_FILTER, Map.of("name", toolName, "arguments", arguments), Map.of());

    assertThat(result)
        .isInstanceOfSatisfying(
            McpClientCallToolResult.class,
            res -> {
              assertThat(res.name()).isEqualTo(toolName);
              assertThat(res.isError()).isFalse();
              assertThat(res.content()).containsExactly(textContent("Successful result"));
            });
  }

  @Test
  void returnsDefaultResponseText_whenResponseContentIsEmpty() {
    when(mcpClient.callTool(any(McpSchema.CallToolRequest.class)))
        .thenReturn(new McpSchema.CallToolResult(List.of(), false, null, null));

    final var result =
        testee.execute(
            mcpClient,
            EMPTY_FILTER,
            Map.of("name", "test-tool", "arguments", Map.of("arg1", "value1")),
            Map.of());

    assertThat(result)
        .isInstanceOfSatisfying(
            McpClientCallToolResult.class,
            res -> {
              assertThat(res.name()).isEqualTo("test-tool");
              assertThat(res.isError()).isFalse();
              assertThat(res.content())
                  .containsExactly(
                      textContent("Tool execution succeeded, but returned no result."));
            });
  }

  @Test
  void throwsException_whenToolNameIsNotPresent() {
    reset(mcpClient);

    assertThatThrownBy(() ->
            testee.execute(
                mcpClient, EMPTY_FILTER, Map.of("arguments", Map.of("arg1", "value1")), Map.of()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Tool name must not be null");
  }

  @Test
  void returnsError_whenToolNotIncludedInFilter() {
    final var filter = AllowDenyListBuilder.builder().allowed(List.of("allowed-tool")).build();

    final var result =
        testee.execute(
            mcpClient,
            filter,
            Map.of("name", "blocked-tool", "arguments", Map.of("arg1", "value1")),
            Map.of());

    assertThat(result)
        .isInstanceOfSatisfying(
            McpClientCallToolResult.class,
            res -> {
              assertThat(res.name()).isEqualTo("blocked-tool");
              assertThat(res.isError()).isTrue();
              assertThat(res.content())
                  .containsExactly(
                      textContent(
                          "Executing tool 'blocked-tool' is not allowed by filter configuration: [allowed=[allowed-tool], denied=[]]"));
            });
  }

  @Test
  void throwsException_whenInvalidCallToolOperationParamsProvided() {
    assertThatThrownBy(() ->
            testee.execute(
                mcpClient,
                EMPTY_FILTER,
                Map.of("name", List.of("foo", "bar"), "something", "else"),
                Map.of()))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            ex -> {
              assertThat(ex.getErrorCode()).isEqualTo("MCP_CLIENT_INVALID_PARAMS");
              assertThat(ex)
                  .hasMessageStartingWith("Unable to convert parameters passed to MCP client:")
                  .hasMessageContaining(
                      "Cannot deserialize value of type `java.lang.String` from Array value");
            });
  }

  @Test
  void returnsError_whenToolExcludedInFilter() {
    final var filter = AllowDenyListBuilder.builder().denied(List.of("blocked-tool")).build();

    final var result =
        testee.execute(
            mcpClient,
            filter,
            Map.of("name", "blocked-tool", "arguments", Map.of("arg1", "value1")),
            Map.of());

    assertThat(result)
        .isInstanceOfSatisfying(
            McpClientCallToolResult.class,
            res -> {
              assertThat(res.name()).isEqualTo("blocked-tool");
              assertThat(res.isError()).isTrue();
              assertThat(res.content())
                  .containsExactly(
                      textContent(
                          "Executing tool 'blocked-tool' is not allowed by filter configuration: [allowed=[], denied=[blocked-tool]]"));
            });
  }

  @Test
  void returnsError_whenToolExecutionFails() {
    when(mcpClient.callTool(any(McpSchema.CallToolRequest.class)))
        .thenThrow(new RuntimeException("Tool execution failed"));

    final var result =
        testee.execute(
            mcpClient,
            EMPTY_FILTER,
            Map.of("name", "failing-tool", "arguments", Map.of("arg1", "value1")),
            Map.of());

    assertThat(result)
        .isInstanceOfSatisfying(
            McpClientCallToolResult.class,
            res -> {
              assertThat(res.name()).isEqualTo("failing-tool");
              assertThat(res.isError()).isTrue();
              assertThat(res.content())
                  .containsExactly(
                      textContent("Error executing tool 'failing-tool': Tool execution failed"));
            });
  }

  @Test
  void returnsError_whenServerReportsToolError() {
    when(mcpClient.callTool(any(McpSchema.CallToolRequest.class)))
        .thenReturn(
            new McpSchema.CallToolResult(
                List.of(new McpSchema.TextContent("File not found")), true, null, null));

    final var result =
        testee.execute(
            mcpClient,
            EMPTY_FILTER,
            Map.of("name", "failing-tool", "arguments", Map.of("arg1", "value1")),
            Map.of());

    assertThat(result)
        .isEqualTo(
            new McpClientCallToolResult(
                "failing-tool", List.of(textContent("File not found")), true));
  }

  @Test
  void returnsError_whenServerReportsToolErrorWithStructuredContent() {
    when(mcpClient.callTool(any(McpSchema.CallToolRequest.class)))
        .thenReturn(
            new McpSchema.CallToolResult(List.of(), true, Map.of("code", "NOT_FOUND"), null));

    final var result =
        testee.execute(
            mcpClient,
            EMPTY_FILTER,
            Map.of("name", "failing-tool", "arguments", Map.of("arg1", "value1")),
            Map.of());

    assertThat(result)
        .isEqualTo(
            new McpClientCallToolResult(
                "failing-tool",
                List.of(new McpObjectContent(Map.of("code", "NOT_FOUND"), null)),
                true));
  }

  @Test
  void returnsOnlyStructuredContent_whenServerReportsToolErrorWithStructuredContentAndText() {
    // structured content wins over the text blocks, for failed results as for successful ones
    when(mcpClient.callTool(any(McpSchema.CallToolRequest.class)))
        .thenReturn(
            new McpSchema.CallToolResult(
                List.of(new McpSchema.TextContent("File not found")),
                true,
                Map.of("code", "NOT_FOUND"),
                null));

    final var result =
        testee.execute(
            mcpClient,
            EMPTY_FILTER,
            Map.of("name", "failing-tool", "arguments", Map.of("arg1", "value1")),
            Map.of());

    assertThat(result)
        .isEqualTo(
            new McpClientCallToolResult(
                "failing-tool",
                List.of(new McpObjectContent(Map.of("code", "NOT_FOUND"), null)),
                true));
  }

  @Test
  void returnsErrorWithDefaultText_whenServerReportsToolErrorWithOnlyBlankText() {
    when(mcpClient.callTool(any(McpSchema.CallToolRequest.class)))
        .thenReturn(
            new McpSchema.CallToolResult(
                List.of(new McpSchema.TextContent("  ")), true, null, null));

    final var result =
        testee.execute(
            mcpClient,
            EMPTY_FILTER,
            Map.of("name", "failing-tool", "arguments", Map.of("arg1", "value1")),
            Map.of());

    assertThat(result)
        .isEqualTo(
            new McpClientCallToolResult(
                "failing-tool",
                List.of(textContent("Tool execution failed, but returned no result.")),
                true));
  }

  @Test
  void returnsSuccess_whenServerOmitsErrorFlag() {
    // isError is optional in the MCP schema and defaults to false
    when(mcpClient.callTool(any(McpSchema.CallToolRequest.class)))
        .thenReturn(
            new McpSchema.CallToolResult(
                List.of(new McpSchema.TextContent("Tool execution result")), null, null, null));

    final var result =
        testee.execute(
            mcpClient,
            EMPTY_FILTER,
            Map.of("name", "test-tool", "arguments", Map.of("arg1", "value1")),
            Map.of());

    assertThat(result)
        .isEqualTo(
            new McpClientCallToolResult(
                "test-tool", List.of(textContent("Tool execution result")), false));
  }

  @Test
  void returnsErrorWithDefaultText_whenServerReportsToolErrorWithoutContent() {
    when(mcpClient.callTool(any(McpSchema.CallToolRequest.class)))
        .thenReturn(new McpSchema.CallToolResult(List.of(), true, null, null));

    final var result =
        testee.execute(
            mcpClient,
            EMPTY_FILTER,
            Map.of("name", "failing-tool", "arguments", Map.of("arg1", "value1")),
            Map.of());

    assertThat(result)
        .isEqualTo(
            new McpClientCallToolResult(
                "failing-tool",
                List.of(textContent("Tool execution failed, but returned no result.")),
                true));
  }

  @ParameterizedTest
  @MethodSource("blankTexts")
  void returnsDefaultResponseText_whenTheOnlyContentIsBlankText(String blankText) {
    when(mcpClient.callTool(any(McpSchema.CallToolRequest.class)))
        .thenReturn(callToolResult(blankText));

    final var result =
        testee.execute(
            mcpClient,
            EMPTY_FILTER,
            Map.of("name", "test-tool", "arguments", Map.of("arg1", "value1")),
            Map.of());

    assertThat(result)
        .isEqualTo(
            new McpClientCallToolResult(
                "test-tool",
                List.of(textContent("Tool execution succeeded, but returned no result.")),
                false));
  }

  @Test
  void skipsBlankTextContent_whenOtherContentIsReturned() {
    when(mcpClient.callTool(any(McpSchema.CallToolRequest.class)))
        .thenReturn(
            new McpSchema.CallToolResult(
                List.of(new McpSchema.TextContent(""), new McpSchema.TextContent("Deleted 3 rows")),
                false,
                null,
                null));

    final var result =
        testee.execute(
            mcpClient,
            EMPTY_FILTER,
            Map.of("name", "test-tool", "arguments", Map.of("arg1", "value1")),
            Map.of());

    assertThat(result)
        .isEqualTo(
            new McpClientCallToolResult(
                "test-tool", List.of(textContent("Deleted 3 rows")), false));
  }

  private static Stream<Arguments> blankTexts() {
    return Stream.of(
        argumentSet("empty text", ""),
        argumentSet("line break only", "\n"),
        argumentSet("spaces only", "   "));
  }

  @Test
  void forwardsMetaUnmodified_whenMetaConfigured() {
    when(mcpClient.callTool(any(McpSchema.CallToolRequest.class)))
        .thenReturn(callToolResult("Tool execution result"));

    final var meta = McpRpcTestFixtures.EXAMPLE_META;

    testee.execute(
        mcpClient,
        EMPTY_FILTER,
        Map.of("name", "test-tool", "arguments", Map.of("arg1", "value1")),
        meta);

    final var captor = ArgumentCaptor.forClass(McpSchema.CallToolRequest.class);
    verify(mcpClient).callTool(captor.capture());
    assertThat(captor.getValue().meta()).isEqualTo(meta);
  }

  @ParameterizedTest
  @NullAndEmptySource
  void doesNotSendMeta_whenMetaNotConfigured(Map<String, Object> meta) {
    when(mcpClient.callTool(any(McpSchema.CallToolRequest.class)))
        .thenReturn(callToolResult("Tool execution result"));

    testee.execute(
        mcpClient,
        EMPTY_FILTER,
        Map.of("name", "test-tool", "arguments", Map.of("arg1", "value1")),
        meta);

    final var captor = ArgumentCaptor.forClass(McpSchema.CallToolRequest.class);
    verify(mcpClient).callTool(captor.capture());
    assertThat(captor.getValue().meta()).isNull();
  }

  private static Stream<Arguments> variousContents() {
    return Stream.of(
        argumentSet(
            "text content",
            new ToolCallExpectation(
                callToolResult("This is a text"),
                new McpClientCallToolResult(
                    "a-name", List.of(new McpTextContent("This is a text", null)), false))),
        argumentSet(
            "image content",
            new ToolCallExpectation(
                callToolResult("image".getBytes(StandardCharsets.UTF_8)),
                new McpClientCallToolResult(
                    "a-name",
                    List.of(
                        new McpBlobContent(
                            "image".getBytes(StandardCharsets.UTF_8),
                            "image/png",
                            castToNonNull(null))),
                    false))),
        argumentSet(
            "structured content",
            new ToolCallExpectation(
                callToolResult(Map.of("key", "value", "key2", List.of(1, 2, 3))),
                new McpClientCallToolResult(
                    "a-name",
                    List.of(
                        new McpObjectContent(
                            Map.of("key", "value", "key2", List.of(1, 2, 3)), null)),
                    false))),
        argumentSet(
            "embedded resource - text",
            new ToolCallExpectation(
                callToolResultWithEmbeddedTextResource(
                    "uri://resource", "text/plain", "resource text"),
                new McpClientCallToolResult(
                    "a-name",
                    List.of(
                        new McpEmbeddedResourceContent(
                            new McpEmbeddedResourceContent.TextResource(
                                "uri://resource", "text/plain", "resource text"),
                            castToNonNull(null))),
                    false))),
        argumentSet(
            "embedded resource - blob",
            new ToolCallExpectation(
                callToolResultWithEmbeddedBlobResource(
                    "uri://resource",
                    "application/octet-stream",
                    "blob data".getBytes(StandardCharsets.UTF_8)),
                new McpClientCallToolResult(
                    "a-name",
                    List.of(
                        new McpEmbeddedResourceContent(
                            new McpEmbeddedResourceContent.BlobResource(
                                "uri://resource",
                                "application/octet-stream",
                                "blob data".getBytes(StandardCharsets.UTF_8)),
                            castToNonNull(null))),
                    false))),
        argumentSet(
            "resource link",
            new ToolCallExpectation(
                callToolResultWithResourceLink(
                    "uri://external-resource", "a-link", "A link", "text/plain", null),
                new McpClientCallToolResult(
                    "a-name",
                    List.of(
                        new McpResourceLinkContent(
                            "uri://external-resource",
                            "a-link",
                            "A link",
                            "text/plain",
                            castToNonNull(null))),
                    false))));
  }

  private static McpSchema.CallToolResult callToolResult(String resultText) {
    return new McpSchema.CallToolResult(
        List.of(new McpSchema.TextContent(resultText)), false, null, null);
  }

  private static McpSchema.CallToolResult callToolResult(byte[] blob) {
    return new McpSchema.CallToolResult(
        List.of(
            new McpSchema.ImageContent(
                null, Base64.getEncoder().encodeToString(blob), "image/png")),
        false,
        null,
        null);
  }

  private static McpSchema.CallToolResult callToolResult(Object structuredContent) {
    return new McpSchema.CallToolResult(List.of(), false, structuredContent, null);
  }

  private static McpSchema.CallToolResult callToolResultWithEmbeddedTextResource(
      String uri, String mimeType, String text) {
    return new McpSchema.CallToolResult(
        List.of(
            new McpSchema.EmbeddedResource(
                null, new McpSchema.TextResourceContents(uri, mimeType, text))),
        false,
        null,
        null);
  }

  private static McpSchema.CallToolResult callToolResultWithEmbeddedBlobResource(
      String uri, String mimeType, byte[] blob) {
    return new McpSchema.CallToolResult(
        List.of(
            new McpSchema.EmbeddedResource(
                null,
                new McpSchema.BlobResourceContents(
                    uri, mimeType, Base64.getEncoder().encodeToString(blob)))),
        false,
        null,
        null);
  }

  private static McpSchema.CallToolResult callToolResultWithResourceLink(
      String uri,
      String name,
      String description,
      String mimeType,
      @Nullable Map<String, Object> meta) {
    return new McpSchema.CallToolResult(
        List.of(
            new McpSchema.ResourceLink(name, null, uri, description, mimeType, null, null, meta)),
        false,
        null,
        null);
  }

  static Stream<Arguments> toolExecutionArguments() {
    return Stream.of(
        arguments("valid-tool", Map.of("key", "value")),
        arguments("tool-with-complex-args", Map.of("nested", Map.of("key", "value"))));
  }

  record ToolCallExpectation(
      McpSchema.CallToolResult result, McpClientCallToolResult domainResult) {}
}
