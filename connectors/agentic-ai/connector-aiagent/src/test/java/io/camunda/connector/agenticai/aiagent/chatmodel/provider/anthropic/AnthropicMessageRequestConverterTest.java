/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic;

import static io.camunda.connector.agenticai.aiagent.agent.AgentErrorCodes.ERROR_CODE_FAILED_MODEL_CALL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import com.anthropic.core.JsonValue;
import com.anthropic.core.ObjectMappers;
import com.anthropic.models.messages.MessageParam;
import com.anthropic.models.messages.ThinkingConfigAdaptive;
import com.fasterxml.jackson.databind.JsonNode;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.SystemMessage;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ProviderContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ReasoningContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.request.ResponseFormatConfiguration.JsonResponseFormatConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.ResponseFormatConfiguration.TextResponseFormatConfiguration;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.request.AgentTaskResponseConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicApiBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicCustomBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicConnection;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel.AnthropicEffort;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel.AnthropicModelParameters;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel.AnthropicPromptCaching;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel.AnthropicThinking;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel.ThinkingDisplay;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel.ThinkingMode;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicCustomEndpointAuthentication.NoAuthentication;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.error.ConnectorException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.skyscreamer.jsonassert.JSONAssert;

class AnthropicMessageRequestConverterTest {

  private final AnthropicContentConverter contentConverter =
      new AnthropicContentConverter(TestObjectMapperSupplier.INSTANCE);
  private final AnthropicMessageRequestConverter converter =
      new AnthropicMessageRequestConverter(contentConverter);

  private static AnthropicChatModelConfiguration model(
      @Nullable AnthropicModelParameters parameters) {
    return new AnthropicChatModelConfiguration(
        new AnthropicConnection(
            new AnthropicApiBackend(
                new AnthropicApiBackend.AnthropicApi("sk-ant-test", null, null, null, null)),
            new AnthropicModel("claude-sonnet-4-6", parameters),
            null));
  }

  /** Builds a model with only the prompt-caching toggle set. */
  private static AnthropicChatModelConfiguration promptCachingModel(
      @Nullable Boolean enablePromptCaching) {
    final var promptCaching =
        enablePromptCaching == null ? null : new AnthropicPromptCaching(enablePromptCaching);
    final var parameters =
        new AnthropicModelParameters(null, null, promptCaching, null, null, null, null);
    return new AnthropicChatModelConfiguration(
        new AnthropicConnection(
            new AnthropicApiBackend(
                new AnthropicApiBackend.AnthropicApi("sk-ant-test", null, null, null, null)),
            new AnthropicModel("claude-sonnet-4-6", parameters),
            null));
  }

  /** Builds a model on the {@code custom} backend with the given additional body params. */
  private static AnthropicChatModelConfiguration customModel(
      @Nullable Map<String, Object> bodyProperties) {
    return customModel(null, null, bodyProperties);
  }

  /**
   * Builds a model on the {@code anthropic-api} backend with the given hidden headers, query
   * parameters, and additional body properties.
   */
  private static AnthropicChatModelConfiguration apiModel(
      @Nullable Map<String, String> headers,
      @Nullable Map<String, String> queryParameters,
      @Nullable Map<String, Object> bodyProperties) {
    return new AnthropicChatModelConfiguration(
        new AnthropicConnection(
            new AnthropicApiBackend(
                new AnthropicApiBackend.AnthropicApi(
                    "sk-ant-test", null, headers, queryParameters, bodyProperties)),
            new AnthropicModel("claude-sonnet-4-6", null),
            null));
  }

  /**
   * Builds a model on the {@code custom} backend with the given headers, query parameters, and
   * additional body properties.
   */
  private static AnthropicChatModelConfiguration customModel(
      @Nullable Map<String, String> headers,
      @Nullable Map<String, String> queryParameters,
      @Nullable Map<String, Object> bodyProperties) {
    return new AnthropicChatModelConfiguration(
        new AnthropicConnection(
            new AnthropicCustomBackend(
                new AnthropicCustomBackend.CustomBackend(
                    "https://example.com",
                    headers,
                    queryParameters,
                    bodyProperties,
                    new NoAuthentication())),
            new AnthropicModel("claude-sonnet-4-6", null),
            null));
  }

  private static JsonNode requestBodyAsJson(
      com.anthropic.models.messages.MessageCreateParams params) {
    return ObjectMappers.jsonMapper().valueToTree(params._body());
  }

  @Test
  void mapsSystemPromptToTopLevelSystemAndRemainingToMessages() {
    final var snapshot =
        new ConversationSnapshot(
            List.of(
                SystemMessage.builder().content(List.of(TextContent.textContent("sys"))).build(),
                UserMessage.builder().content(List.of(TextContent.textContent("hi"))).build()),
            List.of());

    final var params = converter.toMessageCreateParams(model(null), null, snapshot);

    assertThat(params.system()).isPresent();
    assertThat(params.system().orElseThrow().asString()).isEqualTo("sys");

    assertThat(params.messages()).hasSize(1);
    final var message = params.messages().get(0);
    assertThat(message.role()).isEqualTo(MessageParam.Role.USER);
    assertThat(message.content().asBlockParams()).hasSize(1);
    assertThat(message.content().asBlockParams().get(0).text().orElseThrow().text())
        .isEqualTo("hi");
  }

