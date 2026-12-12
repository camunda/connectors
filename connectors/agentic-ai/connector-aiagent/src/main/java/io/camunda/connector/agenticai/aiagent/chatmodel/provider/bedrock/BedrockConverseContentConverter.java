/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.bedrock;

import static io.camunda.connector.agenticai.aiagent.agent.AgentErrorCodes.ERROR_CODE_FAILED_MODEL_CALL;
import static io.camunda.connector.agenticai.aiagent.request.v2.BedrockConverseChatModelConfiguration.BEDROCK_CONVERSE_ID;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.DocumentMimeTypes;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentContentCapabilities;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentContentCapabilities.MediaTypePattern;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentContentKind;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ProviderContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ReasoningContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentReference.CamundaDocumentReference;
import io.camunda.connector.api.document.DocumentReference.ExternalDocumentReference;
import io.camunda.connector.api.document.DocumentReference.InlineDocumentReference;
import io.camunda.connector.api.error.ConnectorException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.DocumentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.DocumentFormat;
import software.amazon.awssdk.services.bedrockruntime.model.ImageBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ImageFormat;
import software.amazon.awssdk.services.bedrockruntime.model.ReasoningContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ToolResultContentBlock;

/**
 * Converts the domain {@link Content} model to Bedrock Converse SDK content blocks, both for
 * user/assistant message bodies ({@link ContentBlock}) and tool-result bodies ({@link
 * ToolResultContentBlock}).
 *
 * <p>Note: {@code software.amazon.awssdk.core.document.Document} (the generic AWS "any JSON value"
 * type used for tool-use input and {@code ToolResultContentBlock.json}) shares its simple name with
 * {@link Document}, the Camunda document abstraction backing {@link DocumentContent}. The latter is
 * imported normally; the former is always fully qualified below.
 */
public class BedrockConverseContentConverter {

  /** Bedrock Converse maximum image size in bytes (3.75 MiB). */
  private static final long MAX_IMAGE_SIZE_BYTES = 3_932_160L;

  /** Bedrock Converse maximum document size in bytes (4.5 MiB). */
  private static final long MAX_DOCUMENT_SIZE_BYTES = 4_718_592L;

  private static final Map<String, ImageFormat> IMAGE_FORMATS =
      Map.of(
          "image/png", ImageFormat.PNG,
          "image/jpeg", ImageFormat.JPEG,
          "image/gif", ImageFormat.GIF,
          "image/webp", ImageFormat.WEBP);

  private static final Map<String, DocumentFormat> OFFICE_DOCUMENT_FORMATS =
      Map.of(
          "application/msword",
          DocumentFormat.DOC,
          "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
          DocumentFormat.DOCX,
          "application/vnd.ms-excel",
          DocumentFormat.XLS,
          "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
          DocumentFormat.XLSX);

  /**
   * Content types with a native Bedrock {@link DocumentFormat}. These are sent as-is ({@code
   * source.bytes}) rather than downgraded to a text fallback.
   */
  private static final Map<String, DocumentFormat> NATIVE_DOCUMENT_FORMATS =
      Map.ofEntries(
          Map.entry("application/pdf", DocumentFormat.PDF),
          Map.entry("text/csv", DocumentFormat.CSV),
          Map.entry("application/msword", DocumentFormat.DOC),
          Map.entry(
              "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
              DocumentFormat.DOCX),
          Map.entry("application/vnd.ms-excel", DocumentFormat.XLS),
          Map.entry(
              "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
              DocumentFormat.XLSX),
          Map.entry("text/html", DocumentFormat.HTML),
          Map.entry("text/plain", DocumentFormat.TXT),
          Map.entry("text/markdown", DocumentFormat.MD));

