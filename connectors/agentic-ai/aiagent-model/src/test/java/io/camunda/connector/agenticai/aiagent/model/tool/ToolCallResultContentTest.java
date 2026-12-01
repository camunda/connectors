/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.agenticai.aiagent.model.message.content.AgentDocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;

class ToolCallResultContentTest {

  private final ObjectMapper objectMapper = ConnectorsObjectMapperSupplier.getCopy();

  @Nested
  class ContentFromObject {

    @Test
    void stringContentBecomesSingleTextContent() {
      assertThat(ToolCallResultContent.contentFromObject("hello"))
          .containsExactly(TextContent.textContent("hello"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "   ")
    void nullOrBlankStringContentBecomesEmptyList(String content) {
      assertThat(ToolCallResultContent.contentFromObject(content)).isEmpty();
    }

    @Test
    void mapContentBecomesSingleObjectContentPreservingTheMap() {
      Map<String, Object> map = Map.of("key", "value", "count", 3);
      assertThat(ToolCallResultContent.contentFromObject(map))
          .containsExactly(ObjectContent.objectContent(map));
    }

    @Test
    void listContentBecomesSingleObjectContentPreservingTheList() {
      List<String> list = List.of("a", "b", "c");
      assertThat(ToolCallResultContent.contentFromObject(list))
          .containsExactly(ObjectContent.objectContent(list));
    }

    @Test
    void documentContentBecomesSingleDocumentContent() {
      // a bare Document is lifted to a first-class DocumentContent, matching every other
      // content-lift path; the native tool-result converters (not this lift) are responsible for
      // not double-sending it against the composer's synthetic <doc/> fallback message
      Document document = mock(Document.class);
      assertThat(ToolCallResultContent.contentFromObject(document))
          .containsExactly(DocumentContent.documentContent(document));
    }
  }

  @Nested
  class From {

    @Test
    void liftsToolCallResultFieldsAndContent() {
      OffsetDateTime completedAt = OffsetDateTime.parse("2026-07-02T11:55:00.522622+02:00");
      ToolCallResult toolCallResult =
          ToolCallResult.builder()
              .id("call-1")
              .name("search")
              .elementId("search-element")
              .content("Found 3 items")
              .completedAt(completedAt)
              .properties(Map.of("custom", "value"))
              .build();

      ToolCallResultContent result = ToolCallResultContent.from(toolCallResult);

      assertThat(result.id()).isEqualTo("call-1");
      assertThat(result.name()).isEqualTo("search");
      assertThat(result.elementId()).isEqualTo("search-element");
      assertThat(result.completedAt()).isEqualTo(completedAt);
      assertThat(result.properties()).isEqualTo(Map.of("custom", "value"));
      assertThat(result.content()).containsExactly(TextContent.textContent("Found 3 items"));
    }

    @Test
    void fromKeepsTheToolCallErrorOfAProcessResult() {
      ToolCallResult toolCallResult =
          ToolCallResult.builder()
              .id("call-1")
              .name("search")
              .content("failed")
              .properties(Map.of(ToolCallResult.PROPERTY_ERROR, true))
              .build();

      ToolCallResultContent result = ToolCallResultContent.from(toolCallResult);

      assertThat(result.properties()).isEqualTo(Map.of(ToolCallResult.PROPERTY_ERROR, true));
      assertThat(result.isToolCallError()).isTrue();
    }
  }

  @Nested
  class ToolCallError {

    static Stream<Arguments> notFlaggedProperties() {
      return Stream.of(
          Arguments.of("absent", Map.<String, Object>of()),
          Arguments.of("false", Map.<String, Object>of("toolCallError", false)),
          Arguments.of("the string true", Map.<String, Object>of("toolCallError", "true")),
          Arguments.of("the number 1", Map.<String, Object>of("toolCallError", 1)));
    }

    private ToolCallResultContent resultWith(Map<String, Object> properties) {
      return ToolCallResultContent.builder()
          .id("call-1")
          .content(List.of(TextContent.textContent("x")))
          .properties(properties)
          .build();
    }

    @Test
    void theBooleanTrueIsFlagged() {
      assertThat(resultWith(Map.of("toolCallError", true)).isToolCallError()).isTrue();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("notFlaggedProperties")
    void readsOnlyTheBooleanTrueAsAToolCallError(String ignored, Map<String, Object> properties) {
      assertThat(resultWith(properties).isToolCallError()).isFalse();
    }

    @Test
    void asToolCallErrorKeepsTheOtherPropertiesAndFlagsTheResult() {
      ToolCallResultContent original =
          resultWith(Map.of(ToolCallResult.PROPERTY_INTERRUPTED, true, "custom", "value"));

      ToolCallResultContent flagged = original.asToolCallError();

      assertThat(flagged.properties())
          .isEqualTo(
              Map.of(
                  ToolCallResult.PROPERTY_INTERRUPTED,
                  true,
                  "custom",
                  "value",
                  ToolCallResult.PROPERTY_ERROR,
                  true));
      assertThat(flagged.isToolCallError()).isTrue();
      assertThat(original.isToolCallError()).isFalse();
    }

    @Test
    void anUnflaggedResultSerializesWithoutAToolCallErrorKeyAndAFlaggedResultWithOneKey()
        throws Exception {
      ToolCallResultContent unflagged = resultWith(Map.of());
      ToolCallResultContent flagged = unflagged.asToolCallError();

      String unflaggedJson = objectMapper.writeValueAsString(unflagged);
      String flaggedJson = objectMapper.writeValueAsString(flagged);

      JSONAssert.assertEquals(
          "{\"id\":\"call-1\",\"content\":[{\"type\":\"text\",\"text\":\"x\"}]}",
          unflaggedJson,
          JSONCompareMode.STRICT);
      JSONAssert.assertEquals(
          "{\"id\":\"call-1\",\"content\":[{\"type\":\"text\",\"text\":\"x\"}],"
              + "\"toolCallError\":true}",
          flaggedJson,
          JSONCompareMode.STRICT);
      assertThat(flaggedJson.split("\"toolCallError\"", -1)).hasSize(2);
      assertThat(objectMapper.readValue(flaggedJson, ToolCallResultContent.class))
          .isEqualTo(flagged)
          .extracting(ToolCallResultContent::isToolCallError)
          .isEqualTo(true);
    }

    @Test
    void aResultWithATopLevelErrorAndAStringToolCallErrorLoadsAndIsNotFlagged() throws Exception {
      String json =
          """
          {
            "id": "call-1",
            "content": [{"type": "text", "text": "x"}],
            "error": "boom",
            "toolCallError": "true"
          }
          """;

      ToolCallResultContent result = objectMapper.readValue(json, ToolCallResultContent.class);

      assertThat(result.isToolCallError()).isFalse();
      assertThat(result.properties()).isEqualTo(Map.of("error", "boom", "toolCallError", "true"));
    }

    @Test
    void withDocumentsAsReferencesKeepsTheFlag() {
      Document document =
          new DocumentFactoryImpl(InMemoryDocumentStore.INSTANCE)
              .create(
                  DocumentCreationRequest.from("content".getBytes(StandardCharsets.UTF_8))
                      .contentType("text/plain")
                      .fileName("report.txt")
                      .build());
      ToolCallResultContent flagged =
          ToolCallResultContent.builder()
              .id("call-1")
              .content(List.of(DocumentContent.documentContent(document)))
              .build()
              .asToolCallError();

      ToolCallResultContent converted = flagged.withDocumentsAsReferences();

      assertThat(converted.content()).hasOnlyElementsOfType(AgentDocumentContent.class);
      assertThat(converted.isToolCallError()).isTrue();
    }
  }

  @Nested
  class ForRejectedToolCall {

    @Test
    void theRejectionIsTheContent() {
      OffsetDateTime completedAt = OffsetDateTime.parse("2026-07-02T11:55:00.522622+02:00");
      ToolCall toolCall =
          new ToolCall("call-1", "acme_unknown", Map.of())
              .withRejection("The tool 'acme_unknown' does not exist.");

      assertThat(ToolCallResultContent.forRejectedToolCall(toolCall, completedAt))
          .isEqualTo(
              ToolCallResultContent.builder()
                  .id("call-1")
                  .name("acme_unknown")
                  .content(
                      List.of(TextContent.textContent("The tool 'acme_unknown' does not exist.")))
                  .completedAt(completedAt)
                  .build()
                  .asToolCallError());
    }

    @Test
    void theResultOfARejectedCallIsFlagged() {
      ToolCall toolCall =
          new ToolCall("call-1", "acme_unknown", Map.of())
              .withRejection("The tool 'acme_unknown' does not exist.");

      ToolCallResultContent result =
          ToolCallResultContent.forRejectedToolCall(toolCall, OffsetDateTime.now());

      assertThat(result.isToolCallError()).isTrue();
    }

    @Test
    void aCallWithoutRejectionIsNotAccepted() {
      ToolCall toolCall = new ToolCall("call-1", "search", Map.of());

      assertThatThrownBy(
              () -> ToolCallResultContent.forRejectedToolCall(toolCall, OffsetDateTime.now()))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("The tool call 'call-1' is not rejected");
    }
  }

  @Nested
  class JacksonRoundTrip {

    @Test
    void newFormatContentRoundTrips() throws Exception {
      ToolCallResultContent original =
          ToolCallResultContent.builder()
              .id("call-1")
              .name("search")
              .content(List.of(TextContent.textContent("hi")))
              .build();

      String json = objectMapper.writeValueAsString(original);
      ToolCallResultContent deserialized =
          objectMapper.readValue(json, ToolCallResultContent.class);

      assertThat(deserialized).isEqualTo(original);
    }

    @Test
    void unknownTopLevelPropertyIsPreservedWhenContentIsCurrentShape() throws Exception {
      // the @JsonAnySetter mechanism for flattened 8.9 top-level properties (e.g. interrupted)
      // is independent of the content shape and must keep working once content is current-shape
      String json =
          """
          {
            "id": "call-1",
            "name": "search",
            "content": [{"type": "text", "text": "x"}],
            "interrupted": true
          }
          """;

      ToolCallResultContent deserialized =
          objectMapper.readValue(json, ToolCallResultContent.class);

      assertThat(deserialized.id()).isEqualTo("call-1");
      assertThat(deserialized.name()).isEqualTo("search");
      assertThat(deserialized.properties()).containsEntry("interrupted", true);
      assertThat(deserialized.content()).containsExactly(TextContent.textContent("x"));
    }

    @Test
    void legacyFlatContentFailsToDeserializeDirectly() {
      // ToolCallResultContent's own `content` field only binds the current structured shape now
      // (see AgentContextSchemaMigrationTest for the lift-on-read coverage of legacy shapes); a
      // legacy flat value reaching this type un-upcasted is the intended safety net firing loud
      String json = "{\"id\": \"call-1\", \"name\": \"search\", \"content\": \"x\"}";

      assertThatThrownBy(() -> objectMapper.readValue(json, ToolCallResultContent.class))
          .isInstanceOf(MismatchedInputException.class);
    }

    @Test
    void completedAtRoundTrips() throws Exception {
      OffsetDateTime completedAt = OffsetDateTime.parse("2026-07-02T11:55:00.522622+02:00");
      ToolCallResultContent original =
          ToolCallResultContent.builder()
              .id("call-1")
              .content(List.of(TextContent.textContent("done")))
              .completedAt(completedAt)
              .build();

      String json = objectMapper.writeValueAsString(original);
      ToolCallResultContent deserialized =
          objectMapper.readValue(json, ToolCallResultContent.class);

      assertThat(deserialized.completedAt()).isEqualTo(completedAt);
    }
  }

  @Nested
  class WithDocumentsAsReferences {

    private final Document document =
        new DocumentFactoryImpl(InMemoryDocumentStore.INSTANCE)
            .create(
                DocumentCreationRequest.from("content".getBytes(StandardCharsets.UTF_8))
                    .contentType("text/plain")
                    .fileName("report.txt")
                    .build());

    private ToolCallResultContent result(Content... content) {
      return ToolCallResultContent.builder()
          .id("call-1")
          .name("fetch")
          .content(List.of(content))
          .elementId("Fetch_Task")
          .completedAt(OffsetDateTime.parse("2026-07-02T11:55:00.522622+02:00"))
          .properties(Map.of("custom", "value"))
          .build();
    }

    @Test
    void aTopLevelDocumentBecomesItsReferenceWithoutASource() {
      final var converted =
          result(DocumentContent.documentContent(document)).withDocumentsAsReferences();

      assertThat(converted)
          .isEqualTo(
              result(
                  new AgentDocumentContent(
                      AgentDocumentId.of(document), DocumentDelivery.REFERENCE, null)));
    }

    @Test
    void aTopLevelDocumentKeepsTheMetadataOfItsContentBlock() {
      final var converted =
          result(new DocumentContent(document, Map.of("source", "crm")))
              .withDocumentsAsReferences();

      assertThat(converted)
          .isEqualTo(
              result(
                  new AgentDocumentContent(
                      AgentDocumentId.of(document),
                      DocumentDelivery.REFERENCE,
                      Map.of("source", "crm"))));
    }

    @Test
    void aNestedDocumentStaysADocument() {
      final var nested = ObjectContent.objectContent(Map.of("file", document));
      final var original = result(TextContent.textContent("text"), nested);

      assertThat(original.withDocumentsAsReferences()).isSameAs(original);
    }

    @Test
    void convertingTwiceGivesTheSameResult() {
      final var once =
          result(DocumentContent.documentContent(document)).withDocumentsAsReferences();

      assertThat(once.withDocumentsAsReferences()).isSameAs(once);
    }
  }
}
