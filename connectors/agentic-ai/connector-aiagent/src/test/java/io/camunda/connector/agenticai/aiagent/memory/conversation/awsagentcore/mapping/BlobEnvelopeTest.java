/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.memory.conversation.awsagentcore.mapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.runtime.test.document.TestDocumentFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.document.Document;

class BlobEnvelopeTest {

  private ObjectMapper objectMapper;

  @BeforeEach
  void setUp() {
    objectMapper = TestObjectMapperSupplier.getInstance();
  }

  @Test
  void shouldCreateToolCallsEnvelope() throws Exception {
    // given
    List<ToolCall> toolCalls =
        List.of(
            ToolCall.builder()
                .id("call-1")
                .name("search")
                .arguments(Map.of("query", "test"))
                .build());

    // when
    BlobEnvelope envelope = BlobEnvelope.forToolCalls(toolCalls, objectMapper);

    // then
    assertThat(envelope.blobType()).isEqualTo("camunda.toolCalls");
    assertThat(envelope.version()).isEqualTo(BlobEnvelope.CURRENT_VERSION);
    assertThat(envelope.is(BlobEnvelopeType.TOOL_CALLS)).isTrue();
  }

  @Test
  void shouldRoundTripToolCalls() throws Exception {
    // given
    List<ToolCall> original =
        List.of(
            ToolCall.builder()
                .id("call-1")
                .name("search")
                .arguments(Map.of("query", "test"))
                .build(),
            ToolCall.builder().id("call-2").name("fetch").arguments(Map.of()).build());

    // when
    BlobEnvelope envelope = BlobEnvelope.forToolCalls(original, objectMapper);
    Document document = envelope.toDocument(objectMapper);
    BlobEnvelope parsed = BlobEnvelope.fromDocument(document, objectMapper);
    List<ToolCall> result = parsed.parseData(new TypeReference<List<ToolCall>>() {}, objectMapper);

    // then
    assertThat(result).hasSize(2);
    assertThat(result.get(0).id()).isEqualTo("call-1");
    assertThat(result.get(0).name()).isEqualTo("search");
    assertThat(result.get(1).id()).isEqualTo("call-2");
  }

  @Test
  void shouldCreateToolCallResultsEnvelope() throws Exception {
    // given
    List<ToolCallResultContent> results =
        List.of(
            ToolCallResultContent.builder()
                .id("call-1")
                .name("search")
                .content(List.of(TextContent.textContent("Found 3 items")))
                .build());

    // when
    BlobEnvelope envelope = BlobEnvelope.forToolCallResults(results, objectMapper);

    // then
    assertThat(envelope.blobType()).isEqualTo("camunda.toolCallResults");
    assertThat(envelope.version()).isEqualTo(BlobEnvelope.CURRENT_VERSION);
    assertThat(envelope.is(BlobEnvelopeType.TOOL_CALL_RESULTS)).isTrue();
  }

  @Test
  void shouldRoundTripToolCallResults() throws Exception {
    // given
    List<ToolCallResultContent> original =
        List.of(
            ToolCallResultContent.builder()
                .id("call-1")
                .name("search")
                .content(List.of(TextContent.textContent("Found 3 items")))
                .properties(Map.of("interrupted", true, "custom", "value"))
                .build());

    // when
    BlobEnvelope envelope = BlobEnvelope.forToolCallResults(original, objectMapper);
    Document document = envelope.toDocument(objectMapper);
    BlobEnvelope parsed = BlobEnvelope.fromDocument(document, objectMapper);
    List<ToolCallResultContent> result =
        parsed.parseData(new TypeReference<List<ToolCallResultContent>>() {}, objectMapper);

    // then
    assertThat(result).hasSize(1);
    assertThat(result.get(0).id()).isEqualTo("call-1");
    assertThat(result.get(0).name()).isEqualTo("search");
    assertThat(result.get(0).content()).containsExactly(TextContent.textContent("Found 3 items"));
    assertThat(result.get(0).properties())
        .isEqualTo(Map.of("interrupted", true, "custom", "value"));
  }

  @Test
  void shouldParseCurrentVersionToolCallResultsWithoutUpcasting() throws Exception {
    // given
    List<ToolCallResultContent> original =
        List.of(
            ToolCallResultContent.builder()
                .id("call-1")
                .name("search")
                .content(List.of(TextContent.textContent("hi")))
                .build());
    BlobEnvelope envelope = BlobEnvelope.forToolCallResults(original, objectMapper);
    Document document = envelope.toDocument(objectMapper);
    BlobEnvelope parsed = BlobEnvelope.fromDocument(document, objectMapper);

    // when
    List<ToolCallResultContent> result = parsed.parseToolCallResults(objectMapper);

    // then
    assertThat(result).isEqualTo(original);
  }