  /**
   * Document content capabilities for Bedrock Converse: 3.75 MiB for images and 4.5 MiB for PDF,
   * Office, and text documents. Both {@link BedrockConverseChatModel#documentContentCapabilities()}
   * and this converter's document classification read from this single declaration.
   */
  public static final DocumentContentCapabilities DOCUMENT_CONTENT_CAPABILITIES =
      DocumentContentCapabilities.builder()
          .allow(
              DocumentContentKind.IMAGE,
              MAX_IMAGE_SIZE_BYTES,
              IMAGE_FORMATS.keySet().stream().sorted().map(MediaTypePattern::exact).toList())
          .allow(
              DocumentContentKind.PDF,
              MAX_DOCUMENT_SIZE_BYTES,
              DocumentContentCapabilities.STANDARD_PDF_MEDIA_TYPES)
          .allow(
              DocumentContentKind.OFFICE,
              MAX_DOCUMENT_SIZE_BYTES,
              OFFICE_DOCUMENT_FORMATS.keySet().stream()
                  .sorted()
                  .map(MediaTypePattern::exact)
                  .toList())
          .allow(
              DocumentContentKind.TEXT,
              MAX_DOCUMENT_SIZE_BYTES,
              DocumentContentCapabilities.STANDARD_TEXT_MEDIA_TYPES)
          .build();

  private static final HexFormat HEX_FORMAT = HexFormat.of();

  private final ObjectMapper objectMapper;

