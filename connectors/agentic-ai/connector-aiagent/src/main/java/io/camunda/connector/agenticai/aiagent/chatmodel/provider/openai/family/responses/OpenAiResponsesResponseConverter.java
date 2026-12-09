/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.responses;

import static io.camunda.connector.agenticai.aiagent.agent.AgentErrorCodes.ERROR_CODE_FAILED_MODEL_CALL;
import static io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration.OPENAI_ID;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openai.core.ObjectMappers;
import com.openai.models.ResponsesModel;
import com.openai.models.responses.Response;
import com.openai.models.responses.ResponseFunctionToolCall;
import com.openai.models.responses.ResponseOutputItem;
import com.openai.models.responses.ResponseOutputMessage;
import com.openai.models.responses.ResponseOutputRefusal;
import com.openai.models.responses.ResponseOutputText;
import com.openai.models.responses.ResponseReasoningItem;
import com.openai.models.responses.ResponseStatus;
import com.openai.models.responses.ResponseUsage;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatModelRejectedException.PartialResult;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatResult;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ContentFilteredException;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.OpenAiToolCallArguments;
import io.camunda.connector.agenticai.aiagent.model.AgentMetrics;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;
import io.camunda.connector.agenticai.aiagent.model.message.StopReason;
import io.camunda.connector.agenticai.aiagent.model.message.StopReason.UnknownStopReason;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.ProviderContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ReasoningContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.util.AssistantMessageMetadata;
import io.camunda.connector.api.error.ConnectorException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.util.StringUtils;

/**
 * Maps an accumulated OpenAI Responses API SDK {@link Response} to the domain {@link
 * AssistantMessage}, its {@link AgentMetrics}, and a {@link ChatResult}: {@code output_text} parts
 * become {@link TextContent}, {@code function_call} items become {@link ToolCall}s, {@code
 * reasoning} items become {@link ReasoningContent}, and any other output item is captured
 * losslessly as {@link ProviderContent}.
 *
 * <p>A {@code failed} response status (see {@link #checkForFailure}) throws a plain {@link
 * ConnectorException} before any assistant message is built. A {@code content_filter} incomplete
 * reason or a refusal (see {@link #hasRefusal}) throws {@link ContentFilteredException} instead,
 * carrying the assistant message and metrics already built for the turn as a {@link PartialResult}.
 * Every other case surfaces as a {@link ChatResult.Completed}.
 */
public class OpenAiResponsesResponseConverter {

  private static final String METADATA_RESPONSE_ID = "responseId";
  private static final String METADATA_STOP_REASON = "stopReason";

  /** Phase of the answer text; only stamped for phased output, so unphased history stays as is. */
  static final String METADATA_PHASE = "phase";

  private final ObjectMapper objectMapper;

