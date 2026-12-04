/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.document.DocumentReference.CamundaDocumentReference;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.document.jackson.JacksonModuleDocumentSerializer;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.ExternalDocument;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.json.JSONException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.skyscreamer.jsonassert.JSONAssert;

class ToolCallConverterTest {

  private final ObjectMapper objectMapper =
      new ObjectMapper().registerModule(new JacksonModuleDocumentSerializer());
  private final ToolCallConverter toolCallConverter = new ToolCallConverterImpl(objectMapper);

  @Test
  void convertsToolCallToToolExecutionRequest() throws JSONException {
    final ToolCall toolCall =
        ToolCall.builder()
            .id("123456")
            .name("toolName")
            .arguments(Map.of("key1", "value1", "key2", 42))
            .build();

    final var request = toolCallConverter.asToolExecutionRequest(toolCall);
    assertThat(request.id()).isEqualTo("123456");
    assertThat(request.name()).isEqualTo("toolName");
    JSONAssert.assertEquals("{\"key1\":\"value1\",\"key2\":42}", request.arguments(), true);
  }

  @Test
  void throwsExceptionWhenToolCallArgumentsCannotBeSerialized() {
    final ToolCall toolCall =
        ToolCall.builder()
            .id("123456")
            .name("toolName")
            .arguments(Map.of("dummy", new DummyClass()))
            .build();

    assertThatThrownBy(() -> toolCallConverter.asToolExecutionRequest(toolCall))
        .isInstanceOf(ConnectorException.class)
        .hasMessageStartingWith("Failed to serialize tool call results for tool 'toolName'");
  }

