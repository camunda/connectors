/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agentinstance;

import static java.util.Objects.requireNonNullElse;

import io.camunda.client.api.command.AgentInstanceDocumentEntry;
import io.camunda.client.api.command.AgentInstanceDocumentHandle;
import io.camunda.client.api.command.AgentInstanceHistoryContent;
import io.camunda.client.api.command.AgentInstanceHistoryMetrics;
import io.camunda.client.api.command.AgentInstanceHistoryToolCall;
import io.camunda.client.api.search.enums.AgentInstanceDocumentDelivery;
import io.camunda.client.api.search.enums.AgentInstanceHistoryRole;
import io.camunda.client.impl.response.DocumentReferenceResponseImpl;
import io.camunda.client.protocol.rest.DocumentMetadataResponse;
import io.camunda.client.protocol.rest.DocumentReference;
import io.camunda.client.protocol.rest.DocumentReference.CamundaDocumentTypeEnum;
import io.camunda.connector.agenticai.aiagent.model.AgentMetrics;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ProviderContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ReasoningContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistry;
import io.camunda.connector.api.document.DocumentMetadata;
import io.camunda.connector.api.document.DocumentReference.CamundaDocumentReference;
import io.camunda.connector.api.document.DocumentReference.ExternalDocumentReference;
import io.camunda.connector.document.jackson.DocumentReferenceModel.ExternalDocumentReferenceModel;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;

/**
 * Maps agentic-ai conversation messages ({@link Message}/{@link AssistantMessage}) into the Camunda
 * client agent-instance history item components ({@code AgentInstanceHistory*}). Pure
 * transformation logic: no API calls, retries or logging.
 */
public class AgentInstanceHistoryMapper {

  private final GatewayToolHandlerRegistry gatewayToolHandlers;

  public AgentInstanceHistoryMapper(GatewayToolHandlerRegistry gatewayToolHandlers) {
    this.gatewayToolHandlers = gatewayToolHandlers;
  }

  /**
   * A single history item to be created for an input message. A {@link UserMessage} maps to one
   * item; a {@link ToolCallResultMessage} maps to one item <em>per</em> tool call result, each
   * carrying a single-entry {@code toolCalls} list correlating it to the originating tool call.
   */
  public record InputHistoryItem(
      AgentInstanceHistoryRole role,
      List<AgentInstanceHistoryContent> content,
      @Nullable List<AgentInstanceHistoryToolCall> toolCalls,
      OffsetDateTime producedAt,
      String historyItemId) {}

  /**
   * Maps the history view of a conversation message to the agent instance input history items it
   * produces, block by block.
   *
   * @param turnIngestionTimestamp the timestamp for non-tool-result items (e.g. a {@link
   *     UserMessage}). Tool-call results use their own resolved {@link
   *     ToolCallResult#completedAt()} instead (see ADR 008).
   * @param historyView the history view of the message, with the content the history shows
   * @param argumentDocuments the argument documents of the tool calls of the previous turn by tool
   *     call id; a result is reported with the argument documents of the call it answers
   * @param toolCallsById the tool calls of the previous turn by id; a result of a local tool call
   *     is reported without a BPMN element
   * @throws IllegalArgumentException for a {@code historyView} or a tool call result that this
   *     mapper cannot map, for example a {@code historyView} that is neither a {@link UserMessage}
   *     nor a {@link ToolCallResultMessage}, or a tool call result without {@code completedAt}
   */
  public List<InputHistoryItem> inputHistoryItems(
      Message historyView,
      Map<String, ToolCall> toolCallsById,
      Map<String, List<ToolCallArgumentDocument>> argumentDocuments,
      OffsetDateTime turnIngestionTimestamp) {
    return switch (historyView) {
      case UserMessage userMessage ->
          List.of(
              new InputHistoryItem(
                  AgentInstanceHistoryRole.USER,
                  contentBlocks(userMessage.content()),
                  null,
                  turnIngestionTimestamp,
                  AgentInstanceHistoryItemIds.forMessage(userMessage)));
      case ToolCallResultMessage toolCallResultMessage ->
          toolCallResultMessage.results().stream()
              .map(result -> toolResultHistoryItem(result, toolCallsById, argumentDocuments))
              .toList();
      default ->
          throw new IllegalArgumentException(
              "Unsupported input message type for history item: "
                  + historyView.getClass().getSimpleName());
    };
  }