  @Test
  void shouldDropTheToolCallErrorOfVersion1ToolCallResults() throws Exception {
    BlobEnvelope parsed = BlobEnvelope.fromDocument(toolCallResultsBlob(1), objectMapper);

    ToolCallResultContent result = parsed.parseToolCallResults(objectMapper).getFirst();

    assertThat(result.error()).isFalse();
    assertThat(result.properties()).isEmpty();
  }

  @Test
  void shouldKeepTheDataOfAVersion1EnvelopeWhenParsingItsToolCallResults() throws Exception {
    BlobEnvelope parsed = BlobEnvelope.fromDocument(toolCallResultsBlob(1), objectMapper);

    parsed.parseToolCallResults(objectMapper);

    assertThat(parsed.data().at("/results/0/toolCallError").asBoolean()).isTrue();
  }

  @Test
  void shouldReadTheToolCallErrorOfVersion2ToolCallResultsAsTheFlag() throws Exception {
    BlobEnvelope parsed = BlobEnvelope.fromDocument(toolCallResultsBlob(2), objectMapper);

    assertThat(parsed.parseToolCallResults(objectMapper).getFirst().error()).isTrue();
  }

  private static Document toolCallResultsBlob(int version) {
    return Document.fromString(
        """
        {"blobType": "camunda.toolCallResults", "version": %d, "results": [
          {"id": "call-1", "name": "search", "content": [{"type": "text", "text": "hi"}], "toolCallError": true}
        ]}
        """
            .formatted(version));
  }

  @Test
  void shouldCreateMessageContentEnvelope() throws Exception {
    // given
    Content content = DocumentContent.documentContent(createTestDocument());

    // when
    BlobEnvelope envelope = BlobEnvelope.forContent(content, objectMapper);

    // then
    assertThat(envelope.blobType()).isEqualTo("camunda.messageContent");
    assertThat(envelope.version()).isEqualTo(BlobEnvelope.CURRENT_VERSION);
    assertThat(envelope.is(BlobEnvelopeType.MESSAGE_CONTENT)).isTrue();
  }

  @Test
  void shouldRoundTripDocumentContent() throws Exception {
    // given
    Content original = DocumentContent.documentContent(createTestDocument());

    // when
    BlobEnvelope envelope = BlobEnvelope.forContent(original, objectMapper);
    Document document = envelope.toDocument(objectMapper);
    BlobEnvelope parsed = BlobEnvelope.fromDocument(document, objectMapper);
    Content result = parsed.parseData(Content.class, objectMapper);

    // then
    assertThat(result).isInstanceOf(DocumentContent.class);
    DocumentContent docContent = (DocumentContent) result;
    assertThat(docContent.document()).isNotNull();
  }

  @Test
  void shouldRoundTripObjectContent() throws Exception {
    // given
    Content original = ObjectContent.objectContent(Map.of("key", "value", "count", 42));

    // when
    BlobEnvelope envelope = BlobEnvelope.forContent(original, objectMapper);
    Document document = envelope.toDocument(objectMapper);
    BlobEnvelope parsed = BlobEnvelope.fromDocument(document, objectMapper);
    Content result = parsed.parseData(Content.class, objectMapper);

    // then
    assertThat(result).isInstanceOf(ObjectContent.class);
    ObjectContent objContent = (ObjectContent) result;
    @SuppressWarnings("unchecked")
    Map<String, Object> contentMap = (Map<String, Object>) objContent.content();
    assertThat(contentMap).isEqualTo(Map.of("key", "value", "count", 42));
  }

  @Test
  void shouldPreserveContentTypeDiscriminator() throws Exception {
    // given - various Content types (excluding DocumentContent which can't be deserialized from
    // mock)
    List<Content> contents =
        List.of(
            TextContent.textContent("Hello"), ObjectContent.objectContent(Map.of("key", "value")));

    // when/then - each should round-trip correctly
    for (Content original : contents) {
      BlobEnvelope envelope = BlobEnvelope.forContent(original, objectMapper);
      software.amazon.awssdk.core.document.Document document = envelope.toDocument(objectMapper);
      BlobEnvelope parsed = BlobEnvelope.fromDocument(document, objectMapper);
      Content result = parsed.parseData(Content.class, objectMapper);

      assertThat(result.getClass()).isEqualTo(original.getClass());
    }
  }

  @Test
  void shouldFailWhenBlobMissingBlobTypeField() {
    // given
    String invalidJson = "{\"version\": 1, \"toolCalls\": []}";
    Document document = Document.fromString(invalidJson);

    // when/then
    assertThatThrownBy(() -> BlobEnvelope.fromDocument(document, objectMapper))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("blobType");
  }

