/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic;

import static io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.ANTHROPIC_ID;

import com.anthropic.core.JsonObject;
import com.anthropic.core.JsonString;
import com.anthropic.core.JsonValue;
import com.anthropic.core.ObjectMappers;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.ThinkingBlock;
import com.anthropic.models.messages.ToolUseBlock;
import com.anthropic.models.messages.Usage;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatModelRejectedException.PartialResult;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatResult;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ContentFilteredException;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ContextWindowExceededException;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.ToolCallArguments;
import io.camunda.connector.agenticai.aiagent.model.AgentMetrics;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;
import io.camunda.connector.agenticai.aiagent.model.message.StopReason.UnknownStopReason;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.ProviderContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ReasoningContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.util.AssistantMessageMetadata;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.util.StringUtils;

/**
 * Maps an accumulated Anthropic SDK {@link Message} response to the domain {@link
 * AssistantMessage}, its {@link AgentMetrics}, and a {@link ChatResult}: {@code text} blocks become
 * {@link TextContent}, {@code tool_use} blocks become {@link ToolCall}s, {@code thinking}/{@code
 * redacted_thinking} blocks become {@link ReasoningContent}, and any other block type is captured
 * losslessly as {@link ProviderContent}.
 *
 * <p>A {@code pause_turn} stop reason surfaces as a {@link ChatResult.Continuation}; {@code
 * model_context_window_exceeded} and {@code refusal} throw {@link
 * ContextWindowExceededException}/{@link ContentFilteredException} instead of returning a result,
 * carrying the assistant message and metrics already built for the turn as a {@link PartialResult}.
 * Every other stop reason surfaces as a {@link ChatResult.Completed}.
 */
public class AnthropicMessageResponseConverter {

  private final ObjectMapper objectMapper;

