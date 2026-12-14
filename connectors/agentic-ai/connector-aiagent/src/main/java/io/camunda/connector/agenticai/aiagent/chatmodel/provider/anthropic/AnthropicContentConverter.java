/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic;

import static io.camunda.connector.agenticai.aiagent.agent.AgentErrorCodes.ERROR_CODE_FAILED_MODEL_CALL;
import static io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.ANTHROPIC_ID;

import com.anthropic.core.ObjectMappers;
import com.anthropic.models.messages.Base64ImageSource;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.DocumentBlockParam;
import com.anthropic.models.messages.ImageBlockParam;
import com.anthropic.models.messages.TextBlockParam;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.DocumentMimeTypes;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentContentCapabilities;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentContentKind;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ProviderContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ReasoningContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.error.ConnectorException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Converts the domain {@link Content} model to Anthropic SDK content blocks, both for
 * user/assistant message bodies ({@link ContentBlockParam}) and tool-result bodies ({@link
 * ToolResultBlockParam.Content.Block}).
 */
public class AnthropicContentConverter {

  /**
   * Document content capabilities for Anthropic Messages: 5 MiB for images, 32 MiB for PDF, and 5
   * MiB for text documents. Both {@link AnthropicChatModel#documentContentCapabilities()} and this
   * converter's document classification read from this single declaration.
   */
  public static final DocumentContentCapabilities DOCUMENT_CONTENT_CAPABILITIES =
      DocumentContentCapabilities.builder()
          .allow(
              DocumentContentKind.IMAGE,
              5L * 1024 * 1024,
              DocumentContentCapabilities.STANDARD_IMAGE_MEDIA_TYPES)
          .allow(
              DocumentContentKind.PDF,
              32L * 1024 * 1024,
              DocumentContentCapabilities.STANDARD_PDF_MEDIA_TYPES)
          .allow(
              DocumentContentKind.TEXT,
              5L * 1024 * 1024,
              DocumentContentCapabilities.STANDARD_TEXT_MEDIA_TYPES)
          .build();

  private final ObjectMapper objectMapper;