  @Test
  void mapsToolDefinitionsToTools() {
    final Map<String, Object> schema =
        Map.of(
            "type",
            "object",
            "properties",
            Map.of("quantity", Map.of("type", "integer")),
            "required",
            List.of("quantity"));
    final var snapshot =
        new ConversationSnapshot(
            List.of(UserMessage.builder().content(List.of(TextContent.textContent("hi"))).build()),
            List.of(
                ToolDefinition.builder()
                    .name("SuperfluxProduct")
                    .description("desc")
                    .inputSchema(schema)
                    .build()));

    final var params = converter.toMessageCreateParams(model(null), null, snapshot);

    assertThat(params.tools()).isPresent();
    assertThat(params.tools().orElseThrow()).hasSize(1);

    final var tool = params.tools().orElseThrow().get(0).tool().orElseThrow();
    assertThat(tool.name()).isEqualTo("SuperfluxProduct");
    assertThat(tool.description()).contains("desc");

    final var toolNode = requestBodyAsJson(params).path("tools").get(0);
    assertThat(toolNode.path("input_schema").path("type").asText()).isEqualTo("object");
    assertThat(
            toolNode.path("input_schema").path("properties").path("quantity").path("type").asText())
        .isEqualTo("integer");
    assertThat(toolNode.path("input_schema").path("required").get(0).asText())
        .isEqualTo("quantity");
  }

  @Test
  void mapsAssistantToolCallsAndToolResults() {
    final var snapshot =
        new ConversationSnapshot(
            List.of(
                UserMessage.builder()
                    .content(List.of(TextContent.textContent("please call the tool")))
                    .build(),
                AssistantMessage.builder()
                    .toolCalls(
                        List.of(
                            ToolCall.builder()
                                .id("id")
                                .name("name")
                                .arguments(Map.of("a", 5))
                                .build()))
                    .build(),
                ToolCallResultMessage.builder()
                    .results(
                        List.of(
                            ToolCallResultContent.builder()
                                .id("id")
                                .name("name")
                                .content(List.of(TextContent.textContent("result")))
                                .build()))
                    .build()),
            List.of());

    final var params = converter.toMessageCreateParams(model(null), null, snapshot);

    assertThat(params.messages()).hasSize(3);

    final var assistantMessage = params.messages().get(1);
    assertThat(assistantMessage.role()).isEqualTo(MessageParam.Role.ASSISTANT);
    final var toolUseBlock =
        assistantMessage.content().asBlockParams().stream()
            .filter(b -> b.toolUse().isPresent())
            .findFirst()
            .orElseThrow()
            .toolUse()
            .orElseThrow();
    assertThat(toolUseBlock.id()).isEqualTo("id");
    assertThat(toolUseBlock.name()).isEqualTo("name");
    assertThat(toolUseBlock.input()._additionalProperties().get("a")).isEqualTo(JsonValue.from(5));
    assertThat(toolUseBlock.caller()).isEmpty();

    final var toolResultMessage = params.messages().get(2);
    assertThat(toolResultMessage.role()).isEqualTo(MessageParam.Role.USER);
    final var toolResultBlock =
        toolResultMessage.content().asBlockParams().get(0).toolResult().orElseThrow();
    assertThat(toolResultBlock.toolUseId()).isEqualTo("id");
    assertThat(
            toolResultBlock.content().orElseThrow().asBlocks().get(0).text().orElseThrow().text())
        .isEqualTo("result");
  }

  @Test
  void roundTripsProviderContentBackToServerToolBlockParams() {
    // Same fixture shape used to prove the request-side round-trip of server-tool content blocks
    // captured by the response converter (Task 3): a code-execution server_tool_use block followed
    // by its code_execution_tool_result, referencing the same id, must be replayed byte-identically
    // as history on a subsequent request.
    final var serverToolUse =
        new ProviderContent(
            "anthropic",
            Map.of(
                "id",
                "srvtoolu_01",
                "name",
                "code_execution",
                "type",
                "server_tool_use",
                "input",
                Map.of("code", "print(1)")),
            null);
    final var codeExecutionToolResult =
        new ProviderContent(
            "anthropic",
            Map.of(
                "tool_use_id",
                "srvtoolu_01",
                "type",
                "code_execution_tool_result",
                "content",
                Map.of(
                    "type",
                    "code_execution_result",
                    "stdout",
                    "1\n",
                    "stderr",
                    "",
                    "return_code",
                    0L)),
            null);

    final var snapshot =
        new ConversationSnapshot(
            List.of(
                UserMessage.builder()
                    .content(List.of(TextContent.textContent("run some code")))
                    .build(),
                AssistantMessage.builder()
                    .content(
                        List.of(
                            TextContent.textContent("working"),
                            serverToolUse,
                            codeExecutionToolResult,
                            TextContent.textContent("done")))
                    .build()),
            List.of());

    final var params = converter.toMessageCreateParams(model(null), null, snapshot);

    assertThat(params.messages()).hasSize(2);

    final var assistantMessage = params.messages().get(1);
    assertThat(assistantMessage.role()).isEqualTo(MessageParam.Role.ASSISTANT);

    final var blocks = assistantMessage.content().asBlockParams();
    assertThat(blocks).hasSize(4);

    assertThat(blocks.get(0).text().orElseThrow().text()).isEqualTo("working");

    final var serverToolUseBlock = blocks.get(1).serverToolUse().orElseThrow();
    assertThat(serverToolUseBlock.id()).isEqualTo("srvtoolu_01");
    assertThat(serverToolUseBlock.name().toString()).isEqualTo("code_execution");

    final var codeExecutionToolResultBlock = blocks.get(2).codeExecutionToolResult().orElseThrow();
    assertThat(codeExecutionToolResultBlock.toolUseId()).isEqualTo("srvtoolu_01");

    assertThat(blocks.get(3).text().orElseThrow().text()).isEqualTo("done");
  }

