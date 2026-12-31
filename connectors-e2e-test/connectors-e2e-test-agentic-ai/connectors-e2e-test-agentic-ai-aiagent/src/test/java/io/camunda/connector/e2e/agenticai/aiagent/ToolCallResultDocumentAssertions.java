/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. Camunda licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.camunda.connector.e2e.agenticai.aiagent;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.document.DocumentMarkerCodec;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.document.jackson.DocumentReferenceModel;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsRecordedConversation.RecordedMessage;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Assertion helpers for the user message that carries the documents the model loaded with {@code
 * c8__load_document}, and for the document handles of the other messages.
 *
 * <p>The user message has the structure {@code preamble + (handle, content-block)*}, so it can
 * carry one or many loaded documents. Use {@link #assertDocumentContentUserMessage(RecordedMessage,
 * DocumentWithContent...)} to assert against any number of documents in one go.
 *
 * <p>All assertions operate on OpenAI-compatible wire-format {@link JsonNode} objects recorded by
 * WireMock — no framework-specific types required.
 */
public final class ToolCallResultDocumentAssertions {

  /**
   * The preamble of the tag and content pairs of an agent instance without the documents feature.
   */
  public static final String EXTRACTED_DOCUMENTS_PREAMBLE =
      "Documents extracted from tool calls (<doc /> tag + content pair):";

  /** The preamble of the message after the tool results with the content of their documents. */
  public static final String DOCUMENT_CONTENT_PREAMBLE =
      "Content of the documents from the tool results above (added by the system):";

  private static final String HANDLE_START = "{\"type\":\"" + AgentDocumentHandle.TYPE + "\"";

  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

  private static final DocumentMarkerCodec HANDLE_RENDERER = new DocumentMarkerCodec(OBJECT_MAPPER);

  private ToolCallResultDocumentAssertions() {}

  /**
   * Asserts that the handle the model saw is the whole handle of the agent document: the handle
   * built from the document is the expected one (every field), and the handle the model read is
   * this handle as compact JSON, so that no store id or content hash reaches the model. The id is
   * not a parameter: it is the hash of the identity of the document and comes from the document.
   *
   * @param fileName the expected file name, or {@code null} if the handle has none
   * @param size the expected size, or {@code null} if the handle has none: the in-memory document
   *     store keeps no size in the metadata of a document
   */
  public static void assertHandleOf(
      AgentDocument registered,
      ParsedDocumentHandle seen,
      @Nullable String fileName,
      String contentType,
      @Nullable Long size) {
    final var expected =
        new AgentDocumentHandle(
            AgentDocumentHandle.TYPE, registered.id().value(), fileName, contentType, size);
    assertThat(AgentDocumentHandle.of(registered))
        .as("the handle of the registered document")
        .isEqualTo(expected);
    assertThat(seen.text())
        .as("the handle the model read")
        .isEqualTo(HANDLE_RENDERER.text(expected));
  }

  /**
   * Parses the first document handle out of a serialized tool call result (a bare handle, a handle
   * followed by a sentence or a JSON value embedding one) into a {@link ParsedDocumentHandle}. Also
   * asserts that the text does not carry any document reference field, that the handle has no field
   * other than the ones of an {@link AgentDocumentHandle}, and that the handle is written as the
   * agent writes it.
   *
   * <p>Throws {@link AssertionError} if no handle is present.
   */
  public static ParsedDocumentHandle parseDocumentHandle(String toolResultText) {
    assertThat(toolResultText)
        .as("tool result text")
        .doesNotContain("storeId", "contentHash", "camunda.document.type");

    final var start = toolResultText.indexOf(HANDLE_START);
    if (start < 0) {
      throw new AssertionError("No document handle found in tool result text: " + toolResultText);
    }
    final JsonNode node;
    try {
      // reads the first JSON value and ignores what follows it
      node = OBJECT_MAPPER.readTree(toolResultText.substring(start));
    } catch (JsonProcessingException e) {
      throw new AssertionError("Unparseable document handle in: " + toolResultText, e);
    }

    final AgentDocumentHandle handle;
    try {
      // fails for a field that an AgentDocumentHandle does not have
      handle = OBJECT_MAPPER.treeToValue(node, AgentDocumentHandle.class);
    } catch (JsonProcessingException e) {
      throw new AssertionError("Not a document handle: " + node, e);
    }
    assertThat(node.toString())
        .as("the handle as the agent writes it")
        .isEqualTo(HANDLE_RENDERER.text(handle));
    return new ParsedDocumentHandle(
        AgentDocumentId.of(handle.id()),
        handle.fileName(),
        handle.contentType(),
        handle.size(),
        node.toString());
  }