  private InputHistoryItem toolResultHistoryItem(
      ToolCallResultContent result,
      Map<String, ToolCall> toolCallsById,
      Map<String, List<ToolCallArgumentDocument>> argumentDocuments) {
    // tool-call result id/name are nullable on the model (and partial/malformed results may omit
    // them); default to empty strings, which the client model accepts
    return new InputHistoryItem(
        AgentInstanceHistoryRole.TOOL_RESULT,
        contentBlocks(result.content()),
        List.of(
            toolCallEntry(
                new AgentInstanceHistoryToolCall()
                    .toolCallId(StringUtils.defaultString(result.id()))
                    .toolName(StringUtils.defaultString(result.name()))
                    .elementId(
                        elementIdFor(
                            result.elementId(),
                            result.name(),
                            result.id() == null ? null : toolCallsById.get(result.id())))
                    .arguments(argumentsForResult(result, toolCallsById)),
                argumentDocuments.getOrDefault(StringUtils.defaultString(result.id()), List.of()))),
        requireCompletedAt(result),
        AgentInstanceHistoryItemIds.forToolCallResult(result));
  }

  /**
   * Every tool call result MUST have a resolved {@code completedAt} (ADR 008): a missing value is
   * an invariant violation, not a case to silently default.
   */
  private OffsetDateTime requireCompletedAt(ToolCallResultContent result) {
    final var completedAt = result.completedAt();
    if (completedAt == null) {
      throw new IllegalArgumentException(
          "Tool call result with id '%s' has no completedAt"
              .formatted(StringUtils.defaultString(result.id())));
    }
    return completedAt;
  }

  /**
   * Resolves the originating request arguments for a tool-call result. Event results (no id) have
   * no originating tool call and carry empty arguments; a result with an id is expected to
   * correlate to a tool call in the previous turn, so a missing correlation is treated as an
   * invariant violation.
   */
  private Map<String, Object> argumentsForResult(
      ToolCallResultContent result, Map<String, ToolCall> toolCallsById) {
    if (result.id() == null) {
      return Map.of();
    }
    return Optional.ofNullable(toolCallsById.get(result.id()))
        .map(toolCall -> requireNonNullElse(toolCall.arguments(), Map.<String, Object>of()))
        .orElseThrow(() ->
            new IllegalArgumentException(
                "No originating tool call found for tool call result with id '%s'"
                    .formatted(result.id())));
  }

  public List<AgentInstanceHistoryContent> assistantContent(AssistantMessage assistantMessage) {
    // the documents of an assistant message, if any, are live documents and are reported as they
    // are
    return contentBlocks(assistantMessage.content());
  }

  /**
   * The tool calls of an assistant message, each with its arguments and the documents that it got
   * in them.
   *
   * @param argumentDocuments the argument documents of the tool calls by tool call id
   */
  public @Nullable List<AgentInstanceHistoryToolCall> assistantToolCalls(
      AssistantMessage assistantMessage,
      Map<String, List<ToolCallArgumentDocument>> argumentDocuments) {
    final List<ToolCall> toolCalls = assistantMessage.toolCalls();
    if (toolCalls == null || toolCalls.isEmpty()) {
      return null;
    }
    return toolCalls.stream()
        .map(toolCall ->
            toolCallEntry(
                new AgentInstanceHistoryToolCall()
                    .toolCallId(toolCall.id())
                    .toolName(toolCall.name())
                    .elementId(elementIdFor(null, toolCall.name(), toolCall))
                    .arguments(toolCall.arguments()),
                argumentDocuments.getOrDefault(toolCall.id(), List.of())))
        .toList();
  }