  @Test
  void appendsClientToolCallsAfterProviderContentBlocksRegardlessOfOriginalInterleaving() {
    // Known limitation: assistantParam() emits `content` blocks (including ProviderContent
    // server-tool blocks) before `toolCalls`, so a response that interleaves server- and
    // client-tool blocks doesn't replay in its original order; see #assistantParam.
    final var serverToolUse =
        new ProviderContent(
            "anthropic",
            Map.of(
                "id", "srvtoolu_01",
                "name", "code_execution",
                "type", "server_tool_use",
                "input", Map.of("code", "print(1)")),
            null);

    final var snapshot =
        new ConversationSnapshot(
            List.of(
                AssistantMessage.builder()
                    .content(List.of(serverToolUse))
                    .toolCalls(
                        List.of(
                            ToolCall.builder()
                                .id("toolu_1")
                                .name("get_weather")
                                .arguments(Map.of("city", "Berlin"))
                                .build()))
                    .build()),
            List.of());

    final var params = converter.toMessageCreateParams(model(null), null, snapshot);

    final var blocks = params.messages().get(0).content().asBlockParams();
    assertThat(blocks).hasSize(2);
    assertThat(blocks.get(0).serverToolUse()).isPresent();
    assertThat(blocks.get(1).toolUse().orElseThrow().id()).isEqualTo("toolu_1");
  }

  @Test
  void reEmitsThinkingBlockBeforeToolUseForPureReasoningTurn() {
    // A thinking block re-emitted from ReasoningContent must precede the tool_use block(s)
    // appended from AssistantMessage#toolCalls -- assistantParam() always emits `content` before
    // `toolCalls`, so this holds by construction, but is worth pinning down explicitly since
    // Anthropic requires thinking to lead an assistant turn that also contains tool use.
    final var reasoning =
        new ReasoningContent(
            "anthropic",
            Map.of(
                "type", "thinking",
                "thinking", "Let me think it through",
                "signature", "sig-123"),
            null,
            null);

    final var snapshot =
        new ConversationSnapshot(
            List.of(
                AssistantMessage.builder()
                    .content(List.of(reasoning))
                    .toolCalls(
                        List.of(
                            ToolCall.builder()
                                .id("toolu_1")
                                .name("get_weather")
                                .arguments(Map.of("city", "Berlin"))
                                .build()))
                    .build()),
            List.of());

    final var params = converter.toMessageCreateParams(model(null), null, snapshot);

    final var blocks = params.messages().get(0).content().asBlockParams();
    assertThat(blocks).hasSize(2);
    assertThat(blocks.get(0).isThinking()).isTrue();
    assertThat(blocks.get(0).asThinking().signature()).isEqualTo("sig-123");
    assertThat(blocks.get(1).toolUse().orElseThrow().id()).isEqualTo("toolu_1");
  }

  @Test
  void reEmitsNonEmptyContentForPureReasoningTurnWithNoTextOrToolCall() {
    // An assistant message whose only content is reasoning (no text, no tool call) must still
    // produce a non-empty content array -- Anthropic rejects an assistant message with an empty
    // content array.
    final var reasoning =
        new ReasoningContent(
            "anthropic",
            Map.of(
                "type", "thinking",
                "thinking", "Let me think it through",
                "signature", "sig-123"),
            null,
            null);

    final var snapshot =
        new ConversationSnapshot(
            List.of(AssistantMessage.builder().content(List.of(reasoning)).build()), List.of());

    final var params = converter.toMessageCreateParams(model(null), null, snapshot);

    final var blocks = params.messages().get(0).content().asBlockParams();
    assertThat(blocks).hasSize(1);
    assertThat(blocks.get(0).isThinking()).isTrue();
  }

  // --- Full v1 parameter parity (Task 0 §6.1) -------------------------------------------------

  @Test
  @SuppressWarnings(
      "deprecation") // temperature()/topP()/topK() deprecated in anthropic-java 2.48.0
  void mapsFullV1ParameterParitySet() {
    // v1 Anthropic exposed exactly: endpoint, apiKey, timeout, model, maxTokens, temperature,
    // topP, topK. endpoint/apiKey/timeout are transport-layer (AnthropicChatModelFactory's
    // concern); this asserts the remaining 5 model-parameter fields this converter is responsible
    // for.
    final var parameters = new AnthropicModelParameters(null, null, null, 2048, 0.5, 0.9, 40);
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var params = converter.toMessageCreateParams(model(parameters), null, snapshot);

    assertThat(params.model().asString()).isEqualTo("claude-sonnet-4-6");
    assertThat(params.maxTokens()).isEqualTo(2048L);
    assertThat(params.temperature()).contains(0.5);
    assertThat(params.topP()).contains(0.9);
    assertThat(params.topK()).contains(40L);
  }