  public OpenAiResponsesResponseConverter(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  public ChatResult toResult(Response response, Duration executionTime) {
    checkForFailure(response);
    final AssistantMessage assistantMessage = toAssistantMessage(response);
    final AgentMetrics metrics =
        toMetrics(response, assistantMessage.toolCalls().size(), executionTime);

    if (hasRefusal(response)
        || (assistantMessage.stopReason() instanceof UnknownStopReason unknown
            && Response.IncompleteDetails.Reason.CONTENT_FILTER
                .asString()
                .equals(unknown.value()))) {
      throw new ContentFilteredException(
          "Model response was blocked by provider content filtering.",
          new PartialResult(assistantMessage, metrics));
    }

    return new ChatResult.Completed(assistantMessage, metrics);
  }

  /**
   * A refusal carries no {@code incomplete_details}/{@code status} signal of its own -- the
   * response is a normal {@code completed} turn, just one where the model's answer is a declination
   * instead of the requested content. Treated the same as {@code content_filter} here for a uniform
   * "blocked" outcome across both mechanisms.
   */
  private boolean hasRefusal(Response response) {
    final boolean hasFinalAnswerMessage = hasFinalAnswerMessage(response);
    return responseMessages(response)
        .filter(message -> isAnswerMessage(message, hasFinalAnswerMessage))
        .flatMap(message -> message.contentOrThrow().stream())
        .flatMap(content -> content.refusal().stream())
        .map(ResponseOutputRefusal::refusalOrThrow)
        .anyMatch(StringUtils::hasText);
  }

  /**
   * A {@code response.failed} terminal event carries this same {@link Response} shape, with {@code
   * status: failed} and {@code error} populated instead of a normal completion; it typically has
   * neither {@code incomplete_details} nor tool calls, so without this check {@link #mapStopReason}
   * would fall through to a plain {@link StopReason#STOP} and this converter would report a
   * successful {@link ChatResult.Completed} for a failed call.
   */
  private void checkForFailure(Response response) {
    if (response.status().filter(ResponseStatus.FAILED::equals).isEmpty()) {
      return;
    }
    final String detail =
        response
            .error()
            .map(
                error -> "%s: %s".formatted(error.codeOrThrow().asString(), error.messageOrThrow()))
            .orElse("no error detail provided by OpenAI");
    throw new ConnectorException(
        ERROR_CODE_FAILED_MODEL_CALL, "OpenAI response failed: %s".formatted(detail));
  }

  private AssistantMessage toAssistantMessage(Response response) {
    final List<Content> content = new ArrayList<>();
    final List<ToolCall> toolCalls = new ArrayList<>();
    @Nullable String assistantMessageId = null;

    for (final ResponseOutputItem item : response.outputOrThrow()) {
      if (item.message().isPresent()) {
        final ResponseOutputMessage message = item.message().get();
        if (isCommentary(message)) {
          // Intermediate commentary has no place in the domain model, and must not be parsed as the
          // response text. It is preserved as ProviderContent so it replays verbatim, phase
          // included.
          content.add(commentaryContent(message, item));
          continue;
        }
        // The first message item's own id, not response.id() (the envelope this turn came from).
        // The API gives no guarantee of at most one message item per response (its own docs warn
        // against assuming the first output item is the message).
        if (assistantMessageId == null) {
          assistantMessageId = message.idOrThrow();
        }
        appendMessageContent(message, content);
      } else if (item.functionCall().isPresent()) {
        toolCalls.add(toToolCall(item.functionCall().get()));
      } else if (item.reasoning().isPresent()) {
        content.add(toReasoningContent(item));
      } else {
        // Any other output item kind (server-tool calls, or one not recognized by this SDK
        // version) has no provider-neutral representation. Preserve it losslessly and in
        // original order as ProviderContent rather than silently dropping it; it is never a
        // client tool call (the caller is never expected to act on it), so it is kept out of
        // toolCalls.
        content.add(ProviderContent.providerContent(OPENAI_ID, toRawMap(item)));
      }
    }

    return AssistantMessage.builder()
        .content(content)
        .toolCalls(toolCalls)
        .messageId(assistantMessageId)
        .modelId(modelId(response.modelOrThrow()))
        .stopReason(mapStopReason(response, !toolCalls.isEmpty()))
        .metadata(AssistantMessageMetadata.withDefaults(openAiMetadata(response)))
        .build();
  }

  private ProviderContent commentaryContent(
      ResponseOutputMessage message, ResponseOutputItem item) {
    final String text =
        message.contentOrThrow().stream()
            .flatMap(messageContent -> messageContent.outputText().stream())
            .map(ResponseOutputText::textOrThrow)
            .filter(StringUtils::hasText)
            .collect(Collectors.joining("\n"));
    return new ProviderContent(
        OPENAI_ID, toRawMap(item), StringUtils.hasText(text) ? text : null, null);
  }

  private Stream<ResponseOutputMessage> responseMessages(Response response) {
    return response.outputOrThrow().stream().flatMap(item -> item.message().stream());
  }

  private boolean hasFinalAnswerMessage(Response response) {
    return responseMessages(response).anyMatch(this::isFinalAnswer);
  }

  private boolean isFinalAnswer(ResponseOutputMessage message) {
    return message.phase().filter(ResponseOutputMessage.Phase.FINAL_ANSWER::equals).isPresent();
  }

  private boolean isCommentary(ResponseOutputMessage message) {
    return message.phase().filter(ResponseOutputMessage.Phase.COMMENTARY::equals).isPresent();
  }

  /**
   * Final-answer messages, or -- when the response has none -- every message that is not
   * commentary.
   */
  private boolean isAnswerMessage(ResponseOutputMessage message, boolean hasFinalAnswerMessage) {
    return hasFinalAnswerMessage ? isFinalAnswer(message) : !isCommentary(message);
  }

  private void appendMessageContent(ResponseOutputMessage message, List<Content> content) {
    for (final ResponseOutputMessage.Content messageContent : message.contentOrThrow()) {
      // Blank text/refusal carries no information; skip it instead of failing TextContent.
      messageContent
          .outputText()
          .map(ResponseOutputText::textOrThrow)
          .filter(StringUtils::hasText)
          .ifPresent(text -> content.add(TextContent.textContent(text)));
      // A refusal has no dedicated domain content type; kept as TextContent so it survives into
      // ContentFilteredException's partial result instead of being dropped (see hasRefusal).
      messageContent
          .refusal()
          .map(ResponseOutputRefusal::refusalOrThrow)
          .filter(StringUtils::hasText)
          .ifPresent(refusal -> content.add(TextContent.textContent(refusal)));
    }
  }

  private ToolCall toToolCall(ResponseFunctionToolCall functionCall) {
    return ToolCall.builder()
        .id(functionCall.callIdOrThrow())
        .name(functionCall.nameOrThrow())
        .arguments(OpenAiToolCallArguments.parse(objectMapper, functionCall.argumentsOrThrow()))
        .build();
  }

  /**
   * Stamped under the {@code openai} provider-id key in {@link AssistantMessage#metadata()}. {@code
   * responseId} is the envelope {@code response.id()}, distinct from {@link
   * AssistantMessage#messageId()} (the {@code msg_*} output item id). {@code stopReason} is the raw
   * vendor stop-reason string, independent of how it normalizes to the domain {@link StopReason}:
   * an {@code incomplete_details.reason} is the most specific raw signal when present (truncation /
   * content filtering); otherwise the response's top-level {@code status} (e.g. {@code completed})
   * is used as a fallback.
   */
  private Map<String, Object> openAiMetadata(Response response) {
    final Map<String, Object> metadata = new LinkedHashMap<>();
    metadata.put(METADATA_RESPONSE_ID, response.idOrThrow());
    if (hasFinalAnswerMessage(response)) {
      metadata.put(METADATA_PHASE, ResponseOutputMessage.Phase.FINAL_ANSWER.asString());
    }
    response
        .incompleteDetails()
        .flatMap(Response.IncompleteDetails::reason)
        .map(Response.IncompleteDetails.Reason::asString)
        .or(() -> response.status().map(ResponseStatus::asString))
        .ifPresent(sr -> metadata.put(METADATA_STOP_REASON, sr));
    return Map.of(OPENAI_ID, Map.copyOf(metadata));
  }

  /**
   * Maps the Responses API's response shape to the domain {@link StopReason}: an {@code
   * incomplete_details.reason} of {@code max_output_tokens} maps to {@link StopReason#LENGTH}
   * (returned as a normal completion rather than raised as an error -- the caller decides
   * whether/how to react to a truncated turn). Otherwise, a response containing one or more {@code
   * function_call} items maps to {@link StopReason#TOOL_USE}, and a normal completion maps to
   * {@link StopReason#STOP}. {@code content_filter} never reaches this mapping -- {@link #toResult}
   * throws before calling it.
   */
  private StopReason mapStopReason(Response response, boolean hasToolCalls) {
    final var incompleteReason =
        response.incompleteDetails().flatMap(Response.IncompleteDetails::reason);
    if (incompleteReason.isPresent()) {
      final var reason = incompleteReason.get();
      return switch (reason.value()) {
        case MAX_OUTPUT_TOKENS -> StopReason.LENGTH;
        default -> new StopReason.UnknownStopReason(reason.asString());
      };
    }

    return hasToolCalls ? StopReason.TOOL_USE : StopReason.STOP;
  }

  /**
   * {@link ResponsesModel} is a three-way union (a bare string, a {@code ChatModel} enum member, or
   * a Responses-only enum member) purely as a typed-SDK convenience for known model names -- on the
   * wire {@code model} is always a plain string, so {@link ResponsesModel#_json()} (populated
   * regardless of which variant matched) sidesteps resolving the variant entirely.
   */
  private String modelId(ResponsesModel model) {
    return model._json().map(json -> json.convert(String.class)).orElseGet(model::toString);
  }

  /**
   * Builds the {@link ReasoningContent} for a reasoning output item. The human-readable summary
   * text is always lifted out of {@code summary} into {@link ReasoningContent#text()}. Whether
   * {@code summary} is also stripped from {@code payload} depends on {@link
   * #canReconstructSummaryFromText}: when it holds, {@code text()} is the sole copy and {@link
   * OpenAiResponsesRequestConverter#mergeReasoningText} rebuilds {@code summary} from it before
   * replay; otherwise {@code summary} is left untouched in {@code payload} -- deliberately
   * duplicated with {@code text()} -- since reconstructing it from a single joined string would be
   * lossy (multiple entries, or an entry carrying fields this domain model doesn't model).
   */
  private ReasoningContent toReasoningContent(ResponseOutputItem item) {
    final Map<String, Object> raw = new LinkedHashMap<>(toRawMap(item));
    final Optional<ResponseReasoningItem> reasoning = item.reasoning();
    final String text = reasoning.map(this::summaryText).orElse(null);
    if (text == null) {
      return ReasoningContent.reasoningContent(OPENAI_ID, raw);
    }
    if (reasoning.filter(this::canReconstructSummaryFromText).isPresent()) {
      raw.remove("summary");
    }
    return new ReasoningContent(OPENAI_ID, raw, text, Map.of());
  }

  private @Nullable String summaryText(ResponseReasoningItem reasoning) {
    final String joined =
        reasoning.summaryOrThrow().stream()
            .map(ResponseReasoningItem.Summary::textOrThrow)
            .collect(Collectors.joining("\n"));
    return StringUtils.hasText(joined) ? joined : null;
  }

  /**
   * Holds only when {@code summary} can be reconstructed byte-identical from {@link #summaryText}'s
   * joined string alone: exactly one entry, with no additional/unknown fields on it. This is safe
   * to check conservatively: {@code summary} plays no role in verifying reasoning continuity (only
   * {@code encrypted_content}/{@code id} do), so leaving it un-stripped costs nothing but the
   * deduplication.
   */
  @SuppressWarnings("deprecation") // _allProperties() also holds the declared fields
  private boolean canReconstructSummaryFromText(ResponseReasoningItem reasoning) {
    final List<ResponseReasoningItem.Summary> summary = reasoning.summaryOrThrow();
    return summary.size() == 1 && summary.get(0)._additionalProperties().isEmpty();
  }

  /**
   * Uses the SDK's own {@link ObjectMappers#jsonMapper()} rather than the injected app {@link
   * ObjectMapper}: only it knows how to serialize the raw item's {@code JsonValue}/{@code
   * JsonField} internals faithfully (e.g. omitting genuinely-absent optional fields instead of
   * materializing them as explicit {@code null}, and not leaking the Kotlin-generated {@code
   * isValid()} property as a spurious {@code valid} key).
   */
  private Map<String, Object> toRawMap(ResponseOutputItem item) {
    return ObjectMappers.jsonMapper()
        .convertValue(item, new TypeReference<Map<String, Object>>() {});
  }

  private AgentMetrics toMetrics(Response response, int toolCalls, Duration executionTime) {
    final AgentMetrics.TokenUsage tokenUsage =
        response.usage().map(this::toTokenUsage).orElseGet(AgentMetrics.TokenUsage::empty);

    return AgentMetrics.builder()
        .modelCalls(1)
        .toolCalls(toolCalls)
        .tokenUsage(tokenUsage)
        .executionTime(executionTime)
        .build();
  }

  private AgentMetrics.TokenUsage toTokenUsage(ResponseUsage usage) {
    final long cachedTokens = usage.inputTokensDetailsOrThrow().cachedTokensOrThrow();
    // The typed getter throws when cache_write_tokens is absent (only some models send it).
    final long cacheWriteTokens =
        usage.inputTokensDetailsOrThrow()._cacheWriteTokens().asKnown().orElse(0L);

    return AgentMetrics.TokenUsage.builder()
        .inputTokenCount(
            (int) Math.max(0, usage.inputTokensOrThrow() - cachedTokens - cacheWriteTokens))
        .outputTokenCount((int) usage.outputTokensOrThrow())
        .cacheReadTokenCount((int) cachedTokens)
        .cacheCreationTokenCount((int) cacheWriteTokens)
        .reasoningTokenCount((int) usage.outputTokensDetailsOrThrow().reasoningTokensOrThrow())
        .build();
  }
}