  /** The entry with its argument documents; an entry without them has none. */
  private AgentInstanceHistoryToolCall toolCallEntry(
      AgentInstanceHistoryToolCall entry, List<ToolCallArgumentDocument> argumentDocuments) {
    return argumentDocuments.isEmpty()
        ? entry
        : entry.argumentDocuments(argumentDocuments.stream().map(this::toDocumentEntry).toList());
  }

  private AgentInstanceDocumentEntry toDocumentEntry(ToolCallArgumentDocument argumentDocument) {
    final var document = argumentDocument.document();
    if (!(document.reference() instanceof CamundaDocumentReference ref)) {
      throw new IllegalArgumentException(
          "Unsupported document reference type for a tool call argument document: "
              + (document.reference() == null
                  ? "null"
                  : document.reference().getClass().getSimpleName()));
    }
    return new AgentInstanceDocumentEntry(
        toClientHandle(argumentDocument.handle()),
        toDocumentReferenceResponse(ref, document.metadata()));
  }

  /**
   * Resolves the BPMN element id for a tool call history entry. Prefers an already-resolved {@code
   * elementId} carried on the model (tool call results); otherwise derives it from the (namespaced)
   * tool name via the gateway handlers, falling back to the name itself for ad-hoc tools. A call of
   * a runtime tool and a rejected call have no BPMN element: their element id is {@code null}.
   *
   * @param toolCall the originating tool call, {@code null} if it is not known
   */
  private @Nullable String elementIdFor(
      @Nullable String elementId, @Nullable String toolName, @Nullable ToolCall toolCall) {
    if (elementId != null) {
      return elementId;
    }
    if (toolName == null) {
      throw new IllegalArgumentException(
          "Cannot resolve element id for a tool call history entry: both elementId and toolName are null");
    }
    if (toolCall != null && toolCall.isLocal()) {
      return null;
    }
    return gatewayToolHandlers.resolveElementId(toolName).orElse(toolName);
  }

  public AgentInstanceHistoryMetrics historyMetrics(AgentMetrics metrics) {
    final long durationMs =
        metrics.executionTime() != null ? metrics.executionTime().toMillis() : 0;
    return new AgentInstanceHistoryMetrics()
        .inputTokens(metrics.tokenUsage().inputTokenCount())
        .outputTokens(metrics.tokenUsage().outputTokenCount())
        .reasoningTokenCount(metrics.tokenUsage().reasoningTokenCount())
        .cacheCreationTokenCount(metrics.tokenUsage().cacheCreationTokenCount())
        .cacheReadTokenCount(metrics.tokenUsage().cacheReadTokenCount())
        .durationMs(durationMs);
  }

  /** The content of a history view, block by block. */
  private List<AgentInstanceHistoryContent> contentBlocks(List<Content> contents) {
    return contents.stream().map(this::toHistoryContent).toList();
  }

  private AgentInstanceHistoryContent toHistoryContent(Content content) {
    return switch (content) {
      case TextContent textContent -> AgentInstanceHistoryContent.text(textContent.text());
      case DocumentContent documentContent -> documentHistoryContent(documentContent);
      case ObjectContent objectContent -> objectHistoryContent(objectContent.content());
      case ReasoningContent reasoningContent -> reasoningHistoryContent(reasoningContent);
      case ProviderContent providerContent -> providerHistoryContent(providerContent);
    };
  }

  private AgentInstanceHistoryContent reasoningHistoryContent(ReasoningContent reasoningContent) {
    final var historyObject = new LinkedHashMap<String, Object>();
    historyObject.put("camunda.agenticai.content.type", "reasoning");
    if (StringUtils.isNotBlank(reasoningContent.text())) {
      historyObject.put("text", reasoningContent.text());
    }
    historyObject.put("payload", reasoningContent.payload());
    return objectHistoryContent(historyObject);
  }

  private AgentInstanceHistoryContent providerHistoryContent(ProviderContent providerContent) {
    if (StringUtils.isNotBlank(providerContent.text())) {
      return AgentInstanceHistoryContent.text(providerContent.text());
    }
    return objectHistoryContent(providerContent);
  }