  @Test
  @SuppressWarnings(
      "deprecation") // temperature()/topP()/topK() deprecated in anthropic-java 2.48.0
  void usesConfiguredMaxTokensAndModelParams() {
    final var parameters = new AnthropicModelParameters(null, null, null, 2048, 0.5, 0.9, 40);
    final var snapshot = new ConversationSnapshot(List.of(), List.of());
    final var response =
        new AgentTaskResponseConfiguration(new TextResponseFormatConfiguration(true), null);

    final var params = converter.toMessageCreateParams(model(parameters), response, snapshot);

    assertThat(params.maxTokens()).isEqualTo(2048L);
    assertThat(params.temperature()).contains(0.5);
    assertThat(params.topP()).contains(0.9);
    assertThat(params.topK()).contains(40L);
    // TEXT response format (parseJson or not) has no request-side effect.
    assertThat(params.outputConfig()).isEmpty();
  }

  @Test
  void treatsEmptyJsonSchemaAsNoSchema() {
    final var response =
        new AgentTaskResponseConfiguration(
            new JsonResponseFormatConfiguration(Map.of(), null), null);
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var params = converter.toMessageCreateParams(model(null), response, snapshot);

    assertThat(params.outputConfig()).isEmpty();
  }

  @Test
  void configuresStructuredOutputFromJsonSchema() {
    final Map<String, Object> schema =
        Map.of("type", "object", "properties", Map.of("answer", Map.of("type", "string")));
    final var response =
        new AgentTaskResponseConfiguration(
            new JsonResponseFormatConfiguration(schema, "Answer"), null);
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var params = converter.toMessageCreateParams(model(null), response, snapshot);

    assertThat(params.outputConfig()).isPresent();

    final var outputConfigNode = requestBodyAsJson(params).path("output_config");
    assertThat(outputConfigNode.path("format").path("type").asText()).isEqualTo("json_schema");
    assertThat(outputConfigNode.path("format").path("schema").path("type").asText())
        .isEqualTo("object");
    assertThat(
            outputConfigNode
                .path("format")
                .path("schema")
                .path("properties")
                .path("answer")
                .path("type")
                .asText())
        .isEqualTo("string");
    // no schema name is ever put on the wire
    assertThat(outputConfigNode.path("format").has("name")).isFalse();
  }

  @Test
  void defaultsMaxTokensToTheDefaultConstantWhenConfigNull() {
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var params = converter.toMessageCreateParams(model(null), null, snapshot);

    assertThat(params.maxTokens()).isEqualTo(AnthropicModelParameters.DEFAULT_MAX_TOKENS);
    assertThat(params.maxTokens()).isEqualTo(4096L);
  }

  // --- Reasoning: thinking / effort mapping ---------------------------------------------------

  private static AnthropicModelParameters thinkingParams(@Nullable AnthropicThinking thinking) {
    return new AnthropicModelParameters(null, thinking, null, null, null, null, null);
  }

  private static AnthropicModelParameters effortParams(@Nullable AnthropicEffort effort) {
    return new AnthropicModelParameters(effort, null, null, null, null, null, null);
  }

  @Test
  void mapsEnabledThinkingToWireThinkingConfigWithBudgetTokens() {
    final var parameters = thinkingParams(new AnthropicThinking(ThinkingMode.ENABLED, 2048, null));
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var params = converter.toMessageCreateParams(model(parameters), null, snapshot);

    assertThat(params.thinking()).isPresent();
    assertThat(params.thinking().orElseThrow().isEnabled()).isTrue();
    assertThat(params.thinking().orElseThrow().asEnabled().budgetTokens()).isEqualTo(2048L);

    final var thinkingNode = requestBodyAsJson(params).path("thinking");
    assertThat(thinkingNode.path("type").asText()).isEqualTo("enabled");
    assertThat(thinkingNode.path("budget_tokens").asLong()).isEqualTo(2048L);
  }

  @Test
  void mapsAdaptiveThinkingWithSummarizedDisplayToLowercaseWireValue() {
    final var parameters =
        thinkingParams(
            new AnthropicThinking(ThinkingMode.ADAPTIVE, null, ThinkingDisplay.SUMMARIZED));
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var params = converter.toMessageCreateParams(model(parameters), null, snapshot);

    assertThat(params.thinking().orElseThrow().isAdaptive()).isTrue();
    assertThat(params.thinking().orElseThrow().asAdaptive().display())
        .contains(ThinkingConfigAdaptive.Display.SUMMARIZED);

    final var thinkingNode = requestBodyAsJson(params).path("thinking");
    assertThat(thinkingNode.path("type").asText()).isEqualTo("adaptive");
    assertThat(thinkingNode.path("display").asText()).isEqualTo("summarized");
  }

  @Test
  void mapsAdaptiveThinkingWithOmittedDisplayToLowercaseWireValue() {
    final var parameters =
        thinkingParams(new AnthropicThinking(ThinkingMode.ADAPTIVE, null, ThinkingDisplay.OMITTED));
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var params = converter.toMessageCreateParams(model(parameters), null, snapshot);

    final var thinkingNode = requestBodyAsJson(params).path("thinking");
    assertThat(thinkingNode.path("display").asText()).isEqualTo("omitted");
  }

