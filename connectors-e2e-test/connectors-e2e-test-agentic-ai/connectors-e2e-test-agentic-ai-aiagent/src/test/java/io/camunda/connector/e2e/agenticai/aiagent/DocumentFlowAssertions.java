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

import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures.DOWNLOAD_CALL_ID;
import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures.FINAL_TEXT;
import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures.GET_AGAIN_CALL_ID;
import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures.GET_CALL_ID;
import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures.RETURN_CALL_ID;
import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures.UPLOAD_CALL_ID;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolCallResultDocumentAssertions.assertDocumentContentUserMessage;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolCallResultDocumentAssertions.parseDocumentHandle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.client.CamundaClient;
import io.camunda.client.api.command.AgentInstanceDocumentHandle;
import io.camunda.client.api.command.AgentInstanceHistoryContent;
import io.camunda.client.api.command.AgentInstanceHistoryToolCall;
import io.camunda.client.api.search.enums.AgentInstanceDocumentDelivery;
import io.camunda.client.api.search.enums.AgentInstanceHistoryRole;
import io.camunda.client.api.search.response.AgentInstanceHistory;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.e2e.agenticai.aiagent.ToolCallResultDocumentAssertions.DocumentWithContent;
import io.camunda.connector.e2e.agenticai.aiagent.ToolCallResultDocumentAssertions.ParsedDocumentHandle;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsRecordedConversation;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.spi.RecordedChatRequest;
import io.camunda.connector.e2e.agenticai.assertj.AgentInstanceEngineVerifier;
import io.camunda.connector.runtime.core.document.CamundaDocumentReferenceImpl;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import org.json.JSONException;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;

/** Assertions on the document flow that hold for every scenario and every model provider. */
public final class DocumentFlowAssertions {

  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

  /** The turns of the load flow, by position. */
  private static final int DOWNLOAD = 0;

  private static final int FIRST_LOAD = 1;
  private static final int SECOND_LOAD = 2;
  private static final int UPLOAD = 3;

  /** The text of the result of {@code c8__load_document}, before the handle of the document. */
  private static final String LOAD_RESULT_TEXT = "The content of the document follows.";

  private DocumentFlowAssertions() {}

  /**
   * Asserts the requests of the flow download, {@code c8__load_document}, {@code c8__load_document}
   * again, upload, final answer: the download shows the handle only, every load answers with its
   * text and the handle and adds the content in a message after its tool result, and the upload
   * receives the id.
   *
   * @param requests the recorded requests of the five turns
   * @param contentBlockAssertion the check of the wire form of the document content
   */
  public static void assertContentLoadedTwiceAndPassedByIdFlow(
      List<OpenAiCompletionsRecordedConversation.RecordedChatRequest> requests,
      Consumer<JsonNode> contentBlockAssertion)
      throws JSONException {
    // the download shows the handle only
    final var afterDownload = messagesAfter(requests, DOWNLOAD);
    assertThat(afterDownload)
        .extracting(m -> m.role())
        .containsExactly("system", "user", "assistant", "tool");
    assertThat(afterDownload.getLast().toolCallId()).isEqualTo(DOWNLOAD_CALL_ID);
    final var handle = parseDocumentHandle(afterDownload.getLast().content());

    // the first load: the tool result with the handle, then the message with the handle and the
    // content
    final var afterFirstLoad = messagesAfter(requests, FIRST_LOAD);
    assertThat(afterFirstLoad)
        .extracting(m -> m.role())
        .containsExactly("system", "user", "assistant", "tool", "assistant", "tool", "user");
    final var firstLoadResult = afterFirstLoad.get(afterFirstLoad.size() - 2);
    assertThat(firstLoadResult.toolCallId()).isEqualTo(GET_CALL_ID);
    assertThat(firstLoadResult.content()).isEqualTo(LOAD_RESULT_TEXT + "\n" + handle.text());
    assertDocumentContentUserMessage(
        afterFirstLoad.getLast(), DocumentWithContent.of(handle, contentBlockAssertion));

    // the second load adds the content again: the tool result, then the message with the handle
    // and the content
    final var afterSecondLoad = messagesAfter(requests, SECOND_LOAD);
    assertThat(afterSecondLoad)
        .extracting(m -> m.role())
        .containsExactly(
            "system",
            "user",
            "assistant",
            "tool",
            "assistant",
            "tool",
            "user",
            "assistant",
            "tool",
            "user");
    final var secondLoadResult = afterSecondLoad.get(afterSecondLoad.size() - 2);
    assertThat(secondLoadResult.toolCallId()).isEqualTo(GET_AGAIN_CALL_ID);
    assertThat(secondLoadResult.content()).isEqualTo(LOAD_RESULT_TEXT + "\n" + handle.text());
    assertDocumentContentUserMessage(
        afterSecondLoad.getLast(), DocumentWithContent.of(handle, contentBlockAssertion));

    // the tool received the id
    final var afterUpload = messagesAfter(requests, UPLOAD);
    assertThat(afterUpload)
        .extracting(m -> m.role())
        .containsExactly(
            "system",
            "user",
            "assistant",
            "tool",
            "assistant",
            "tool",
            "user",
            "assistant",
            "tool",
            "user",
            "assistant",
            "tool");
    assertThat(afterUpload.getLast().toolCallId()).isEqualTo(UPLOAD_CALL_ID);
    JSONAssert.assertEquals(
        "{\"status\":200}", afterUpload.getLast().content(), JSONCompareMode.STRICT);
  }