  /**
   * Asserts that {@code message} is a wire-format user message (OpenAI-compatible JSON) with the
   * "loaded documents" structure: the preamble text block followed by a {@code (handle,
   * content-block)} pair per expected document.
   *
   * <p>The handle is the one the earlier message showed. The content-block {@link JsonNode} is
   * passed directly to each {@link DocumentWithContent#contentBlockAssertion()}.
   */
  public static void assertDocumentContentUserMessage(
      RecordedMessage message, DocumentWithContent... expectedDocuments) {
    assertThat(message.role()).as("message role").isEqualTo("user");
    final List<JsonNode> contentParts = message.contentParts();
    assertThat(contentParts).as("content should be an array").isNotEmpty();
    assertThat(contentParts.size())
        .as("expected preamble + 2 contents per document (%d documents)", expectedDocuments.length)
        .isEqualTo(1 + 2 * expectedDocuments.length);

    assertThat(contentParts.get(0).path("type").asText()).as("preamble type").isEqualTo("text");
    assertThat(contentParts.get(0).path("text").asText())
        .as("preamble text")
        .isEqualTo(DOCUMENT_CONTENT_PREAMBLE);

    for (int i = 0; i < expectedDocuments.length; i++) {
      final var expected = expectedDocuments[i];
      final var handleIndex = 1 + 2 * i;
      final var contentIndex = handleIndex + 1;

      assertThat(contentParts.get(handleIndex).path("type").asText())
          .as("handle type at index %d", handleIndex)
          .isEqualTo("text");
      assertThat(contentParts.get(handleIndex).path("text").asText())
          .as("handle text at index %d", handleIndex)
          .isEqualTo(expected.expectedHandle());

      final var contentBlock = contentParts.get(contentIndex);
      try {
        expected.contentBlockAssertion().accept(contentBlock);
      } catch (AssertionError e) {
        throw new AssertionError(
            "Content block at index %d (document %d) failed: %s"
                .formatted(contentIndex, i, e.getMessage()),
            e);
      }
    }
  }

  /**
   * Asserts that a wire-format content part (OpenAI JSON) is a text part holding exactly the handle
   * of a document that a process step downloaded from the test file ({@code test.<ext>} of the
   * served files): the content type of the file, no file name and no size (the download has no file
   * name and the in-memory document store keeps no size), and an id the agent derived. The id is
   * not a parameter: it is the hash of the identity of the document.
   *
   * @return the handle the model read
   */
  public static ParsedDocumentHandle assertDocumentHandlePart(JsonNode part, String servedFile) {
    return assertDocumentHandlePart(part, servedFile, null);
  }

  /**
   * Asserts that a wire-format content part (OpenAI JSON) is a text part holding exactly the handle
   * of a document that a process step downloaded from the test file, as {@link
   * #assertDocumentHandlePart(JsonNode, String)} does, but with the size of the document: the
   * document store of the cluster keeps the size in the metadata of a document.
   *
   * @param size the expected size, or {@code null} if the handle has none
   * @return the handle the model read
   */
  public static ParsedDocumentHandle assertDocumentHandlePart(
      JsonNode part, String servedFile, @Nullable Long size) {
    assertThat(part.path("type").asText()).as("document handle part type").isEqualTo("text");
    return assertDocumentHandleText(part.path("text").asText(), servedFile, size);
  }

  /**
   * Asserts that a text is exactly the handle of a document that a process step downloaded from the
   * test file (see {@link #assertDocumentHandlePart}), with no text before or after it.
   *
   * @return the handle the model read
   */
  public static ParsedDocumentHandle assertDocumentHandleText(String text, String servedFile) {
    return assertDocumentHandleText(text, servedFile, null);
  }

  private static ParsedDocumentHandle assertDocumentHandleText(
      String text, String servedFile, @Nullable Long size) {
    final var seen = parseDocumentHandle(text);
    assertThat(seen.id().value()).as("document id").matches("doc_[0-9a-f]{12}");
    assertThat(seen.text())
        .as("document handle text")
        .isEqualTo(renderedHandle(seen.id().value(), servedFile, size));
    assertThat(text.strip()).as("the text of the document handle part").isEqualTo(seen.text());
    return seen;
  }

  /**
   * A regular expression for the handle of a document that a process step downloaded from the test
   * file (see {@link #assertDocumentHandlePart}). It matches the whole handle as the agent writes
   * it. Only the generated id is a pattern.
   */
  public static String handleRegex(String servedFile) {
    final var placeholder = "doc_000000000000";
    final var parts = renderedHandle(placeholder, servedFile, null).split(placeholder, -1);
    return Pattern.quote(parts[0]) + "doc_[0-9a-f]{12}" + Pattern.quote(parts[1]);
  }