  @Test
  void mapsAdaptiveThinkingWithoutDisplayEmitsNoDisplayField() {
    final var parameters = thinkingParams(new AnthropicThinking(ThinkingMode.ADAPTIVE, null, null));
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var params = converter.toMessageCreateParams(model(parameters), null, snapshot);

    assertThat(params.thinking().orElseThrow().asAdaptive().display()).isEmpty();
    assertThat(requestBodyAsJson(params).path("thinking").has("display")).isFalse();
  }

  @Test
  void mapsDisabledThinkingToWireThinkingConfig() {
    final var parameters = thinkingParams(new AnthropicThinking(ThinkingMode.DISABLED, null, null));
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var params = converter.toMessageCreateParams(model(parameters), null, snapshot);

    assertThat(params.thinking().orElseThrow().isDisabled()).isTrue();
    assertThat(requestBodyAsJson(params).path("thinking").path("type").asText())
        .isEqualTo("disabled");
  }

  @Test
  void nullThinkingModeEmitsNoThinkingParam() {
    // A `thinking` object with a null `mode` (modeler left the dropdown blank) is unset: no
    // thinking param is mapped onto the wire request.
    final var parameters = thinkingParams(new AnthropicThinking(null, null, null));
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var params = converter.toMessageCreateParams(model(parameters), null, snapshot);

    assertThat(params.thinking()).isEmpty();
  }

  @Test
  void modelDefaultThinkingModeEmitsNoThinkingParam() {
    // The "default" dropdown choice binds to ThinkingMode.MODEL_DEFAULT rather than an unset
    // value; applyThinking treats it the same as null.
    final var parameters =
        thinkingParams(new AnthropicThinking(ThinkingMode.MODEL_DEFAULT, null, null));
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var params = converter.toMessageCreateParams(model(parameters), null, snapshot);

    assertThat(params.thinking()).isEmpty();
  }

  @Test
  void budgetTokensOnlyWithNullModeEmitsNoThinkingParam() {
    // {thinking:{budgetTokens:...}} with a null mode must still emit no thinking param (mode null
    // means unset, regardless of any other field being populated).
    final var parameters = thinkingParams(new AnthropicThinking(null, 4096, null));
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var params = converter.toMessageCreateParams(model(parameters), null, snapshot);

    assertThat(params.thinking()).isEmpty();
  }

  @Test
  void enabledThinkingWithoutBudgetTokensFailsFast() {
    // The one surviving structural check from the (now-dropped, matrix-coupled) reasoning
    // validator: ENABLED requires a budget, otherwise the SDK builder itself would silently skip
    // the field or (depending on future SDK versions) throw an opaque error. Fail loud instead.
    final var parameters = thinkingParams(new AnthropicThinking(ThinkingMode.ENABLED, null, null));
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    assertThatThrownBy(() -> converter.toMessageCreateParams(model(parameters), null, snapshot))
        .isInstanceOf(ConnectorException.class);
  }

  @Test
  void modelDefaultEffortEmitsNoOutputConfig() {
    // The "default" dropdown choice binds to AnthropicEffort.MODEL_DEFAULT rather than an unset
    // value (see AnthropicChatModelConfiguration); it must still be treated as "don't send an
    // effort" rather than being mapped onto the wire as the literal string "modelDefault".
    final var parameters = effortParams(AnthropicEffort.MODEL_DEFAULT);
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var params = converter.toMessageCreateParams(model(parameters), null, snapshot);

    assertThat(params.outputConfig()).isEmpty();
  }

  @Test
  void mapsEachEffortLevelToItsLowercaseWireValue() {
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    for (final var entry :
        Map.of(
                AnthropicEffort.LOW, "low",
                AnthropicEffort.MEDIUM, "medium",
                AnthropicEffort.HIGH, "high",
                AnthropicEffort.XHIGH, "xhigh",
                AnthropicEffort.MAX, "max")
            .entrySet()) {
      final var parameters = effortParams(entry.getKey());
      final var params = converter.toMessageCreateParams(model(parameters), null, snapshot);

      assertThat(params.outputConfig()).isPresent();
      assertThat(params.outputConfig().orElseThrow().effort().orElseThrow().asString())
          .isEqualTo(entry.getValue());
      assertThat(requestBodyAsJson(params).path("output_config").path("effort").asText())
          .isEqualTo(entry.getValue());
    }
  }

  @Test
  void effortAndJsonResponseFormatBothLandOnTheSameOutputConfigWithoutClobbering() {
    // Regression guard: MessageCreateParams.Builder#outputConfig(OutputConfig) is a plain
    // setter that replaces the whole field, so effort and the JSON schema format must be combined
    // into a single OutputConfig before being applied, or one would silently drop the other.
    final Map<String, Object> schema =
        Map.of("type", "object", "properties", Map.of("answer", Map.of("type", "string")));
    final var response =
        new AgentTaskResponseConfiguration(
            new JsonResponseFormatConfiguration(schema, "Answer"), null);
    final var parameters = effortParams(AnthropicEffort.HIGH);
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var params = converter.toMessageCreateParams(model(parameters), response, snapshot);

    final var outputConfigNode = requestBodyAsJson(params).path("output_config");
    assertThat(outputConfigNode.path("effort").asText()).isEqualTo("high");
    assertThat(outputConfigNode.path("format").path("type").asText()).isEqualTo("json_schema");
    assertThat(params.outputConfig().orElseThrow().format()).isPresent();
    assertThat(params.outputConfig().orElseThrow().effort()).isPresent();
  }