  public AnthropicMessageResponseConverter(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  public ChatResult toResult(Message message, Duration executionTime) {
    final AssistantMessage assistantMessage = toAssistantMessage(message);
    final AgentMetrics metrics =
        toMetrics(message, assistantMessage.toolCalls().size(), executionTime);

    if (assistantMessage.stopReason() instanceof UnknownStopReason unknown
        && StopReason.MODEL_CONTEXT_WINDOW_EXCEEDED.asString().equals(unknown.value())) {
      throw new ContextWindowExceededException(
          "Model's context window was exceeded before it could finish generating a response.",
          new PartialResult(assistantMessage, metrics));
    }
    if (assistantMessage.stopReason() instanceof UnknownStopReason unknown
        && StopReason.REFUSAL.asString().equals(unknown.value())) {
      throw new ContentFilteredException(
          "Model response was blocked by provider content filtering.",
          new PartialResult(assistantMessage, metrics));
    }

    return isPaused(message)
        ? new ChatResult.Continuation(assistantMessage, metrics)
        : new ChatResult.Completed(assistantMessage, metrics);
  }

  private boolean isPaused(Message message) {
    return message.stopReason().map(sr -> sr.equals(StopReason.PAUSE_TURN)).orElse(false);
  }

  AssistantMessage toAssistantMessage(Message message) {
    final List<Content> content = new ArrayList<>();
    final List<ToolCall> toolCalls = new ArrayList<>();

    for (final ContentBlock block : message.content()) {
      if (block.isToolUse()) {
        toolCalls.add(toToolCall(block.toolUse().orElseThrow()));
      } else {
        final Content converted = toContent(block);
        if (converted != null) {
          content.add(converted);
        }
      }
    }

    final Map<String, Object> anthropicMetadata =
        message
            .stopReason()
            .<Map<String, Object>>map(
                sr -> Map.of(ANTHROPIC_ID, Map.of("stopReason", sr.asString())))
            .orElse(Map.of());

    return AssistantMessage.builder()
        .content(content)
        .toolCalls(toolCalls)
        .messageId(message.id())
        .modelId(message.model().asString())
        .stopReason(mapStopReason(message.stopReason().orElse(null)))
        .metadata(AssistantMessageMetadata.withDefaults(anthropicMetadata))
        .build();
  }

  private @Nullable Content toContent(ContentBlock block) {
    if (block.isText()) {
      // Blank text carries no information; skip it instead of failing TextContent.
      final String text = block.text().orElseThrow().text();
      return StringUtils.hasText(text) ? TextContent.textContent(text) : null;
    } else if (block.isThinking()) {
      return toReasoningContent(block);
    } else if (block.isRedactedThinking()) {
      // Redacted thinking blocks carry no readable text (the `data` field is encrypted), so
      // there is nothing to lift out of the payload.
      return new ReasoningContent(ANTHROPIC_ID, rawBlock(block), null, null);
    } else {
      // Fallback for any Anthropic content block type not explicitly handled above: preserve
      // it losslessly, in original order, as ProviderContent
      return new ProviderContent(ANTHROPIC_ID, rawBlock(block), null);
    }
  }

  private ReasoningContent toReasoningContent(ContentBlock block) {
    // Raw block preserved verbatim (minus the lifted-out text) so it replays byte-identical on
    // the request side; see AnthropicContentConverter, which merges the text back in
    final Map<String, Object> raw = new LinkedHashMap<>(rawBlock(block));
    final String text =
        block.thinking().map(ThinkingBlock::thinking).filter(StringUtils::hasText).orElse(null);
    if (text == null) {
      return new ReasoningContent(ANTHROPIC_ID, raw, null, null);
    }
    raw.remove("thinking");
    return new ReasoningContent(ANTHROPIC_ID, raw, text, null);
  }

  /**
   * A tool-use input that is a JSON string, which {@link AnthropicMessageStreamAssembler} keeps for
   * text that {@link ToolCallArguments#read} rejects, gives a call that {@link
   * ToolCall#withUnparsedArguments} marks.
   */
  private ToolCall toToolCall(ToolUseBlock toolUse) {
    if (toolUse._input() instanceof JsonString text) {
      return ToolCallArguments.toolCall(
          objectMapper, ANTHROPIC_ID, toolUse.id(), toolUse.name(), text.value());
    }
    return new ToolCall(toolUse.id(), toolUse.name(), toolUseArguments(toolUse));
  }

  private Map<String, Object> rawBlock(ContentBlock block) {
    return ObjectMappers.jsonMapper()
        .convertValue(block, new TypeReference<Map<String, Object>>() {});
  }

  private Map<String, Object> toolUseArguments(ToolUseBlock toolUse) {
    // A no-argument tool call finalizes as JsonMissing (not an empty object), which throws if
    // serialized; treat a missing or non-object input as an empty argument map
    final JsonValue input = toolUse._input();
    if (!(input instanceof JsonObject)) {
      return Map.of();
    }

    final Map<String, Object> arguments =
        objectMapper.convertValue(input, new TypeReference<Map<String, Object>>() {});
    return arguments != null ? arguments : Map.of();
  }

  private AgentMetrics toMetrics(Message message, int toolCalls, Duration executionTime) {
    final Usage usage = message.usage();
    final var tokenUsage =
        AgentMetrics.TokenUsage.builder()
            .inputTokenCount((int) usage.inputTokens())
            .outputTokenCount((int) usage.outputTokens())
            .cacheReadTokenCount(usage.cacheReadInputTokens().map(Long::intValue).orElse(0))
            .cacheCreationTokenCount(usage.cacheCreationInputTokens().map(Long::intValue).orElse(0))
            .reasoningTokenCount(
                usage.outputTokensDetails().map(d -> (int) d.thinkingTokens()).orElse(0))
            .build();

    return AgentMetrics.builder()
        .modelCalls(1)
        .toolCalls(toolCalls)
        .tokenUsage(tokenUsage)
        .executionTime(executionTime)
        .build();
  }

  private io.camunda.connector.agenticai.aiagent.model.message.@Nullable StopReason mapStopReason(
      @Nullable StopReason stopReason) {
    if (stopReason == null) {
      return null;
    }

    return switch (stopReason.value()) {
      case END_TURN, STOP_SEQUENCE ->
          io.camunda.connector.agenticai.aiagent.model.message.StopReason.STOP;
      case MAX_TOKENS -> io.camunda.connector.agenticai.aiagent.model.message.StopReason.LENGTH;
      case TOOL_USE -> io.camunda.connector.agenticai.aiagent.model.message.StopReason.TOOL_USE;
      // MODEL_CONTEXT_WINDOW_EXCEEDED and REFUSAL never reach a returned ChatResult - toResult()
      // throws before returning for both, using this same mapping's UnknownStopReason fallback
      // only as the raw value stashed on the exception's partial AssistantMessage.
      default ->
          new io.camunda.connector.agenticai.aiagent.model.message.StopReason.UnknownStopReason(
              stopReason.asString());
    };
  }
}
