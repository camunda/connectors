/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.aiagent.model.message.content.TextContent.textContent;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.JsonNode;
import io.camunda.connector.agenticai.aiagent.agentinstance.AgentInstanceHistoryMapper;
import io.camunda.connector.agenticai.aiagent.agentinstance.AgentInstanceHistoryMapper.InputHistoryItem;
import io.camunda.connector.agenticai.aiagent.agentinstance.HistoryDocumentBlock;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolCallEffect;
import io.camunda.connector.agenticai.aiagent.conversation.AgentInput.UserPrompt;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentState;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentMarker;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistry;
import io.camunda.connector.agenticai.testutil.TestAgentFeatures;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentReference.CamundaDocumentReference;
import io.camunda.connector.document.jackson.DocumentReferenceModel.CamundaDocumentMetadataModel;
import io.camunda.connector.document.jackson.DocumentReferenceModel.CamundaDocumentReferenceModel;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/**
 * The history view of an agent instance that tracks its documents: the deferred completion and the
 * start of the turn write the same item for a result, and every item keeps the history contract.
 */
class DocumentHistoryViewTest {

  private static final OffsetDateTime COMPLETED_AT = OffsetDateTime.parse("2026-11-30T10:00:00Z");
  private static final ToolCall FIRST_CALL = new ToolCall("call-1", "search", Map.of());
  private static final ToolCall SECOND_CALL = new ToolCall("call-2", "fetch", Map.of());
  private static final Map<String, ToolCall> CALLS =
      Map.of(FIRST_CALL.id(), FIRST_CALL, SECOND_CALL.id(), SECOND_CALL);