  // --- Prompt caching ---------------------------------------------------------------------------

  @Test
  void promptCachingEnabledAddsTopLevelEphemeralCacheControl() {
    final var params =
        converter.toMessageCreateParams(
            promptCachingModel(true), null, new ConversationSnapshot(List.of(), List.of()));

    final var cacheControl = requestBodyAsJson(params).path("cache_control");
    assertThat(cacheControl.isMissingNode()).as("cache_control present").isFalse();
    assertThat(cacheControl.path("type").asText()).isEqualTo("ephemeral");
  }

  @Test
  void promptCachingDisabledOrUnsetOmitsCacheControl() {
    for (final Boolean flag : new Boolean[] {null, Boolean.FALSE}) {
      final var params =
          converter.toMessageCreateParams(
              promptCachingModel(flag), null, new ConversationSnapshot(List.of(), List.of()));

      assertThat(requestBodyAsJson(params).path("cache_control").isMissingNode())
          .as("cache_control omitted when flag=%s", flag)
          .isTrue();
    }
  }

  @Test
  void promptCachingReSendsEarlierPrefixByteIdenticallyAcrossTurns() {
    // The point of automatic caching: it caches the whole prefix (system + tools + earlier
    // messages), so a cross-turn cache HIT depends on the converter re-sending that prefix
    // byte-identically and only APPENDING the new turn's messages. This asserts exactly that
    // (assuming an append-only snapshot, i.e. the message window has not yet started evicting).
    final var tools =
        List.of(
            ToolDefinition.builder()
                .name("getWeather")
                .description("desc")
                .inputSchema(Map.of("type", "object"))
                .build());
    final var system =
        SystemMessage.builder().content(List.of(TextContent.textContent("sys"))).build();
    final var turn1Messages =
        List.<Message>of(
            system,
            UserMessage.builder().content(List.of(TextContent.textContent("q1"))).build(),
            AssistantMessage.builder().content(List.of(TextContent.textContent("a1"))).build());
    final List<Message> turn2Messages = new ArrayList<>(turn1Messages);
    turn2Messages.add(
        UserMessage.builder().content(List.of(TextContent.textContent("q2"))).build());

    final var turn1 =
        converter.toMessageCreateParams(
            promptCachingModel(true), null, new ConversationSnapshot(turn1Messages, tools));
    final var turn2 =
        converter.toMessageCreateParams(
            promptCachingModel(true), null, new ConversationSnapshot(turn2Messages, tools));

    final JsonNode body1 = requestBodyAsJson(turn1);
    final JsonNode body2 = requestBodyAsJson(turn2);

    assertThat(body2.path("system")).as("system re-sent unchanged").isEqualTo(body1.path("system"));
    assertThat(body2.path("tools")).as("tools re-sent unchanged").isEqualTo(body1.path("tools"));

    final JsonNode messages1 = body1.path("messages");
    final JsonNode messages2 = body2.path("messages");
    assertThat(messages2.size()).as("turn 2 appends a message").isGreaterThan(messages1.size());
    for (int i = 0; i < messages1.size(); i++) {
      assertThat(messages2.get(i))
          .as("message[%d] re-sent byte-identically", i)
          .isEqualTo(messages1.get(i));
    }
  }

  @Test
  void promptCachingReplaysReasoningContentByteIdenticallyAfterTextExtraction() {
    // ReasoningContent stores the thinking text separately from the (stripped) payload; the
    // converter must merge it back in so the replayed thinking block -- and thus the cached
    // prefix -- is identical across turns, not just structurally equivalent.
    final var reasoning =
        new ReasoningContent(
            "anthropic",
            Map.of("type", "thinking", "signature", "sig-123"),
            "Let me think it through",
            null);
    final var turn1Messages =
        List.<Message>of(AssistantMessage.builder().content(List.of(reasoning)).build());

    final var turn1 =
        converter.toMessageCreateParams(
            promptCachingModel(true), null, new ConversationSnapshot(turn1Messages, List.of()));
    final var turn2 =
        converter.toMessageCreateParams(
            promptCachingModel(true), null, new ConversationSnapshot(turn1Messages, List.of()));

    final JsonNode messages1 = requestBodyAsJson(turn1).path("messages");
    final JsonNode messages2 = requestBodyAsJson(turn2).path("messages");
    assertThat(messages2).as("reasoning message re-sent byte-identically").isEqualTo(messages1);
    assertThat(messages1.at("/0/content/0/thinking").asText()).isEqualTo("Let me think it through");
  }

  // --- Custom backend: headers, query parameters, and request (body) parameters -----------------

  @Test
  void customBackendHeadersAreMergedAsAdditionalHeaders() {
    final var params =
        converter.toMessageCreateParams(
            customModel(Map.of("X-Custom-Header", "custom-value"), null, null),
            null,
            new ConversationSnapshot(List.of(), List.of()));

    assertThat(params._additionalHeaders().values("X-Custom-Header"))
        .containsExactly("custom-value");
  }

  @Test
  void customBackendQueryParametersAreMergedAsAdditionalQueryParameters() {
    final var params =
        converter.toMessageCreateParams(
            customModel(null, Map.of("api-version", "2026-01-01"), null),
            null,
            new ConversationSnapshot(List.of(), List.of()));

    assertThat(params._additionalQueryParams().values("api-version")).containsExactly("2026-01-01");
  }