  @Test
  void convertsToolExecutionRequestToToolCall() {
    final var toolExecutionRequest =
        ToolExecutionRequest.builder()
            .id("123456")
            .name("toolName")
            .arguments("{\"key1\":\"value1\",\"key2\":42}")
            .build();

    final ToolCall toolCall = toolCallConverter.asToolCall(toolExecutionRequest);
    assertThat(toolCall.id()).isEqualTo("123456");
    assertThat(toolCall.name()).isEqualTo("toolName");
    assertThat(toolCall.arguments()).isEqualTo(Map.of("key1", "value1", "key2", 42));
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"   "})
  void addsRandomIdIfToolExecutionRequestIdIsMissing(String id) {
    final var toolExecutionRequest =
        ToolExecutionRequest.builder()
            .id(id)
            .name("toolName")
            .arguments("{\"key\":\"value\"}")
            .build();

    final ToolCall toolCall = toolCallConverter.asToolCall(toolExecutionRequest);
    assertThat(toolCall.id()).isNotBlank();
    assertThat(UUID.fromString(toolCall.id())).isNotNull().isInstanceOf(UUID.class);
    assertThat(toolCall.name()).isEqualTo("toolName");
    assertThat(toolCall.arguments()).isEqualTo(Map.of("key", "value"));
  }

  @Test
  void convertsAToolExecutionRequestWithoutArgumentsToACallWithoutArguments() {
    final var toolExecutionRequest =
        ToolExecutionRequest.builder().id("123456").name("toolName").arguments(null).build();

    final ToolCall toolCall = toolCallConverter.asToolCall(toolExecutionRequest);

    assertThat(toolCall)
        .isEqualTo(ToolCall.builder().id("123456").name("toolName").arguments(Map.of()).build());
  }

  @Test
  void rejectsAToolExecutionRequestWhoseArgumentsAreNotValidJson() {
    final var toolExecutionRequest =
        ToolExecutionRequest.builder().id("123456").name("toolName").arguments("{{}").build();

    final ToolCall toolCall = toolCallConverter.asToolCall(toolExecutionRequest);
    assertThat(toolCall.id()).isEqualTo("123456");
    assertThat(toolCall.name()).isEqualTo("toolName");
    assertThat(toolCall.arguments()).isEmpty();
    assertThat(toolCall.rejection())
        .startsWith(
            "The arguments of this call were not a JSON object and were discarded. The tool did not"
                + " run. You sent: {{} (parser: ");
  }

  @Nested
  class AsToolExecutionResultMessage {

    private final InMemoryDocumentStore documentStore = InMemoryDocumentStore.INSTANCE;
    private final DocumentFactory documentFactory = new DocumentFactoryImpl(documentStore);

    @BeforeEach
    void setUp() {
      documentStore.clear();
    }

    @Test
    void supportsStringContentResults() {
      final var toolCallResultContent =
          ToolCallResultContent.builder()
              .id("toolId")
              .name("toolName")
              .content(List.of(TextContent.textContent("result")))
              .build();

      final var resultMessage =
          toolCallConverter.asToolExecutionResultMessage(toolCallResultContent);

      assertThat(resultMessage)
          .extracting(
              ToolExecutionResultMessage::id,
              ToolExecutionResultMessage::toolName,
              ToolExecutionResultMessage::text)
          .containsExactly("toolId", "toolName", "result");
    }

    @Test
    void supportsObjectContentResults() {
      final Map<String, Object> content = new LinkedHashMap<>();
      content.put("foo", "bar");
      content.put("list", List.of("A", "B", "C"));

      final var toolCallResultContent =
          ToolCallResultContent.builder()
              .id("toolId")
              .name("toolName")
              .content(List.of(ObjectContent.objectContent(content)))
              .build();

      final var resultMessage =
          toolCallConverter.asToolExecutionResultMessage(toolCallResultContent);

      assertThat(resultMessage)
          .extracting(
              ToolExecutionResultMessage::id,
              ToolExecutionResultMessage::toolName,
              ToolExecutionResultMessage::text)
          .containsExactly("toolId", "toolName", "{\"foo\":\"bar\",\"list\":[\"A\",\"B\",\"C\"]}");
    }

    @Test
    void serializesDocumentsAsReferencesInResults() throws JSONException {
      final var doc1 = createDocument("Hello, world!", "text/plain", "test.txt");
      final var doc2 = createDocument("<PDF CONTENT>", "application/pdf", "test.pdf");
      final var doc1Ref = (CamundaDocumentReference) doc1.reference();
      final var doc2Ref = (CamundaDocumentReference) doc2.reference();

      final var content = new LinkedHashMap<String, Object>();
      content.put("hello", "world");
      content.put("document1", doc1);
      content.put("document2", doc2);
      content.put(
          "document3",
          new ExternalDocument("https://example.com/report.pdf", "Quarterly Report", url -> null));

      final var toolCallResultContent =
          ToolCallResultContent.builder()
              .id("toolId")
              .name("toolName")
              .content(List.of(ObjectContent.objectContent(content)))
              .build();

      final var resultMessage =
          toolCallConverter.asToolExecutionResultMessage(toolCallResultContent);

      assertThat(resultMessage.id()).isEqualTo("toolId");
      assertThat(resultMessage.toolName()).isEqualTo("toolName");

      JSONAssert.assertEquals(
          """
          {
            "hello": "world",
            "document1": {
              "camunda.document.type": "camunda",
              "storeId": "in-memory",
              "documentId": "%s",
              "contentHash": "%s",
              "metadata": {
                "contentType": "text/plain",
                "fileName": "test.txt"
              }
            },
            "document2": {
              "camunda.document.type": "camunda",
              "storeId": "in-memory",
              "documentId": "%s",
              "contentHash": "%s",
              "metadata": {
                "contentType": "application/pdf",
                "fileName": "test.pdf"
              }
            },
            "document3": {
              "camunda.document.type": "external",
              "url": "https://example.com/report.pdf",
              "name": "Quarterly Report"
            }
          }
          """
              .formatted(
                  doc1Ref.getDocumentId(),
                  doc1Ref.getContentHash(),
                  doc2Ref.getDocumentId(),
                  doc2Ref.getContentHash()),
          resultMessage.text(),
          true);
    }

    @Test
    void defaultsIdAndToolNameToEmptyIfMissing() {
      final var toolCallResultContent =
          ToolCallResultContent.builder()
              .content(List.of(TextContent.textContent("result")))
              .build();

      final var resultMessage =
          toolCallConverter.asToolExecutionResultMessage(toolCallResultContent);

      assertThat(resultMessage)
          .extracting(
              ToolExecutionResultMessage::id,
              ToolExecutionResultMessage::toolName,
              ToolExecutionResultMessage::text)
          .containsExactly("", "", "result");
    }

    @Test
    void defaultsIdAndToolNameToEmptyIfNull() {
      final var toolCallResultContent =
          ToolCallResultContent.builder()
              .id(null)
              .name(null)
              .content(List.of(TextContent.textContent("result")))
              .build();

      final var resultMessage =
          toolCallConverter.asToolExecutionResultMessage(toolCallResultContent);

      assertThat(resultMessage)
          .extracting(
              ToolExecutionResultMessage::id,
              ToolExecutionResultMessage::toolName,
              ToolExecutionResultMessage::text)
          .containsExactly("", "", "result");
    }

    @Test
    void throwsExceptionWhenContentCannotBeSerialized() {
      final var toolCallResultContent =
          ToolCallResultContent.builder()
              .id("toolId")
              .name("toolName")
              .content(List.of(ObjectContent.objectContent(new DummyClass())))
              .build();

      assertThatThrownBy(
              () -> toolCallConverter.asToolExecutionResultMessage(toolCallResultContent))
          .isInstanceOf(ConnectorException.class)
          .hasMessageStartingWith(
              "Failed to convert result of tool call 'toolName' to string: No serializer found for class %s and no properties discovered to create BeanSerializer"
                  .formatted(DummyClass.class.getName()));
    }

    @Test
    void emptyContentListReturnsNoResultMessage() {
      final var toolCallResultContent =
          ToolCallResultContent.builder().id("toolId").name("toolName").content(List.of()).build();

      final var resultMessage =
          toolCallConverter.asToolExecutionResultMessage(toolCallResultContent);

      assertThat(resultMessage)
          .extracting(
              ToolExecutionResultMessage::id,
              ToolExecutionResultMessage::toolName,
              ToolExecutionResultMessage::text)
          .containsExactly(
              "toolId", "toolName", "Tool execution succeeded, but returned no result.");
    }

    private Document createDocument(String content, String contentType, String filename) {
      return documentFactory.create(
          DocumentCreationRequest.from(content.getBytes(StandardCharsets.UTF_8))
              .contentType(contentType)
              .fileName(filename)
              .build());
    }
  }

  private static class DummyClass {}
}