  private final Document known = TestDocuments.createDocument("known", "known.txt");
  private final Document prompt = TestDocuments.createDocument("prompt", "prompt.txt");
  private final Document event = TestDocuments.createDocument("event", "event.txt");
  private final Document otherEvent = TestDocuments.createDocument("other", "other.txt");
  private final AgentContext context =
      AgentContext.builder()
          .state(AgentState.READY)
          .features(TestAgentFeatures.DOCUMENT_REFERENCES_ON)
          .build()
          .withDocuments(
              AgentDocuments.empty()
                  .register(
                      List.of(
                          AgentDocument.of(
                              known, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID)))));
  private final DocumentHandling handling =
      TestDocuments.documentHandlingResolver().resolve(context);
  private final AgentInstanceHistoryMapper mapper =
      new AgentInstanceHistoryMapper(mock(GatewayToolHandlerRegistry.class));

  private static ToolCallResult raw(ToolCall call, Object content) {
    return ToolCallResult.builder()
        .id(call.id())
        .name(call.name())
        .content(content)
        .completedAt(COMPLETED_AT)
        .build();
  }

  /** The history item of a result written by a deferred completion of the job. */
  private InputHistoryItem deferredItem(ToolCallResult arrived) {
    final var entry = handling.processToolCallEntry(arrived);
    final var view =
        handling.historyViewOfArrivedResults(
            List.of(entry.result()),
            entry.documents().documents(),
            context,
            TestDocuments.documentFactory());
    return mapper
        .inputHistoryItems(
            ToolCallResultMessage.builder().results(view).build(), CALLS, Map.of(), COMPLETED_AT)
        .getFirst();
  }

  /** The history items of the start of the turn that follows the complete batch. */
  private List<InputHistoryItem> turnStartItems(ToolCallResult... results) {
    final var batch =
        ToolCallBatch.of(List.of(FIRST_CALL, SECOND_CALL))
            .withEntries(
                List.of(results).stream()
                    .map(result -> handling.processToolCallEntry(result))
                    .toList());
    final var input =
        new ToolCallResultsInputBuilder()
            .toolCallResultsInput(context.documents(), batch, handling);
    final var view =
        handling.historyView(
            input.messages(),
            input.agentContextWithDocuments(context),
            TestDocuments.documentFactory());
    final var items = new ArrayList<InputHistoryItem>();
    view.forEach(
        message -> items.addAll(mapper.inputHistoryItems(message, CALLS, Map.of(), COMPLETED_AT)));
    return items;
  }

  private static InputHistoryItem itemOf(List<InputHistoryItem> items, String historyItemId) {
    return items.stream()
        .filter(item -> item.historyItemId().equals(historyItemId))
        .findFirst()
        .orElseThrow();
  }

  @Test
  void theDeferredItemOfAResultEqualsTheItemOfTheTurnStartAlsoForADocumentNewInTheResult() {
    final var fresh = TestDocuments.createDocument("fresh", "fresh.txt");
    final var first =
        raw(FIRST_CALL, Map.of("found", List.of(Map.of("file", fresh), Map.of("file", known))));
    final var second = raw(SECOND_CALL, fresh);

    for (final var arrived : List.of(first, second)) {
      final var deferred = deferredItem(arrived);
      final var id = arrived.id();
      assertThat(id).isNotNull();
      final var atTurnStart = itemOf(turnStartItems(first, second), id);

      assertThat(deferred).usingRecursiveComparison().isEqualTo(atTurnStart);
      // the new document gets its full handle and its document block
      assertThat(documentBlockIds(deferred)).contains(AgentDocumentId.of(fresh).value());
    }
  }

  @Test
  void aDocumentNewInTheBatchWithOtherMetadataInALaterCallShowsItsOwnMetadataInTheDeferredItem() {
    final var fresh = TestDocuments.createDocument("fresh", "fresh.txt");
    final var reference = (CamundaDocumentReference) fresh.reference();
    final var renamed =
        TestDocuments.documentFactory()
            .resolve(
                new CamundaDocumentReferenceModel(
                    reference.getStoreId(),
                    reference.getDocumentId(),
                    reference.getContentHash(),
                    new CamundaDocumentMetadataModel(
                        "text/plain", null, null, "renamed.txt", null, null, null)));
    final var first = raw(FIRST_CALL, fresh);
    final var second = raw(SECOND_CALL, renamed);

    // the second call completes first: its deferred item shows the metadata it returned, while
    // the model and the turn start read the first one in call order
    assertThat(handleObjects(deferredItem(second)))
        .extracting(handle -> handle.get("fileName").asText())
        .containsExactly("renamed.txt");
    assertThat(handleObjects(itemOf(turnStartItems(first, second), SECOND_CALL.id())))
        .extracting(handle -> handle.get("fileName").asText())
        .containsExactly("fresh.txt");
  }

  /**
   * The messages of a turn with documents in every place: the user prompt with the delivery {@code
   * content}, an event with a document twice and marker-shaped data, and the result of a call that
   * asks for the content of a known document.
   */
  private Turn turnWithDocuments() {
    final var promptContent =
        handling.userPromptDocuments(
            new UserPrompt("see", List.of(prompt, prompt), DocumentDelivery.CONTENT),
            TestDocuments.MESSAGE_ID);
    // the event holds two documents in one block, the first one twice
    final var eventData = new LinkedHashMap<String, Object>();
    eventData.put("file", event);
    eventData.put("both", List.of(otherEvent, event));
    eventData.put("foreign", Map.of("type", AgentDocumentMarker.TYPE, "id", "doc_000000000000"));
    final var eventContent =
        handling.eventContent(
            ToolCallResult.builder().content(eventData).build(), TestDocuments.MESSAGE_ID);
    final var loadResult =
        ToolCallResultContent.builder()
            .id(FIRST_CALL.id())
            .name(FIRST_CALL.name())
            .content(List.of(textContent("loaded")))
            .completedAt(COMPLETED_AT)
            .build();
    final var batch =
        ToolCallBatch.of(List.of(FIRST_CALL))
            .withEntries(
                List.of(
                    handling.runtimeToolCallEntry(
                        loadResult,
                        List.of(ToolCallEffect.addDocumentContent(AgentDocumentId.of(known))))));
    final var resultInput =
        new ToolCallResultsInputBuilder()
            .toolCallResultsInput(context.documents(), batch, handling);
    final var messages = new ArrayList<Message>();
    messages.add(UserMessage.builder().content(promptContent.content()).build());
    messages.add(UserMessage.builder().content(eventContent.content()).build());
    messages.addAll(resultInput.messages());
    return new Turn(
        messages,
        context.withDocuments(
            context
                .documents()
                .register(promptContent.documents())
                .register(eventContent.documents())));
  }

  /** The input messages of a turn and the agent context with their documents registered. */
  private record Turn(List<Message> messages, AgentContext registered) {}

  @Test
  void everyHandleOfAHistoryItemHasOneDocumentBlockInTheOrderOfItsBlockAndNoItemHoldsAMarker() {
    final var turn = turnWithDocuments();

    final var view =
        handling.historyView(turn.messages(), turn.registered(), TestDocuments.documentFactory());

    final var items = new ArrayList<InputHistoryItem>();
    view.forEach(
        message -> items.addAll(mapper.inputHistoryItems(message, CALLS, Map.of(), COMPLETED_AT)));
    // the user prompt, the event, the tool result and the derived message with the content
    assertThat(items).hasSize(4);
    final var markerShaped = new ArrayList<JsonNode>();
    for (final var item : items) {
      collectMarkerShaped(
          TestObjectMapperSupplier.INSTANCE.valueToTree(item.content()), markerShaped);
      assertThat(handleObjects(item)).isNotEmpty();
      assertThat(documentBlockIds(item))
          .containsExactlyInAnyOrderElementsOf(
              handleObjects(item).stream()
                  .map(handle -> handle.get("id").asText())
                  .distinct()
                  .toList())
          .doesNotHaveDuplicates();
      assertDocumentBlocksFollowTheirBlock(item);
    }
    // the event: one document block per document, in the order of their first handle
    assertThat(documentBlockIds(items.get(1)))
        .containsExactly(AgentDocumentId.of(event).value(), AgentDocumentId.of(otherEvent).value());
    // the only marker-shaped object is the data of the event, never a marker of the agent
    assertThat(markerShaped)
        .singleElement()
        .satisfies(node -> assertThat(node.get("id").asText()).isEqualTo("doc_000000000000"));
  }

  @Test
  void theExpansionAndTheHistoryViewShowTheSameHandlesForTheSameMessages() {
    final var turn = turnWithDocuments();

    final var expanded =
        handling
            .forModel(
                new ConversationSnapshot(turn.messages(), List.of()),
                turn.registered(),
                TestDocuments.documentFactory())
            .messages();
    final var view =
        handling.historyView(turn.messages(), turn.registered(), TestDocuments.documentFactory());

    assertThat(expanded).hasSameSizeAs(view);
    for (int i = 0; i < view.size(); i++) {
      assertThat(handleIdsOf(expanded.get(i)))
          .as("handle ids of message %d", i)
          .isNotEmpty()
          .isEqualTo(handleIdsOf(view.get(i)));
    }
  }

  /**
   * The ids of the handles of a message in the order of their blocks: in a block of text that is a
   * handle and at any depth of an object block.
   */
  private static List<String> handleIdsOf(Message message) {
    final List<Content> contents =
        switch (message) {
          case UserMessage userMessage -> userMessage.content();
          case ToolCallResultMessage resultMessage ->
              resultMessage.results().stream()
                  .flatMap(result -> result.content().stream())
                  .toList();
          default -> List.of();
        };
    final var handles = new ArrayList<JsonNode>();
    for (final var content : contents) {
      switch (content) {
        case TextContent text when text.text().startsWith("{") -> {
          try {
            collectHandles(TestObjectMapperSupplier.INSTANCE.readTree(text.text()), handles);
          } catch (Exception e) {
            // a text that is not JSON holds no handle
          }
        }
        case ObjectContent object ->
            collectHandles(
                TestObjectMapperSupplier.INSTANCE.valueToTree(object.content()), handles);
        default -> {}
      }
    }
    return handles.stream().map(handle -> handle.get("id").asText()).toList();
  }

  /**
   * Asserts that each object block of the item that holds handles is followed by the document
   * blocks of its documents, one per document, in the order of their first handle in that block.
   */
  private void assertDocumentBlocksFollowTheirBlock(InputHistoryItem item) {
    final var content = item.content();
    for (int i = 0; i < content.size(); i++) {
      if (content.get(i)
          instanceof
          io.camunda.client.api.command.AgentInstanceHistoryContent.ObjectContent object) {
        final var handles = new ArrayList<JsonNode>();
        collectHandles(TestObjectMapperSupplier.INSTANCE.valueToTree(object.getObject()), handles);
        final var following = new ArrayList<String>();
        for (int j = i + 1;
            j < content.size()
                && content.get(j)
                    instanceof
                    io.camunda.client.api.command.AgentInstanceHistoryContent.DocumentContent;
            j++) {
          following.add(
              agentDocumentIdOfBlock(
                  TestObjectMapperSupplier.INSTANCE.valueToTree(content.get(j))));
        }
        assertThat(following)
            .as("document blocks after block %d", i)
            .containsExactlyElementsOf(
                handles.stream().map(handle -> handle.get("id").asText()).distinct().toList());
      }
    }
  }

  // ---- the typed document blocks: handle and delivery of each block

  private static String idOf(Document document) {
    return AgentDocumentId.of(document).value();
  }

  /**
   * The blocks as the view shows them: {@code object} and {@code text} for a block of that kind,
   * and {@code document <id> <delivery>} for a document block. The handle of each document block is
   * the handle of its document.
   */
  private static List<String> blocksOf(List<Content> content) {
    final var blocks = new ArrayList<String>();
    for (final var block : content) {
      switch (block) {
        case DocumentContent document -> {
          final var id = idOf(document.document());
          assertThat(HistoryDocumentBlock.handleOf(document))
              .hasValueSatisfying(handle -> assertThat(handle.id()).isEqualTo(id));
          blocks.add(
              "document %s %s"
                  .formatted(
                      id, HistoryDocumentBlock.deliveryOf(document).map(Enum::name).orElse("-")));
        }
        case ObjectContent ignored -> blocks.add("object");
        case TextContent ignored -> blocks.add("text");
        default -> blocks.add("other");
      }
    }
    return blocks;
  }

  private static String documentBlock(Document document, HistoryDocumentBlock.Delivery delivery) {
    return "document %s %s".formatted(idOf(document), delivery.name());
  }

  private static List<Content> contentOf(Message message) {
    return switch (message) {
      case UserMessage userMessage -> userMessage.content();
      case ToolCallResultMessage resultMessage ->
          resultMessage.results().stream().flatMap(result -> result.content().stream()).toList();
      default -> throw new IllegalArgumentException("No content: " + message);
    };
  }

  /** The history view of the results of {@code calls} at the start of the turn that follows. */
  private List<ToolCallResultContent> turnStartView(
      List<ToolCall> calls, ToolCallResult... arrived) {
    final var batch =
        ToolCallBatch.of(calls)
            .withEntries(
                List.of(arrived).stream()
                    .map(result -> handling.processToolCallEntry(result))
                    .toList());
    final var input =
        new ToolCallResultsInputBuilder()
            .toolCallResultsInput(context.documents(), batch, handling);
    return handling
        .historyView(
            input.messages(),
            input.agentContextWithDocuments(context),
            TestDocuments.documentFactory())
        .stream()
        .filter(ToolCallResultMessage.class::isInstance)
        .flatMap(message -> ((ToolCallResultMessage) message).results().stream())
        .toList();
  }

  /** The history view of the same results, written when they arrive in a deferred completion. */
  private List<ToolCallResultContent> arrivedView(ToolCallResult... arrived) {
    final var entries =
        List.of(arrived).stream().map(result -> handling.processToolCallEntry(result)).toList();
    return handling.historyViewOfArrivedResults(
        entries.stream().map(ToolCallBatch.Entry::result).toList(),
        entries.stream().flatMap(entry -> entry.documents().documents().stream()).toList(),
        context,
        TestDocuments.documentFactory());
  }

  @Test
  void aDocumentOfAResultIsABlockWithTheHandleAndTheDeliveryReference() {
    final var fresh = TestDocuments.createDocument("fresh", "fresh.txt");

    final var view = turnStartView(List.of(FIRST_CALL), raw(FIRST_CALL, Map.of("created", fresh)));

    assertThat(blocksOf(view.getFirst().content()))
        .containsExactly("object", documentBlock(fresh, HistoryDocumentBlock.Delivery.REFERENCE));
  }

  @Test
  void aDocumentInTwoBlocksOfAUserMessageHasTheDeliveryContentIfAnyMarkerHasIt() {
    final var reference =
        new AgentDocumentMarker(AgentDocumentId.of(known), DocumentDelivery.REFERENCE);
    final var content =
        new AgentDocumentMarker(AgentDocumentId.of(known), DocumentDelivery.CONTENT);
    final var message =
        UserMessage.builder()
            .content(
                List.of(
                    ObjectContent.objectContent(reference.toMap()),
                    textContent("between"),
                    ObjectContent.objectContent(content.toMap())))
            .build();

    final var view =
        handling.historyView(List.of(message), context, TestDocuments.documentFactory());

    assertThat(blocksOf(contentOf(view.getFirst())))
        .containsExactly(
            "object",
            documentBlock(known, HistoryDocumentBlock.Delivery.CONTENT),
            "text",
            "object",
            documentBlock(known, HistoryDocumentBlock.Delivery.CONTENT));
  }

  @Test
  void theDeliveryOfEachTouchpointIsWhatTheModelGot() {
    final var turn = turnWithDocuments();

    final var view =
        handling.historyView(turn.messages(), turn.registered(), TestDocuments.documentFactory());

    // the user prompt asked for the content, the event holds references only
    assertThat(blocksOf(contentOf(view.get(0))))
        .containsExactly("object", documentBlock(prompt, HistoryDocumentBlock.Delivery.CONTENT));
    assertThat(blocksOf(contentOf(view.get(1))))
        .containsExactly(
            "object",
            documentBlock(event, HistoryDocumentBlock.Delivery.REFERENCE),
            documentBlock(otherEvent, HistoryDocumentBlock.Delivery.REFERENCE));
    // the call that loads a document: its result holds the reference, the derived message the
    // content, where the model reads it
    assertThat(blocksOf(contentOf(view.get(2))))
        .containsExactly(
            "text", "object", documentBlock(known, HistoryDocumentBlock.Delivery.REFERENCE));
    assertThat(blocksOf(contentOf(view.get(3))))
        .containsExactly(
            "text", "object", documentBlock(known, HistoryDocumentBlock.Delivery.CONTENT));
  }

  @Test
  void theResultsThatArriveInADeferredCompletionHaveTheBlocksOfTheTurnStart() {
    final var fresh = TestDocuments.createDocument("fresh", "fresh.txt");
    final var firstResult = raw(FIRST_CALL, Map.of("created", fresh));
    final var secondResult = raw(SECOND_CALL, "done");

    final var atTurnStart =
        turnStartView(List.of(FIRST_CALL, SECOND_CALL), firstResult, secondResult);

    for (final var arrived : List.of(firstResult, secondResult)) {
      final var deferred = arrivedView(arrived).getFirst();
      final var expected =
          atTurnStart.stream()
              .filter(result -> Objects.equals(result.id(), arrived.id()))
              .findFirst();
      assertThat(expected).isPresent();
      assertThat(blocksOf(deferred.content())).isEqualTo(blocksOf(expected.get().content()));
    }
    assertThat(blocksOf(atTurnStart.get(1).content())).containsExactly("text");
  }

  @Test
  void aJsonBlockKeepsItsHandleAndItsDocumentBlockCarriesTheSameHandle() {
    final var view = turnStartView(List.of(FIRST_CALL), raw(FIRST_CALL, Map.of("file", known)));

    final var content = view.getFirst().content();
    final var json = ((ObjectContent) content.get(0)).content();
    final var documentBlock = (DocumentContent) content.get(1);
    assertThat(json).isInstanceOf(Map.class);
    final JsonNode handle =
        TestObjectMapperSupplier.INSTANCE.valueToTree(((Map<?, ?>) json).get("file"));
    final JsonNode blockHandle =
        TestObjectMapperSupplier.INSTANCE.valueToTree(
            HistoryDocumentBlock.handleOf(documentBlock).orElseThrow());
    assertThat(blockHandle).isEqualTo(handle);
  }

  private static void collectMarkerShaped(JsonNode node, List<JsonNode> markers) {
    if (node.isObject() && AgentDocumentMarker.TYPE.equals(node.path("type").asText(null))) {
      markers.add(node);
      return;
    }
    node.forEach(child -> collectMarkerShaped(child, markers));
  }

  /** The ids of the documents of the document blocks of an item, by their document id. */
  private List<String> documentBlockIds(InputHistoryItem item) {
    return item.content().stream()
        .filter(
            io.camunda.client.api.command.AgentInstanceHistoryContent.DocumentContent.class
                ::isInstance)
        .map(content ->
            agentDocumentIdOfBlock(TestObjectMapperSupplier.INSTANCE.valueToTree(content)))
        .toList();
  }

  private String agentDocumentIdOfBlock(JsonNode block) {
    final var reference = block.findValue("documentId").asText();
    final var storeId = block.findValue("storeId").asText();
    return AgentDocumentId.of(new CamundaDocumentReferenceModel(storeId, reference, null, null))
        .value();
  }

  /** The handle objects of an item, at any depth of its object blocks. */
  private static List<JsonNode> handleObjects(InputHistoryItem item) {
    final var handles = new ArrayList<JsonNode>();
    item.content().stream()
        .filter(
            io.camunda.client.api.command.AgentInstanceHistoryContent.ObjectContent.class
                ::isInstance)
        .map(content ->
            TestObjectMapperSupplier.INSTANCE.valueToTree(
                ((io.camunda.client.api.command.AgentInstanceHistoryContent.ObjectContent) content)
                    .getObject()))
        .forEach(node -> collectHandles((JsonNode) node, handles));
    return handles;
  }

  private static void collectHandles(JsonNode node, List<JsonNode> handles) {
    if (node.isObject()) {
      if (AgentDocumentHandle.TYPE.equals(node.path("type").asText(null))) {
        handles.add(node);
        return;
      }
      node.forEach(child -> collectHandles(child, handles));
    } else if (node.isArray()) {
      node.forEach(child -> collectHandles(child, handles));
    }
  }
}