  @Test
  void customBackendBodyPropertiesAreMergedIntoRequestBody() {
    final var params =
        converter.toMessageCreateParams(
            customModel(Map.of("custom_field", "custom_value")),
            null,
            new ConversationSnapshot(List.of(), List.of()));

    assertThat(requestBodyAsJson(params).path("custom_field").asText()).isEqualTo("custom_value");
  }

  @Test
  void directBackendNeverEmitsAdditionalBodyPropertiesEvenIfNoneConfigured() {
    final var params =
        converter.toMessageCreateParams(
            model(null), null, new ConversationSnapshot(List.of(), List.of()));

    // no additional body properties beyond the standard request fields
    assertThat(requestBodyAsJson(params).has("custom_field")).isFalse();
  }

  @Test
  void customBackendWithNoBodyPropertiesAddsNothing() {
    final var params =
        converter.toMessageCreateParams(
            customModel(null), null, new ConversationSnapshot(List.of(), List.of()));

    assertThat(requestBodyAsJson(params).has("custom_field")).isFalse();
  }

  // --- Anthropic API backend: hidden headers, query parameters, and body properties -------------

  @Test
  void apiBackendHiddenHeadersAreMergedAsAdditionalHeaders() {
    final var params =
        converter.toMessageCreateParams(
            apiModel(Map.of("X-Hidden-Header", "hidden-value"), null, null),
            null,
            new ConversationSnapshot(List.of(), List.of()));

    assertThat(params._additionalHeaders().values("X-Hidden-Header"))
        .containsExactly("hidden-value");
  }

  @Test
  void apiBackendHiddenQueryParametersAreMergedAsAdditionalQueryParameters() {
    final var params =
        converter.toMessageCreateParams(
            apiModel(null, Map.of("api-version", "2026-01-01"), null),
            null,
            new ConversationSnapshot(List.of(), List.of()));

    assertThat(params._additionalQueryParams().values("api-version")).containsExactly("2026-01-01");
  }

  @Test
  void apiBackendHiddenBodyPropertiesAreMergedIntoRequestBody() {
    final var params =
        converter.toMessageCreateParams(
            apiModel(null, null, Map.of("hidden_field", "hidden_value")),
            null,
            new ConversationSnapshot(List.of(), List.of()));

    assertThat(requestBodyAsJson(params).path("hidden_field").asText()).isEqualTo("hidden_value");
  }

  private static Document document(
      String documentId, @Nullable String contentType, String content) {
    return TestDocuments.documentFactory()
        .create(
            DocumentCreationRequest.from(content.getBytes(StandardCharsets.UTF_8))
                .documentId(documentId)
                .contentType(contentType)
                .build());
  }

  @ParameterizedTest
  @MethodSource("documentBlocks")
  void mapsDocumentContentToNativeBlock(Document document, String expectedContent)
      throws Exception {
    final var snapshot =
        new ConversationSnapshot(
            List.of(
                UserMessage.builder()
                    .content(List.of(new DocumentContent(document, null)))
                    .build()),
            List.of());

    final var params = converter.toMessageCreateParams(model(null), null, snapshot);

    JSONAssert.assertEquals(
        expectedContent, requestBodyAsJson(params).at("/messages/0/content").toString(), true);
  }

  static Stream<Arguments> documentBlocks() {
    return Stream.of(
        arguments(
            document("image-png", "image/png", "ABC"),
            """
            [{"type": "image", "source": {"type": "base64", "media_type": "image/png", "data": "QUJD"}}]
            """),
        arguments(
            document("image-png-charset", "image/png; charset=UTF-8", "ABC"),
            """
            [{"type": "image", "source": {"type": "base64", "media_type": "image/png", "data": "QUJD"}}]
            """),
        arguments(
            document("pdf", "application/pdf", "PDFCONTENT"),
            """
            [{"type": "document", "source": {"type": "base64", "media_type": "application/pdf", "data": "UERGQ09OVEVOVA=="}}]
            """),
        arguments(
            document("text", "text/plain", "plain text content"),
            """
            [{"type": "document", "source": {"type": "text", "media_type": "text/plain", "data": "plain text content"}}]
            """));
  }

  @ParameterizedTest
  @MethodSource("documentsWithoutSupportedContentType")
  void rejectsDocumentWithoutSupportedContentType(Document document, String expectedMessage) {
    final var snapshot =
        new ConversationSnapshot(
            List.of(
                UserMessage.builder()
                    .content(List.of(new DocumentContent(document, null)))
                    .build()),
            List.of());

    final var exception =
        catchThrowableOfType(
            ConnectorException.class,
            () -> converter.toMessageCreateParams(model(null), null, snapshot));

    assertThat(exception.getErrorCode()).isEqualTo(ERROR_CODE_FAILED_MODEL_CALL);
    assertThat(exception).hasMessage(expectedMessage);
  }

