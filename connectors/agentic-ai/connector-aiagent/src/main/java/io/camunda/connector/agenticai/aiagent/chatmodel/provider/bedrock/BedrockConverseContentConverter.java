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
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.apache.hc.core5.http.ContentType;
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

  private static final Map<ContentType, ImageFormat> IMAGE_FORMATS =
      Map.of(
          ContentType.IMAGE_PNG, ImageFormat.PNG,
          ContentType.IMAGE_JPEG, ImageFormat.JPEG,
          ContentType.IMAGE_GIF, ImageFormat.GIF,
          ContentType.IMAGE_WEBP, ImageFormat.WEBP);

  /**
   * Content types with a native Bedrock {@link DocumentFormat}. These are sent as-is ({@code
   * source.bytes}) rather than downgraded to a text fallback.
   */
  private static final Map<ContentType, DocumentFormat> NATIVE_DOCUMENT_FORMATS =
      Map.ofEntries(
          Map.entry(ContentType.APPLICATION_PDF, DocumentFormat.PDF),
          Map.entry(ContentType.create("text/csv"), DocumentFormat.CSV),
          Map.entry(ContentType.create("application/msword"), DocumentFormat.DOC),
          Map.entry(
              ContentType.create(
                  "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
              DocumentFormat.DOCX),
          Map.entry(ContentType.create("application/vnd.ms-excel"), DocumentFormat.XLS),
          Map.entry(
              ContentType.create(
                  "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
              DocumentFormat.XLSX),
          Map.entry(ContentType.TEXT_HTML, DocumentFormat.HTML),
          Map.entry(ContentType.TEXT_PLAIN, DocumentFormat.TXT),
          Map.entry(ContentType.create("text/markdown"), DocumentFormat.MD));

  private static final HexFormat HEX_FORMAT = HexFormat.of();

  private final ObjectMapper objectMapper;

  public BedrockConverseContentConverter(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  /**
   * Converts the content of one message to Converse {@link ContentBlock}s, treating this call as
   * one request: a document that occurs more than once in {@code content} is named as described at
   * {@link DocumentNames}. To convert the messages of one request, use {@link
   * #toContentBlocks(List, DocumentNames)} so the names are unique across all of them.
   */
  public List<ContentBlock> toContentBlocks(List<Content> content) {
    return toContentBlocks(content, new DocumentNames());
  }

  List<ContentBlock> toContentBlocks(List<Content> content, DocumentNames documentNames) {
    final List<ContentBlock> blocks = new ArrayList<>();
    for (final Content c : content) {
      switch (c) {
        case TextContent text -> blocks.add(ContentBlock.fromText(text.text()));
        case DocumentContent doc -> blocks.add(documentContentBlock(doc, documentNames));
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
   * <p>Every {@link DocumentBlock} is named via {@link DocumentNames#nameOf(Document)}.
   */
  private ContentBlock documentContentBlock(DocumentContent doc, DocumentNames documentNames) {
    final Document document = doc.document();
    final String rawContentType = DocumentMimeTypes.requireContentType(document);
    final ContentType contentType = DocumentMimeTypes.parse(rawContentType);
    return switch (classify(contentType)) {
      case IMAGE ->
          ContentBlock.fromImage(
              ImageBlock.builder()
                  .format(lookupContentType(IMAGE_FORMATS, Objects.requireNonNull(contentType)))
                  .source(s -> s.bytes(SdkBytes.fromByteArray(document.asByteArray())))
                  .build());
      case DOCUMENT_NATIVE ->
          ContentBlock.fromDocument(
              DocumentBlock.builder()
                  .format(
                      lookupContentType(
                          NATIVE_DOCUMENT_FORMATS, Objects.requireNonNull(contentType)))
                  .name(documentNames.nameOf(document))
                  .source(s -> s.bytes(SdkBytes.fromByteArray(document.asByteArray())))
                  .build());
      case TEXT_FALLBACK ->
          ContentBlock.fromDocument(
              DocumentBlock.builder()
                  .format(DocumentFormat.TXT)
                  .name(documentNames.nameOf(document))
                  .source(s -> s.text(decodeUtf8(document)))
                  .build());
      case UNSUPPORTED ->
          throw new ConnectorException(
              ERROR_CODE_FAILED_MODEL_CALL,
              "Unsupported content type '%s' for document with reference '%s'"
                  .formatted(rawContentType, document.reference()));
    };
  }

  /**
   * The {@code DocumentBlock.name}s of one request. Bedrock rejects a request in which two document
   * blocks share a name, so the first occurrence of a document gets {@link
   * #bedrockDocumentName(Document)} and each later occurrence of the same document in the request
   * gets that name with the suffix {@code -2}, {@code -3} and so on, in request order. The names
   * stay deterministic for a given request content, so prompt caching still hits across requests.
   *
   * <p>An instance is not thread-safe and belongs to one request: create one per request, never
   * share it.
   */
  static final class DocumentNames {

    private final Map<String, Integer> occurrences = new HashMap<>();

    String nameOf(Document document) {
      final String name = bedrockDocumentName(document);
      final int occurrence = occurrences.merge(name, 1, Integer::sum);
      return occurrence == 1 ? name : name + "-" + occurrence;
    }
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

  /**
   * Coarse content-type buckets driving {@link #documentContentBlock(DocumentContent,
   * DocumentNames)}'s choice of Bedrock block shape. Unknown/blank/unparseable types map
   * conservatively to {@link #UNSUPPORTED}, which fails the request.
   */
  private enum DocumentBlockKind {
    IMAGE,
    DOCUMENT_NATIVE,
    TEXT_FALLBACK,
    UNSUPPORTED
  }

  private static DocumentBlockKind classify(@Nullable ContentType contentType) {
    if (contentType == null) {
      return DocumentBlockKind.UNSUPPORTED;
    }
    if (DocumentMimeTypes.isImage(contentType)) {
      return DocumentBlockKind.IMAGE;
    }
    if (lookupContentType(NATIVE_DOCUMENT_FORMATS, contentType) != null) {
      return DocumentBlockKind.DOCUMENT_NATIVE;
    }
    if (DocumentMimeTypes.isTextIsh(contentType)) {
      return DocumentBlockKind.TEXT_FALLBACK;
    }
    return DocumentBlockKind.UNSUPPORTED;
  }

  /**
   * Looks a content type up in one of the format tables via {@link ContentType#isSameMimeType}
   * rather than map equality, so parameters and casing on the incoming type don't cause a miss.
   */
  private static <T> @Nullable T lookupContentType(
      Map<ContentType, T> formats, ContentType contentType) {
    return formats.entrySet().stream()
        .filter(entry -> contentType.isSameMimeType(entry.getKey()))
        .map(Map.Entry::getValue)
        .findFirst()
        .orElse(null);
  }
}