  public AnthropicContentConverter(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  public List<ContentBlockParam> toContentBlockParams(List<Content> content) {
    final List<ContentBlockParam> blocks = new ArrayList<>();
    for (final Content c : content) {
      switch (c) {
        case TextContent text -> blocks.add(ContentBlockParam.ofText(toTextBlockParam(text)));
        case DocumentContent doc -> blocks.add(toDocumentBlockParam(doc));
        case ObjectContent obj -> blocks.add(ContentBlockParam.ofText(toTextBlockParam(obj)));
        // Content tagged for a different provider is dropped rather than replayed.
        case ReasoningContent rc when ANTHROPIC_ID.equals(rc.provider()) ->
            blocks.add(toReasoningContentBlockParam(rc));
        case ReasoningContent ignored -> {}
        case ProviderContent pc when ANTHROPIC_ID.equals(pc.provider()) ->
            blocks.add(toProviderContentBlockParam(pc));
        case ProviderContent ignored -> {}
      }
    }
    return blocks;
  }

  private TextBlockParam toTextBlockParam(TextContent text) {
    return TextBlockParam.builder().text(text.text()).build();
  }

  private TextBlockParam toTextBlockParam(ObjectContent obj) {
    return TextBlockParam.builder().text(writeAsJson(obj.content())).build();
  }

  private ContentBlockParam toDocumentBlockParam(DocumentContent doc) {
    final var contentType = DocumentMimeTypes.requireContentType(doc.document());
    final var kind = DOCUMENT_CONTENT_CAPABILITIES.classify(contentType).orElse(null);
    if (DocumentContentKind.IMAGE.equals(kind)) {
      final var normalized =
          Objects.requireNonNull(DocumentContentCapabilities.normalizeMimeType(contentType));
      return ContentBlockParam.ofImage(
          ImageBlockParam.builder()
              .source(
                  Base64ImageSource.builder()
                      .data(doc.document().asBase64())
                      .mediaType(Base64ImageSource.MediaType.of(normalized))
                      .build())
              .build());
    }
    if (DocumentContentKind.PDF.equals(kind)) {
      return ContentBlockParam.ofDocument(
          DocumentBlockParam.builder().base64Source(doc.document().asBase64()).build());
    }
    if (DocumentContentKind.TEXT.equals(kind)) {
      return ContentBlockParam.ofDocument(
          DocumentBlockParam.builder().textSource(decodeUtf8(doc.document())).build());
    }
    throw new ConnectorException(
        ERROR_CODE_FAILED_MODEL_CALL,
        "Unsupported content type '%s' for document with reference '%s'"
            .formatted(contentType, doc.document().reference()));
  }

  /**
   * Reconstructs the native content block from a {@link ReasoningContent}. The human-readable
   * thinking text was lifted out of the payload into {@code text} when the response was received
   * (see {@code AnthropicMessageResponseConverter}) so it isn't persisted twice; here it is merged
   * back into the payload verbatim before replay, so the resulting block is byte-identical to the
   * one originally returned by the API (required both for the {@code thinking} block's signature
   * verification and for prompt-caching prefix matching on the next request).
   */
  private ContentBlockParam toReasoningContentBlockParam(ReasoningContent rc) {
    Object payload = rc.payload();
    if (rc.text() != null) {
      if (!(payload instanceof Map<?, ?> rawPayload)) {
        throw new ConnectorException(
            ERROR_CODE_FAILED_MODEL_CALL,
            "Expected reasoning content payload to be a Map when text is present, got %s"
                .formatted(payload == null ? "null" : payload.getClass().getSimpleName()));
      }
      final Map<String, Object> merged = new LinkedHashMap<>();
      rawPayload.forEach((k, v) -> merged.put(String.valueOf(k), v));
      merged.put("thinking", rc.text());
      payload = merged;
    }
    return toContentBlockParam(payload);
  }

  private ContentBlockParam toProviderContentBlockParam(ProviderContent pc) {
    return toContentBlockParam(pc.payload());
  }

  private ContentBlockParam toContentBlockParam(Object payload) {
    return ObjectMappers.jsonMapper().convertValue(payload, ContentBlockParam.class);
  }

  /**
   * Converts a tool result's structured content into Anthropic tool-result blocks. Unlike {@link
   * #toContentBlockParams}, a document here is flattened to a JSON reference rather than embedded
   * natively as an image/document block: the document's actual bytes are already delivered to the
   * model elsewhere for tool results, so embedding it here as well would send it twice.
   */
  public List<ToolResultBlockParam.Content.Block> toToolResultBlocks(List<Content> content) {
    final List<ToolResultBlockParam.Content.Block> blocks = new ArrayList<>();
    for (final Content c : content) {
      switch (c) {
        case TextContent text ->
            blocks.add(ToolResultBlockParam.Content.Block.ofText(toTextBlockParam(text)));
        case DocumentContent doc ->
            blocks.add(
                ToolResultBlockParam.Content.Block.ofText(
                    TextBlockParam.builder().text(writeAsJson(doc.document())).build()));
        case ObjectContent obj ->
            blocks.add(ToolResultBlockParam.Content.Block.ofText(toTextBlockParam(obj)));
        case ReasoningContent reasoning ->
            blocks.add(
                ToolResultBlockParam.Content.Block.ofText(
                    TextBlockParam.builder().text(writeAsJson(reasoning)).build()));
        case ProviderContent providerContent ->
            blocks.add(
                ToolResultBlockParam.Content.Block.ofText(
                    TextBlockParam.builder().text(writeAsJson(providerContent)).build()));
      }
    }
    return blocks;
  }

  private static String decodeUtf8(Document document) {
    return new String(document.asByteArray(), StandardCharsets.UTF_8);
  }

  private String writeAsJson(Object value) {
    try {
      return objectMapper.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Failed to serialize content to JSON", e);
    }
  }
}