  private AgentInstanceHistoryContent objectHistoryContent(Object value) {
    return AgentInstanceHistoryContent.object(value);
  }

  private AgentInstanceHistoryContent documentHistoryContent(DocumentContent block) {
    final var document = block.document();
    return switch (document.reference()) {
      case CamundaDocumentReference ref ->
          AgentInstanceHistoryContent.document(
              toDocumentReferenceResponse(ref, document.metadata()),
              HistoryDocumentBlock.handleOf(block)
                  .map(AgentInstanceHistoryMapper::toClientHandle)
                  .orElse(null),
              toClientDelivery(HistoryDocumentBlock.deliveryOf(block)));
      // External document references are not yet representable as a document content block on the
      // engine; fall back to an object reference block (follow-up: team decision).
      case ExternalDocumentReference ref -> externalDocumentReferenceContent(ref);
      case null, default ->
          throw new IllegalArgumentException(
              "Unsupported document reference type for history item: "
                  + (document.reference() == null
                      ? "null"
                      : document.reference().getClass().getSimpleName()));
    };
  }

  /** A block without a delivery is a document that the agent does not track: the content. */
  private static AgentInstanceDocumentDelivery toClientDelivery(
      Optional<HistoryDocumentBlock.Delivery> delivery) {
    return switch (delivery.orElse(HistoryDocumentBlock.Delivery.CONTENT)) {
      case CONTENT -> AgentInstanceDocumentDelivery.CONTENT;
      case REFERENCE -> AgentInstanceDocumentDelivery.REFERENCE;
    };
  }

  /** The handle of the history carries the {@code type} and the {@code id} only. */
  private static AgentInstanceDocumentHandle toClientHandle(AgentDocumentHandle handle) {
    return new AgentInstanceDocumentHandle(handle.type(), handle.id());
  }

  private AgentInstanceHistoryContent externalDocumentReferenceContent(
      ExternalDocumentReference ref) {
    if (ref.url() == null || ref.name() == null) {
      throw new IllegalArgumentException(
          "External document reference requires both url and name for a history item");
    }
    return objectHistoryContent(new ExternalDocumentReferenceModel(ref.url(), ref.name()));
  }

  private DocumentReferenceResponseImpl toDocumentReferenceResponse(
      CamundaDocumentReference ref, @Nullable DocumentMetadata metadata) {
    final DocumentReference protocolRef =
        new DocumentReference()
            .camundaDocumentType(CamundaDocumentTypeEnum.CAMUNDA)
            .documentId(ref.getDocumentId())
            .storeId(ref.getStoreId());
    if (ref.getContentHash() != null) {
      protocolRef.contentHash(ref.getContentHash());
    }
    if (metadata != null) {
      protocolRef.metadata(toProtocolDocumentMetadata(metadata));
    }
    return new DocumentReferenceResponseImpl(protocolRef);
  }

  private DocumentMetadataResponse toProtocolDocumentMetadata(DocumentMetadata metadata) {
    final DocumentMetadataResponse protocolMetadata = new DocumentMetadataResponse();
    if (metadata.getFileName() != null) {
      protocolMetadata.fileName(metadata.getFileName());
    }
    if (metadata.getContentType() != null) {
      protocolMetadata.contentType(metadata.getContentType());
    }
    if (metadata.getSize() != null) {
      protocolMetadata.size(metadata.getSize());
    }
    if (metadata.getExpiresAt() != null) {
      protocolMetadata.expiresAt(
          metadata.getExpiresAt().withOffsetSameInstant(ZoneOffset.UTC).toString());
    }
    if (metadata.getProcessDefinitionId() != null) {
      protocolMetadata.processDefinitionId(metadata.getProcessDefinitionId());
    }
    if (metadata.getProcessInstanceKey() != null) {
      protocolMetadata.processInstanceKey(String.valueOf(metadata.getProcessInstanceKey()));
    }
    if (metadata.getCustomProperties() != null && !metadata.getCustomProperties().isEmpty()) {
      protocolMetadata.customProperties(metadata.getCustomProperties());
    }
    return protocolMetadata;
  }
}