  private static String renderedHandle(String id, String servedFile, @Nullable Long size) {
    return HANDLE_RENDERER.text(
        new AgentDocumentHandle(AgentDocumentHandle.TYPE, id, null, mimeType(servedFile), size));
  }

  /**
   * Asserts that a wire-format content block node (OpenAI JSON) holds exactly the content of the
   * test file ({@code test.<ext>} of the served files): the text of a text file, the {@code
   * file_data} data URL of a PDF or the {@code image_url} data URL of an image.
   */
  public static void assertDocumentContentBlockJson(JsonNode block, String filename) {
    final var bytes = DocumentFlowFixtures.servedFile(filename);
    final var mimeType = mimeType(filename);
    if ("text".equals(contentBlockType(filename))) {
      assertThat(block.path("type").asText()).as("content block type for text").isEqualTo("text");
      assertThat(block.path("text").asText())
          .as("text content")
          .isEqualTo(new String(bytes, StandardCharsets.UTF_8));
      return;
    }
    final var dataUrl = "data:" + mimeType + ";base64," + Base64.getEncoder().encodeToString(bytes);
    if ("application/pdf".equals(mimeType)) {
      assertThat(block.path("type").asText()).as("content block type for PDF").isEqualTo("file");
      assertThat(block.path("file").path("file_data").asText())
          .as("PDF file_data")
          .isEqualTo(dataUrl);
    } else {
      assertThat(block.path("type").asText())
          .as("content block type for image")
          .isEqualTo("image_url");
      assertThat(block.path("image_url").path("url").asText())
          .as("image data URL")
          .isEqualTo(dataUrl);
    }
  }

  /**
   * The type of the content block that carries the content of the test file ({@code test.<ext>} of
   * the served files): {@code text} for text formats, {@code base64} for images and PDF.
   */
  public static String contentBlockType(String filename) {
    return switch (filename) {
      case "test.txt", "test.yaml", "test.csv", "test.json", "test.xml" -> "text";
      default -> "base64";
    };
  }

  /** The content type of the test file ({@code test.<ext>} of the served files). */
  public static String mimeType(String filename) {
    return switch (filename) {
      case "test.csv" -> "text/csv";
      case "test.gif" -> "image/gif";
      case "test.jpg" -> "image/jpeg";
      case "test.json" -> "application/json";
      case "test.pdf" -> "application/pdf";
      case "test.png" -> "image/png";
      case "test.txt" -> "text/plain";
      case "test.webp" -> "image/webp";
      case "test.xml" -> "application/xml";
      case "test.yaml" -> "application/yaml";
      case "unsupported.zip" -> "application/zip";
      default -> throw new IllegalArgumentException("Unknown file: " + filename);
    };
  }

  /**
   * Specification of one expected loaded document slot in the user message: the handle the earlier
   * message showed plus a content block check operating on the raw OpenAI wire-format {@link
   * JsonNode}.
   */
  public record DocumentWithContent(
      String expectedHandle, Consumer<JsonNode> contentBlockAssertion) {

    /** The document with the given handle, as an earlier message showed it. */
    public static DocumentWithContent of(
        ParsedDocumentHandle handle, Consumer<JsonNode> contentBlockAssertion) {
      return new DocumentWithContent(handle.text(), contentBlockAssertion);
    }
  }

  /**
   * The fields of a document handle the model saw.
   *
   * @param id the id of the document
   * @param fileName the file name, or {@code null} if the handle has none
   * @param contentType the content type, or {@code null} if the handle has none
   * @param size the size, or {@code null} if the handle has none
   * @param text the handle as it was rendered
   */
  public record ParsedDocumentHandle(
      AgentDocumentId id,
      @Nullable String fileName,
      @Nullable String contentType,
      @Nullable Long size,
      String text) {}

  /** The first document reference of the given kind in a serialized tool result. */
  public static JsonNode firstDocumentReference(String toolResultText, String discriminator) {
    final JsonNode root;
    try {
      root = OBJECT_MAPPER.readTree(toolResultText);
    } catch (JsonProcessingException e) {
      throw new AssertionError("Failed to parse tool result text as JSON: " + toolResultText, e);
    }
    return findDocumentReference(root, discriminator)
        .orElseThrow(() ->
            new AssertionError(
                "No '%s' document reference found in tool result text: %s"
                    .formatted(discriminator, toolResultText)));
  }

  private static Optional<JsonNode> findDocumentReference(JsonNode node, String discriminator) {
    if (node.isObject()
        && discriminator.equals(node.path(DocumentReferenceModel.DISCRIMINATOR_KEY).asText(null))) {
      return Optional.of(node);
    }
    for (var child : node) {
      final var found = findDocumentReference(child, discriminator);
      if (found.isPresent()) {
        return found;
      }
    }
    return Optional.empty();
  }
}