  /**
   * Asserts that the committed history of the agent instance shows the result of the download tool
   * as the model read it: the object with the handle of the document nested in it, followed by the
   * document once.
   */
  public static void assertDownloadResultInHistory(
      CamundaClient client,
      long agentInstanceKey,
      List<OpenAiCompletionsRecordedConversation.RecordedChatRequest> requests)
      throws Exception {
    final var history = awaitCommittedHistory(client, agentInstanceKey, FINAL_TEXT);
    final var downloaded =
        history.stream()
            .filter(item -> item.getRole() == AgentInstanceHistoryRole.TOOL_RESULT)
            .filter(item -> DOWNLOAD_CALL_ID.equals(item.getToolCalls().getFirst().getToolCallId()))
            .findFirst()
            .orElseThrow();
    final var resultTheModelRead =
        OBJECT_MAPPER.readTree(messagesAfter(requests, DOWNLOAD).getLast().content());

    assertThat(downloaded.getContent()).hasSize(2);
    assertThat(downloaded.getContent().get(0))
        .isInstanceOfSatisfying(
            AgentInstanceHistoryContent.ObjectContent.class,
            object -> {
              final JsonNode reported = OBJECT_MAPPER.valueToTree(object.getObject());
              assertThat(reported).isEqualTo(resultTheModelRead);
            });
    // The document block is the document whose handle the model read, with the delivery reference
    final var handle = parseDocumentHandle(messagesAfter(requests, DOWNLOAD).getLast().content());
    assertDocumentBlock(
        downloaded.getContent().get(1), handle, AgentInstanceDocumentDelivery.REFERENCE);
  }

  /**
   * Asserts the typed document blocks and the argument documents of the committed history of the
   * load flow (download, {@code c8__load_document}, {@code c8__load_document} again, upload): the
   * result of the download and of each load show the document with the delivery {@code REFERENCE},
   * the content that each load adds is a derived user item with the delivery {@code CONTENT}, and
   * the calls that took the handle in their arguments (each load and the upload) list the document
   * as an argument document, in the assistant item and in their result item. The result of the
   * upload shows only what the tool returned. Every handle has the type and the id of the handle
   * that the model read.
   */
  public static void assertDocumentBlocksOfTheLoadFlowInHistory(
      CamundaClient client,
      long agentInstanceKey,
      List<OpenAiCompletionsRecordedConversation.RecordedChatRequest> requests)
      throws Exception {
    final var history = awaitCommittedHistory(client, agentInstanceKey, FINAL_TEXT);
    final var handle = parseDocumentHandle(messagesAfter(requests, DOWNLOAD).getLast().content());

    final var download = toolResultOf(history, DOWNLOAD_CALL_ID);
    assertThat(blockKinds(download.getContent())).containsExactly("object", "document");
    assertDocumentBlock(
        download.getContent().get(1), handle, AgentInstanceDocumentDelivery.REFERENCE);
    assertNoArgumentDocuments(download.getToolCalls().getFirst());
    assertNoArgumentDocuments(toolCallOfAssistant(history, DOWNLOAD_CALL_ID));

    for (final var loadCallId : List.of(GET_CALL_ID, GET_AGAIN_CALL_ID)) {
      final var load = toolResultOf(history, loadCallId);
      assertThat(blockKinds(load.getContent())).containsExactly("text", "object", "document");
      assertDocumentBlock(
          load.getContent().get(2), handle, AgentInstanceDocumentDelivery.REFERENCE);
      assertArgumentDocument(load.getToolCalls().getFirst(), handle);
      assertArgumentDocument(toolCallOfAssistant(history, loadCallId), handle);
    }

    final var upload = toolResultOf(history, UPLOAD_CALL_ID);
    assertThat(blockKinds(upload.getContent())).containsExactly("object");
    assertArgumentDocument(upload.getToolCalls().getFirst(), handle);
    assertArgumentDocument(toolCallOfAssistant(history, UPLOAD_CALL_ID), handle);

    // the content that each load added: one derived user item with the preamble, the handle and the
    // document with the delivery content
    final var derived =
        history.stream()
            .filter(item -> item.getRole() == AgentInstanceHistoryRole.USER)
            .filter(item -> blockKinds(item.getContent()).contains("document"))
            .toList();
    assertThat(derived).hasSize(2);
    for (final var item : derived) {
      assertThat(blockKinds(item.getContent())).containsExactly("text", "object", "document");
      assertDocumentBlock(item.getContent().get(2), handle, AgentInstanceDocumentDelivery.CONTENT);
    }
  }