  @Test
  void shouldRejectBlobVersionNewerThanCurrentVersion() {
    // given
    int futureVersion = BlobEnvelope.CURRENT_VERSION + 1;
    String json =
        "{\"blobType\": \"camunda.toolCalls\", \"version\": %d, \"toolCalls\": []}"
            .formatted(futureVersion);
    Document document = Document.fromString(json);

    // when/then
    assertThatThrownBy(() -> BlobEnvelope.fromDocument(document, objectMapper))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(String.valueOf(futureVersion))
        .hasMessageContaining("newer")
        .hasMessageContaining("not supported");
  }

  @Test
  void shouldFailWhenBlobMissingVersionField() {
    // given
    String invalidJson = "{\"blobType\": \"camunda.toolCalls\", \"toolCalls\": []}";
    Document document = Document.fromString(invalidJson);

    // when/then
    assertThatThrownBy(() -> BlobEnvelope.fromDocument(document, objectMapper))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("version");
  }

  @Test
  void shouldFailWhenToolCallsEnvelopeMissingDataField() throws Exception {
    // given
    String invalidJson = "{\"blobType\": \"camunda.toolCalls\", \"version\": 1}";
    Document document = Document.fromString(invalidJson);
    BlobEnvelope envelope = BlobEnvelope.fromDocument(document, objectMapper);

    // when/then
    assertThatThrownBy(
            () -> envelope.parseData(new TypeReference<List<ToolCall>>() {}, objectMapper))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("toolCalls");
  }

  @Test
  void shouldFailWhenContentEnvelopeMissingDataField() throws Exception {
    // given
    String invalidJson = "{\"blobType\": \"camunda.messageContent\", \"version\": 1}";
    Document document = Document.fromString(invalidJson);
    BlobEnvelope envelope = BlobEnvelope.fromDocument(document, objectMapper);

    // when/then
    assertThatThrownBy(() -> envelope.parseData(Content.class, objectMapper))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("content");
  }

  @Test
  void shouldCreateMetadataEnvelope() {
    // given
    Map<String, Object> metadata = Map.of("key", "value", "count", 42);

    // when
    BlobEnvelope envelope = BlobEnvelope.forMetadata(metadata, null, objectMapper);

    // then
    assertThat(envelope.blobType()).isEqualTo("camunda.messageMetadata");
    assertThat(envelope.version()).isEqualTo(BlobEnvelope.CURRENT_VERSION);
    assertThat(envelope.is(BlobEnvelopeType.MESSAGE_METADATA)).isTrue();
  }

  @Test
  void shouldRoundTripMetadata() throws Exception {
    // given
    Map<String, Object> original = Map.of("key", "value", "count", 42);

    // when
    BlobEnvelope envelope = BlobEnvelope.forMetadata(original, null, objectMapper);
    Document document = envelope.toDocument(objectMapper);
    BlobEnvelope parsed = BlobEnvelope.fromDocument(document, objectMapper);
    @SuppressWarnings("unchecked")
    Map<String, Object> result = parsed.parseData(Map.class, objectMapper);

    // then
    assertThat(result).isEqualTo(Map.of("key", "value", "count", 42));
  }

  @Test
  void shouldIdentifyEnvelopeType() throws Exception {
    // given
    BlobEnvelope toolCallsEnv =
        BlobEnvelope.forToolCalls(
            List.of(ToolCall.builder().id("1").name("test").arguments(Map.of()).build()),
            objectMapper);
    BlobEnvelope resultsEnv =
        BlobEnvelope.forToolCallResults(
            List.of(
                ToolCallResultContent.builder()
                    .content(List.of(TextContent.textContent("test")))
                    .build()),
            objectMapper);
    BlobEnvelope contentEnv =
        BlobEnvelope.forContent(TextContent.textContent("test"), objectMapper);
    BlobEnvelope metadataEnv = BlobEnvelope.forMetadata(Map.of("key", "value"), null, objectMapper);

    // then
    assertThat(toolCallsEnv.is(BlobEnvelopeType.TOOL_CALLS)).isTrue();
    assertThat(toolCallsEnv.is(BlobEnvelopeType.TOOL_CALL_RESULTS)).isFalse();

    assertThat(resultsEnv.is(BlobEnvelopeType.TOOL_CALL_RESULTS)).isTrue();
    assertThat(resultsEnv.is(BlobEnvelopeType.TOOL_CALLS)).isFalse();

    assertThat(contentEnv.is(BlobEnvelopeType.MESSAGE_CONTENT)).isTrue();
    assertThat(contentEnv.is(BlobEnvelopeType.TOOL_CALLS)).isFalse();

    assertThat(metadataEnv.is(BlobEnvelopeType.MESSAGE_METADATA)).isTrue();
    assertThat(metadataEnv.is(BlobEnvelopeType.TOOL_CALLS)).isFalse();
  }

  private io.camunda.connector.api.document.Document createTestDocument() {
    return new TestDocumentFactory()
        .create(
            DocumentCreationRequest.from("test content".getBytes(StandardCharsets.UTF_8)).build());
  }
}