  static Stream<Arguments> documentsWithoutSupportedContentType() {
    return Stream.of(
        arguments(
            document("zip", "application/zip", "PK"),
            """
            Unsupported content type 'application/zip' for document with reference \
            'CamundaDocumentReferenceImpl[storeId=in-memory, documentId=zip, contentHash=2, \
            metadata=DocumentMetadataImpl{contentType='application/zip', expiresAt=null, size=null, \
            fileName='null', processDefinitionId='null', processInstanceKey=null, customProperties=null}]'\
            """),
        arguments(
            document("untyped", null, "PK"),
            """
            Content type is unset for document with reference \
            'CamundaDocumentReferenceImpl[storeId=in-memory, documentId=untyped, contentHash=2, \
            metadata=DocumentMetadataImpl{contentType='null', expiresAt=null, size=null, \
            fileName='null', processDefinitionId='null', processInstanceKey=null, customProperties=null}]'\
            """));
  }

  @Test
  void mapsObjectContentToJsonTextBlock() throws Exception {
    final var snapshot =
        new ConversationSnapshot(
            List.of(
                UserMessage.builder()
                    .content(List.of(new ObjectContent(Map.of("key", "value"), null)))
                    .build()),
            List.of());

    final var params = converter.toMessageCreateParams(model(null), null, snapshot);

    JSONAssert.assertEquals(
        """
        [{"type": "text", "text": "{\\"key\\":\\"value\\"}"}]
        """,
        requestBodyAsJson(params).at("/messages/0/content").toString(),
        true);
  }

  @ParameterizedTest
  @MethodSource("anthropicReasoningBlocks")
  void replaysAnthropicReasoningContentAsNativeBlock(
      ReasoningContent reasoning, String expectedContent) throws Exception {
    final var snapshot =
        new ConversationSnapshot(
            List.of(AssistantMessage.builder().content(List.of(reasoning)).build()), List.of());

    final var params = converter.toMessageCreateParams(model(null), null, snapshot);

    JSONAssert.assertEquals(
        expectedContent, requestBodyAsJson(params).at("/messages/0/content").toString(), true);
  }

  static Stream<Arguments> anthropicReasoningBlocks() {
    return Stream.of(
        arguments(
            new ReasoningContent(
                "anthropic",
                Map.of("type", "thinking", "signature", "sig-123"),
                "Let me think it through",
                null),
            """
            [{"type": "thinking", "thinking": "Let me think it through", "signature": "sig-123"}]
            """),
        arguments(
            new ReasoningContent(
                "anthropic",
                Map.of(
                    "type",
                    "thinking",
                    "thinking",
                    "Let me think it through",
                    "signature",
                    "sig-123"),
                null,
                null),
            """
            [{"type": "thinking", "thinking": "Let me think it through", "signature": "sig-123"}]
            """),
        arguments(
            new ReasoningContent(
                "anthropic",
                Map.of("type", "redacted_thinking", "data", "encrypted-blob"),
                null,
                null),
            """
            [{"type": "redacted_thinking", "data": "encrypted-blob"}]
            """));
  }

  @ParameterizedTest
  @MethodSource("contentOfAnotherProvider")
  void dropsContentOfAnotherProvider(Content content) throws Exception {
    final var snapshot =
        new ConversationSnapshot(
            List.of(AssistantMessage.builder().content(List.of(content)).build()), List.of());

    final var params = converter.toMessageCreateParams(model(null), null, snapshot);

    JSONAssert.assertEquals(
        "[]", requestBodyAsJson(params).at("/messages/0/content").toString(), true);
  }

  static Stream<Arguments> contentOfAnotherProvider() {
    return Stream.of(
        arguments(
            new ReasoningContent("openai", Map.of("type", "reasoning", "id", "rs_1"), null, null)),
        arguments(
            new ProviderContent("openai", Map.of("type", "web_search_call", "id", "ws_1"), null)));
  }

  @ParameterizedTest
  @MethodSource("toolResultTextBlocks")
  void mapsToolResultContentToTextBlock(Content content, String expectedContent) throws Exception {
    final var snapshot =
        new ConversationSnapshot(
            List.of(
                ToolCallResultMessage.builder()
                    .results(
                        List.of(
                            ToolCallResultContent.builder()
                                .id("toolu_1")
                                .name("get_weather")
                                .content(List.of(content))
                                .build()))
                    .build()),
            List.of());

    final var params = converter.toMessageCreateParams(model(null), null, snapshot);

    JSONAssert.assertEquals(
        expectedContent,
        requestBodyAsJson(params).at("/messages/0/content/0/content").toString(),
        true);
  }

  static Stream<Arguments> toolResultTextBlocks() {
    return Stream.of(
        arguments(
            new DocumentContent(document("tool-result-image", "image/jpeg", "ABC"), null),
            """
            [{"type": "text", "text": "{\\"storeId\\":\\"in-memory\\",\\"documentId\\":\\"tool-result-image\\",\\"contentHash\\":\\"3\\",\\"metadata\\":{\\"contentType\\":\\"image/jpeg\\"},\\"camunda.document.type\\":\\"camunda\\"}"}]
            """),
        arguments(
            new ObjectContent(Map.of("a", 1), null),
            """
            [{"type": "text", "text": "{\\"a\\":1}"}]
            """),
        arguments(
            new ReasoningContent("anthropic", Map.of("thinking", "some reasoning"), null, null),
            """
            [{"type": "text", "text": "{\\"type\\":\\"reasoning\\",\\"provider\\":\\"anthropic\\",\\"payload\\":{\\"thinking\\":\\"some reasoning\\"}}"}]
            """));
  }
}