  public BedrockConverseContentConverter(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  public List<ContentBlock> toContentBlocks(List<Content> content) {
    final List<ContentBlock> blocks = new ArrayList<>();
    for (final Content c : content) {
      switch (c) {
        case TextContent text -> blocks.add(ContentBlock.fromText(text.text()));
        case DocumentContent doc -> blocks.add(documentContentBlock(doc));
        case ObjectContent obj -> blocks.add(ContentBlock.fromText(writeAsJson(obj.content())));
        case ReasoningContent rc when BEDROCK_CONVERSE_ID.equals(rc.provider()) ->
            blocks.add(toReasoningContentBlock(rc));
        case ReasoningContent ignored -> {}
        case ProviderContent pc when BEDROCK_CONVERSE_ID.equals(pc.provider()) ->
            blocks.add(replayProviderContentBlock(pc));
        case ProviderContent ignored -> {}
      }
    }
    return blocks;
  }

  /**
   * Converts tool-result content to Converse {@link ToolResultContentBlock}s.
   *
   * <p>A document is always flattened to the same serialized JSON reference an embedded document
   * already gets here (see {@link BedrockConverseDocuments}), never embedded as a native {@code
   * DocumentBlock}: its real bytes are delivered elsewhere, so embedding it here as well would send
   * it twice and trip Converse's duplicate-document-name validation.
   */
  public List<ToolResultContentBlock> toToolResultBlocks(List<Content> content) {
    final List<ToolResultContentBlock> blocks = new ArrayList<>();
    for (final Content c : content) {
      switch (c) {
        case TextContent text -> blocks.add(ToolResultContentBlock.fromText(text.text()));
        case DocumentContent doc -> blocks.add(toolResultContentBlock(doc.document()));
        case ObjectContent obj -> blocks.add(toolResultContentBlock(obj.content()));
        case ReasoningContent rc ->
            throw new ConnectorException(
                ERROR_CODE_FAILED_MODEL_CALL,
                "Unsupported content type 'reasoning' for tool result: Bedrock's "
                    + "ToolResultContentBlock has no reasoning-content member.");
        case ProviderContent pc ->
            throw new ConnectorException(
                ERROR_CODE_FAILED_MODEL_CALL,
                "Unsupported content type 'provider' for tool result: provider content is only "
                    + "ever produced from assistant message content.");
      }
    }
    return blocks;
  }

  /**
   * Builds the {@link ContentBlock} for a {@link DocumentContent}, classifying by content type:
   * images -> {@link ImageBlock}; native {@link DocumentFormat} types and remaining text-ish types
   * -> {@link DocumentBlock}; anything else throws.
   *
   * <p>Every {@link DocumentBlock} is named via {@link #bedrockDocumentName(Document)}.
   */
  private ContentBlock documentContentBlock(DocumentContent doc) {
    final Document document = doc.document();
    final String rawContentType = DocumentMimeTypes.requireContentType(document);
    final var kind = DOCUMENT_CONTENT_CAPABILITIES.classify(rawContentType).orElse(null);
    if (kind == null) {
      throw new ConnectorException(
          ERROR_CODE_FAILED_MODEL_CALL,
          "Unsupported content type '%s' for document with reference '%s'"
              .formatted(rawContentType, document.reference()));
    }
    final String normalized =
        Objects.requireNonNull(DocumentContentCapabilities.normalizeMimeType(rawContentType));
    if (DocumentContentKind.IMAGE.equals(kind)) {
      return ContentBlock.fromImage(
          ImageBlock.builder()
              .format(Objects.requireNonNull(IMAGE_FORMATS.get(normalized)))
              .source(s -> s.bytes(SdkBytes.fromByteArray(document.asByteArray())))
              .build());
    }
    final DocumentFormat nativeFormat = NATIVE_DOCUMENT_FORMATS.get(normalized);
    if (nativeFormat != null) {
      return ContentBlock.fromDocument(
          DocumentBlock.builder()
              .format(nativeFormat)
              .name(bedrockDocumentName(document))
              .source(s -> s.bytes(SdkBytes.fromByteArray(document.asByteArray())))
              .build());
    }
    return ContentBlock.fromDocument(
        DocumentBlock.builder()
            .format(DocumentFormat.TXT)
            .name(bedrockDocumentName(document))
            .source(s -> s.text(decodeUtf8(document)))
            .build());
  }

  /**
   * Derives Bedrock's {@code DocumentBlock.name} by hashing the legacy id of the document:
   * deterministic (same document -> same name across requests, or prompt caching silently never
   * hits) and always within Bedrock's charset, regardless of what the underlying id contains. The
   * name does not change with the agent instance, so it stays the same for the instances that
   * existed before.
   */
  private static String bedrockDocumentName(Document document) {
    return "doc-" + sha256Prefix(legacyDocumentId(document), 40);
  }

  /**
   * The id of the document from which the name is derived: the document id of a Camunda document,
   * {@code "ext-"} and the first 12 hex characters of the SHA-256 of the URL of an external one,
   * {@code "inline-"} and the first 12 hex characters of the SHA-256 of the content of an inline
   * one.
   */
  private static String legacyDocumentId(Document document) {
    final var reference = document.reference();
    return switch (reference) {
      case CamundaDocumentReference ref -> ref.getDocumentId();
      case ExternalDocumentReference ref -> "ext-" + sha256Prefix(ref.url(), 12);
      case InlineDocumentReference ref when ref.content() != null && !ref.content().isBlank() ->
          "inline-" + sha256Prefix(ref.content(), 12);
      case null, default ->
          throw new ConnectorException(
              ERROR_CODE_FAILED_MODEL_CALL,
              "Unsupported document reference type '%s' for document with reference '%s'"
                  .formatted(
                      reference == null ? "null" : reference.getClass().getSimpleName(),
                      reference));
    };
  }

  private static String sha256Prefix(String input, int hexChars) {
    try {
      final var digest = MessageDigest.getInstance("SHA-256");
      final var bytes = digest.digest(input.getBytes(StandardCharsets.UTF_8));
      return HEX_FORMAT.formatHex(bytes).substring(0, hexChars);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 not available", e);
    }
  }

  /**
   * Reconstructs the native {@code reasoningContent} block from a {@link ReasoningContent}. The
   * human-readable reasoning text is lifted out of the payload's {@code reasoningText.text} into
   * {@link ReasoningContent#text()} when a response is received, so it isn't persisted twice; here
   * it is merged back into the payload before replay via {@link BedrockConverseSdkPojoCodec}, so
   * the resulting block is byte-identical to the one originally returned by the API. This is
   * mandatory, not optional: AWS requires the signature and all previous reasoning blocks to be
   * included verbatim in subsequent Converse requests.
   */
  private ContentBlock toReasoningContentBlock(ReasoningContent rc) {
    final Map<String, Object> payload = asPayloadMap(rc.payload(), "reasoning content");
    if (rc.text() != null) {
      final Map<String, Object> reasoningText = new LinkedHashMap<>();
      if (payload.get("reasoningText") instanceof Map<?, ?> existing) {
        existing.forEach((k, v) -> reasoningText.put(String.valueOf(k), v));
      }
      reasoningText.put("text", rc.text());
      payload.put("reasoningText", reasoningText);
    }
    final ReasoningContentBlock block =
        BedrockConverseSdkPojoCodec.replay(payload, ReasoningContentBlock::builder);
    return ContentBlock.fromReasoningContent(block);
  }

  /**
   * Replays a {@code bedrock} {@link ProviderContent} payload back into its native {@link
   * ContentBlock} via the generic {@link BedrockConverseSdkPojoCodec}. Any {@code ContentBlock}
   * member beyond the typed three ({@code text}, {@code toolUse}, {@code reasoningContent})
   * round-trips through this mechanism, never silently dropped.
   */
  private ContentBlock replayProviderContentBlock(ProviderContent pc) {
    final Map<String, Object> payload = asPayloadMap(pc.payload(), "provider content");
    return BedrockConverseSdkPojoCodec.replay(payload, ContentBlock::builder);
  }

  private static Map<String, Object> asPayloadMap(@Nullable Object payload, String description) {
    if (!(payload instanceof Map<?, ?> map)) {
      throw new ConnectorException(
          ERROR_CODE_FAILED_MODEL_CALL,
          "Expected %s payload to be a Map, got '%s'"
              .formatted(
                  description, payload == null ? "null" : payload.getClass().getSimpleName()));
    }
    final Map<String, Object> result = new LinkedHashMap<>();
    map.forEach((k, v) -> result.put(String.valueOf(k), v));
    return result;
  }

  /**
   * Normalizes an arbitrary Java value (as produced by {@code Content.blocksOf}, i.e.
   * already-deserialized JSON: maps, lists, strings, numbers, booleans, null, or an arbitrary POJO)
   * into the AWS SDK's generic {@code Document} value tree, used by {@code
   * ToolResultContentBlock.json}. See {@link BedrockConverseDocuments} for the conversion policy
   * shared with the other Bedrock Converse converters.
   */
  private software.amazon.awssdk.core.document.Document toBedrockDocument(@Nullable Object value) {
    return BedrockConverseDocuments.toAwsDocument(value, objectMapper);
  }

  /**
   * Builds a {@link ToolResultContentBlock} for an arbitrary tool-result value, preferring the
   * native {@code json} member but falling back to {@code text} when the value isn't map-shaped at
   * the top level.
   *
   * <p>Bedrock's API advertises {@code ToolResultContentBlock.json} as accepting any JSON value,
   * but its runtime validation actually rejects a top-level array, string, number, boolean, or null
   * there with {@code ValidationException: ... Provide a json object for the field}. Only a
   * top-level JSON object is accepted, so anything else is sent as serialized text instead.
   */
  private ToolResultContentBlock toolResultContentBlock(@Nullable Object value) {
    final var document = toBedrockDocument(value);
    return document.isMap()
        ? ToolResultContentBlock.fromJson(document)
        : ToolResultContentBlock.fromText(writeAsJson(value));
  }

  private static String decodeUtf8(Document document) {
    return new String(document.asByteArray(), StandardCharsets.UTF_8);
  }

  private String writeAsJson(@Nullable Object value) {
    try {
      return objectMapper.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Failed to serialize content to JSON", e);
    }
  }
}