  /**
   * Asserts the typed document blocks and the argument documents of the committed history of the
   * round trip (download, upload, {@code c8__return_document}): the result of the download shows
   * the document with the delivery {@code REFERENCE}, and the upload and the return, which took the
   * handle in their arguments, list the document as an argument document, in the assistant item and
   * in their result item, and have no document block in their result.
   */
  public static void assertDocumentBlocksOfTheRoundTripInHistory(
      CamundaClient client, long agentInstanceKey, ParsedDocumentHandle handle) throws Exception {
    final var history = awaitCommittedHistory(client, agentInstanceKey, FINAL_TEXT);

    final var download = toolResultOf(history, DOWNLOAD_CALL_ID);
    assertThat(blockKinds(download.getContent())).containsExactly("object", "document");
    assertDocumentBlock(
        download.getContent().get(1), handle, AgentInstanceDocumentDelivery.REFERENCE);
    assertNoArgumentDocuments(download.getToolCalls().getFirst());

    final var upload = toolResultOf(history, UPLOAD_CALL_ID);
    assertThat(blockKinds(upload.getContent())).containsExactly("object");
    assertArgumentDocument(upload.getToolCalls().getFirst(), handle);
    assertArgumentDocument(toolCallOfAssistant(history, UPLOAD_CALL_ID), handle);

    final var returned = toolResultOf(history, RETURN_CALL_ID);
    assertThat(blockKinds(returned.getContent())).containsExactly("text");
    assertArgumentDocument(returned.getToolCalls().getFirst(), handle);
    assertArgumentDocument(toolCallOfAssistant(history, RETURN_CALL_ID), handle);
  }

  private static AgentInstanceHistory toolResultOf(
      List<AgentInstanceHistory> history, String toolCallId) {
    return history.stream()
        .filter(item -> item.getRole() == AgentInstanceHistoryRole.TOOL_RESULT)
        .filter(item -> toolCallId.equals(item.getToolCalls().getFirst().getToolCallId()))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no committed tool result of call " + toolCallId));
  }

  /** The entry of the call in the assistant item that issued it. */
  private static AgentInstanceHistoryToolCall toolCallOfAssistant(
      List<AgentInstanceHistory> history, String toolCallId) {
    return history.stream()
        .filter(item -> item.getRole() == AgentInstanceHistoryRole.ASSISTANT)
        .filter(item -> item.getToolCalls() != null)
        .flatMap(item -> item.getToolCalls().stream())
        .filter(toolCall -> toolCallId.equals(toolCall.getToolCallId()))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no committed assistant call " + toolCallId));
  }

  /** The kind of each block: {@code text}, {@code object} or {@code document}. */
  private static List<String> blockKinds(List<AgentInstanceHistoryContent> content) {
    return content.stream()
        .map(block ->
            switch (block) {
              case AgentInstanceHistoryContent.TextContent ignored -> "text";
              case AgentInstanceHistoryContent.ObjectContent ignored -> "object";
              case AgentInstanceHistoryContent.DocumentContent ignored -> "document";
              default -> block.getContentType();
            })
        .toList();
  }

  /**
   * Asserts that the block is the document of the handle that the model read, with the delivery and
   * with the type and the id of that handle.
   */
  private static void assertDocumentBlock(
      AgentInstanceHistoryContent block,
      ParsedDocumentHandle handle,
      AgentInstanceDocumentDelivery delivery) {
    assertThat(block).isInstanceOf(AgentInstanceHistoryContent.DocumentContent.class);
    final var documentBlock = (AgentInstanceHistoryContent.DocumentContent) block;
    assertThat(agentDocumentIdOf(documentBlock)).isEqualTo(handle.id());
    assertThat(documentBlock.getDelivery()).isEqualTo(delivery);
    assertHandle(documentBlock.getHandle(), handle);
  }

  /** Asserts that the call has the one argument document of the handle that the model read. */
  private static void assertArgumentDocument(
      AgentInstanceHistoryToolCall toolCall, ParsedDocumentHandle handle) {
    assertThat(toolCall.getArgumentDocuments())
        .singleElement()
        .satisfies(argumentDocument -> {
          assertHandle(argumentDocument.getHandle(), handle);
          final var reference = argumentDocument.getDocumentReference();
          assertThat(
                  AgentDocumentId.of(
                      new CamundaDocumentReferenceImpl(
                          reference.getStoreId(),
                          reference.getDocumentId(),
                          reference.getContentHash(),
                          null)))
              .isEqualTo(handle.id());
        });
  }

  private static void assertNoArgumentDocuments(AgentInstanceHistoryToolCall toolCall) {
    final var argumentDocuments = toolCall.getArgumentDocuments();
    assertThat(argumentDocuments == null ? List.of() : argumentDocuments).isEmpty();
  }

  private static void assertHandle(
      AgentInstanceDocumentHandle historyHandle, ParsedDocumentHandle handle) {
    assertThat(historyHandle.getType()).isEqualTo(AgentDocumentHandle.TYPE);
    assertThat(historyHandle.getId()).isEqualTo(handle.id().value());
  }

  /** The id the agent gives the document of a history document block. */
  public static AgentDocumentId agentDocumentIdOf(
      AgentInstanceHistoryContent.DocumentContent documentBlock) {
    final var reference = documentBlock.getDocumentReference();
    return AgentDocumentId.of(
        new CamundaDocumentReferenceImpl(
            reference.getStoreId(), reference.getDocumentId(), reference.getContentHash(), null));
  }

  /**
   * The committed history of the agent instance once it holds the final answer of the model.
   *
   * @param finalText the text of the final answer of the model
   */
  public static List<AgentInstanceHistory> awaitCommittedHistory(
      CamundaClient client, long agentInstanceKey, String finalText) {
    return await()
        .alias("committed agent instance history")
        .atMost(Duration.ofSeconds(30))
        .ignoreExceptions()
        .until(
            () -> AgentInstanceEngineVerifier.committedHistory(client, agentInstanceKey),
            items ->
                items.stream()
                    .anyMatch(item ->
                        item.getRole() == AgentInstanceHistoryRole.ASSISTANT
                            && item.getContent().stream()
                                .anyMatch(block ->
                                    block instanceof AgentInstanceHistoryContent.TextContent text
                                        && finalText.equals(text.getText()))));
  }

  /** The messages of the request that carries the result of the turn. */
  private static List<OpenAiCompletionsRecordedConversation.RecordedMessage> messagesAfter(
      List<OpenAiCompletionsRecordedConversation.RecordedChatRequest> requests, int turn) {
    return requests.get(turn + 1).messages();
  }

  /**
   * Asserts that no request sent to the model carries a document reference field. The model only
   * ever sees document ids, never store ids or content hashes. No tool schema of the requests
   * carries the document marker either: the model provider only knows standard JSON schema types
   * and formats.
   */
  public static void assertNoDocumentInternalsInLlmRequests(List<RecordedChatRequest> requests) {
    assertThat(requests).as("recorded LLM requests").isNotEmpty();
    for (int i = 0; i < requests.size(); i++) {
      final var requestNumber = i + 1;
      final var request = requests.get(i);
      assertThat(request.rawBody())
          .as("LLM request %d", requestNumber)
          .doesNotContain("storeId", "contentHash", "camunda.document.type");
      request
          .toolDefinitions()
          .forEach(tool -> {
            final var schema = OBJECT_MAPPER.valueToTree(tool.inputSchema());
            assertThat(schemaTypes(schema))
                .as("schema types of tool '%s' in LLM request %d", tool.name(), requestNumber)
                .doesNotContain("document");
            assertThat(schema.toString())
                .as("schema of tool '%s' in LLM request %d", tool.name(), requestNumber)
                .doesNotContain("camunda-document-id");
          });
    }
  }

  private static List<String> schemaTypes(JsonNode schema) {
    return schema.findValues("type").stream().map(JsonNode::asText).toList();
  }
}
