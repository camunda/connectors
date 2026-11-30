/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent.objectContent;
import static io.camunda.connector.agenticai.aiagent.model.message.content.TextContent.textContent;
import static io.camunda.connector.agenticai.testutil.TestDocuments.createDocument;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolResult;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolCallEffect;
import io.camunda.connector.agenticai.aiagent.document.DocumentReferenceXmlTag;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentFeatures;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.agenticai.aiagent.model.document.ResponseDocumentSelection;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.AgentDocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolKind;
import io.camunda.connector.agenticai.aiagent.tool.runtime.RuntimeToolExecution;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentReference.CamundaDocumentReference;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ToolCallResultsInputBuilderTest {

  private static final OffsetDateTime COMPLETED_AT = OffsetDateTime.parse("2026-10-05T10:00:00Z");

  private static final AgentContext WITHOUT_DOCUMENTS = AgentContext.empty();
  private static final AgentContext WITH_DOCUMENTS =
      AgentContext.empty().withFeatures(List.of(AgentFeatures.DOCUMENTS));

  private static final DocumentHandlingResolver DOCUMENT_HANDLING_RESOLVER =
      TestDocuments.documentHandlingResolver();

  /**
   * A result of a call and what it asks of the agent. The document handling of the agent instance
   * makes its entry, the way the composer and the local tool call executor do.
   */
  private record Answer(ToolCallResultContent result, List<ToolCallEffect> effects) {}

  /**
   * The input the builder builds for the document handling of the agent instance of the context,
   * from a batch of the calls of the answers in which every call has its answer.
   */
  private static TurnInput build(AgentContext context, List<Answer> answers) {
    final var handling = DOCUMENT_HANDLING_RESOLVER.resolve(context);
    final var entries =
        answers.stream()
            .map(answer -> handling.runtimeToolCallResult(answer.result(), answer.effects()))
            .toList();
    final var calls =
        entries.stream()
            .map(entry -> {
              final var id = entry.result().id();
              final var name = entry.result().name();
              assertThat(id).isNotNull();
              assertThat(name).isNotNull();
              return new ToolCall(id, name, Map.of());
            })
            .toList();
    return new ToolCallResultsInputBuilder()
        .toolCallResultsInput(
            context.documents(), ToolCallBatch.of(calls).withEntries(entries), handling);
  }

  private final Document first = createDocument("first", "first.txt");
  private final Document nested = createDocument("nested", "nested.txt");
  private final Document third = createDocument("third", "third.txt");
  private final Document known = createDocument("known", "known.txt");

  private static ToolCallResultContent result(String id, String name, Content... content) {
    return ToolCallResultContent.builder()
        .id(id)
        .name(name)
        .content(List.of(content))
        .completedAt(COMPLETED_AT)
        .build();
  }

  private static AgentDocumentId idOf(Document document) {
    return AgentDocumentId.of(document);
  }

  /** The file name and the id of a document as the sentences about its content name it. */
  private static String refOf(Document document) {
    return AgentDocument.Descriptors.of((CamundaDocumentReference) document.reference()).fileName()
        + " ("
        + idOf(document).value()
        + ")";
  }

  private static Content followsSentence(Document document) {
    return textContent("The content of " + refOf(document) + " follows in the next message.");
  }

  private static AgentContext knowing(Document... documents) {
    return WITH_DOCUMENTS.withDocuments(
        AgentDocuments.empty()
            .register(
                Arrays.stream(documents)
                    .map(document ->
                        AgentDocument.of(
                            document, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID)))
                    .toList()));
  }

  private static Answer runtimeEntry(String id, String name, RuntimeToolResult toolResult) {
    final var call = new ToolCall(id, name, Map.of()).withKind(ToolKind.RUNTIME);
    final var execution = new RuntimeToolExecution(call, toolResult, COMPLETED_AT, COMPLETED_AT);
    return switch (toolResult) {
      case RuntimeToolResult.Success success ->
          new Answer(execution.toolCallResult(), success.effects());
      case RuntimeToolResult.Error ignored -> new Answer(execution.toolCallResult(), List.of());
    };
  }

  private static Answer loading(String id, Document document) {
    return runtimeEntry(
        id,
        "alpha",
        RuntimeToolResult.success("loaded")
            .withEffect(ToolCallEffect.addDocumentContent(idOf(document))));
  }

  /** The content of the message that adds the content of the document. */
  private static List<Content> loadingMessageOf(Document document) {
    return List.of(
        textContent(ToolCallResultsInputBuilder.DOCUMENT_CONTENT_PREAMBLE),
        AgentDocumentContent.of(idOf(document)).withDelivery(DocumentDelivery.CONTENT));
  }

  private static Answer answerOf(ToolCallResultContent result) {
    return new Answer(result, List.of());
  }

  private static List<Answer> batchOf(Answer... answers) {
    return List.of(answers);
  }

  /** Three results: one with a document of its own, one without and one with nested documents. */
  private List<Answer> entries() {
    final var files = new LinkedHashMap<String, Object>();
    files.put("file", nested);
    files.put("again", third);
    return batchOf(
        answerOf(result("c1", "alpha", textContent("one"), DocumentContent.documentContent(first))),
        answerOf(result("c2", "beta", textContent("two"))),
        answerOf(result("c3", "gamma", objectContent(files))));
  }

  @Test
  void withTheDocumentsFeatureTheResultsAreOneMessageAndTheDocumentsAreReportedInCallOrder() {
    final var input = build(WITH_DOCUMENTS, entries());

    assertThat(input.messages()).singleElement().isInstanceOf(ToolCallResultMessage.class);
    assertThat(input.documents())
        .containsExactly(
            AgentDocument.of(first, AgentDocumentOrigin.toolCall("alpha", "c1")),
            AgentDocument.of(nested, AgentDocumentOrigin.toolCall("gamma", "c3")),
            AgentDocument.of(third, AgentDocumentOrigin.toolCall("gamma", "c3")));
  }

  @Test
  void withTheDocumentsFeatureADocumentThatIsAWholeResultIsItsTagAndANestedOneStaysADocument() {
    final var input = build(WITH_DOCUMENTS, entries());

    final var results = ((ToolCallResultMessage) input.messages().getFirst()).results();
    assertThat(results.get(0).content())
        .containsExactly(textContent("one"), AgentDocumentContent.of(AgentDocumentId.of(first)));
    assertThat(results.get(1).content()).containsExactly(textContent("two"));
    assertThat(results.get(2).content())
        .containsExactly(objectContent(Map.of("file", nested, "again", third)));
  }

  @Test
  void withTheDocumentsFeatureAResultWithoutDocumentsReportsNone() {
    final var input =
        build(WITH_DOCUMENTS, batchOf(answerOf(result("c2", "beta", textContent("two")))));

    assertThat(input.messages()).singleElement().isInstanceOf(ToolCallResultMessage.class);
    assertThat(input.documents()).isEmpty();
  }

  @Test
  void withoutTheDocumentsFeatureTheDocumentsFollowTheResultsInAMessageAndNoneIsReported() {
    final var input = build(WITHOUT_DOCUMENTS, entries());

    assertThat(input.documents()).isEmpty();
    assertThat(input.messages()).hasSize(2);
    assertThat(input.messages().get(0)).isInstanceOf(ToolCallResultMessage.class);
    assertThat(input.messages().get(1))
        .isInstanceOfSatisfying(
            UserMessage.class,
            message -> {
              assertThat(message.metadata())
                  .isEqualTo(TestDocuments.toolCallDocumentsMetadata(message));
              assertThat(message.content())
                  .containsExactly(
                      textContent(UntrackedDocumentHandling.TOOL_CALL_DOCUMENTS_PREAMBLE),
                      textContent(DocumentReferenceXmlTag.from(first, "c1", "alpha").toXml()),
                      DocumentContent.documentContent(first),
                      textContent(DocumentReferenceXmlTag.from(nested, "c3", "gamma").toXml()),
                      DocumentContent.documentContent(nested),
                      textContent(DocumentReferenceXmlTag.from(third, "c3", "gamma").toXml()),
                      DocumentContent.documentContent(third));
            });
    final var results = ((ToolCallResultMessage) input.messages().getFirst()).results();
    assertThat(results.get(0).content())
        .containsExactly(textContent("one"), DocumentContent.documentContent(first));
  }

  @Test
  void aSuccessfulResultThatNamesAKnownDocumentEndsWithASentenceAndItsContentFollowsInAMessage() {
    final var entry =
        runtimeEntry(
            "c1",
            "alpha",
            RuntimeToolResult.success("loaded")
                .withEffect(ToolCallEffect.addDocumentContent(idOf(known))));

    final var input = build(knowing(known), batchOf(entry));

    assertThat(input.messages()).hasSize(2);
    assertThat(input.messages().get(0)).isInstanceOf(ToolCallResultMessage.class);
    assertThat(((ToolCallResultMessage) input.messages().get(0)).results().getFirst().content())
        .containsExactly(
            textContent("loaded"),
            textContent(
                "The content of known.txt ("
                    + idOf(known).value()
                    + ") follows in the next message."));
    assertThat(input.messages().get(1))
        .isInstanceOfSatisfying(
            UserMessage.class,
            message -> {
              assertThat(message.metadata())
                  .isEqualTo(TestDocuments.toolCallDocumentsMetadata(message));
              assertThat(message.content())
                  .containsExactly(
                      textContent(ToolCallResultsInputBuilder.DOCUMENT_CONTENT_PREAMBLE),
                      AgentDocumentContent.of(AgentDocumentId.of(known))
                          .withDelivery(DocumentDelivery.CONTENT));
            });
    assertThat(input.documents()).isEmpty();
  }

  @Test
  void aResultWithoutContentOfItsOwnEndsWithTheSentenceOnly() {
    final var entry =
        runtimeEntry(
            "c1",
            "alpha",
            RuntimeToolResult.success(List.of())
                .withEffect(ToolCallEffect.addDocumentContent(idOf(known))));

    final var input = build(knowing(known), batchOf(entry));

    assertThat(((ToolCallResultMessage) input.messages().get(0)).results().getFirst().content())
        .containsExactly(followsSentence(known));
  }

  @Test
  void aDocumentWithoutAFileNameIsNamedByItsIdAlone() {
    final var nameless =
        new DocumentFactoryImpl(InMemoryDocumentStore.INSTANCE)
            .create(
                DocumentCreationRequest.from("nameless".getBytes(StandardCharsets.UTF_8))
                    .contentType("text/plain")
                    .build());
    final var entry =
        runtimeEntry(
            "c1",
            "alpha",
            RuntimeToolResult.success(List.of())
                .withEffect(ToolCallEffect.addDocumentContent(idOf(nameless))));

    final var input = build(knowing(nameless), batchOf(entry));

    assertThat(((ToolCallResultMessage) input.messages().get(0)).results().getFirst().content())
        .containsExactly(
            textContent(
                "The content of " + idOf(nameless).value() + " follows in the next message."));
  }

  @Test
  void anErrorResultAsksForNoContent() {
    final var entry = runtimeEntry("c1", "alpha", RuntimeToolResult.error("no"));

    final var input = build(knowing(known), batchOf(entry));

    assertThat(entry.effects()).isEmpty();
    assertThat(input.messages()).singleElement().isInstanceOf(ToolCallResultMessage.class);
  }

  @Test
  void aDocumentWhoseContentAnEarlierTurnAddedIsAddedAgain() {
    final var message = loadingMessageOf(known);
    final var earlierTurn = build(knowing(known), batchOf(loading("c1", known)));
    final var laterTurn = build(knowing(known), batchOf(loading("c2", known)));

    for (final var input : List.of(earlierTurn, laterTurn)) {
      assertThat(input.messages()).hasSize(2);
      assertThat(((ToolCallResultMessage) input.messages().get(0)).results().getFirst().content())
          .containsExactly(textContent("loaded"), followsSentence(known));
      assertThat(((UserMessage) input.messages().get(1)).content())
          .containsExactlyElementsOf(message);
    }
  }

  @Test
  void aDocumentThatSeveralCallsAskForIsAddedOnceAndEveryResultSaysItFollows() {
    final var other = createDocument("other", "other.txt");
    final var batch =
        batchOf(
            runtimeEntry(
                "c1",
                "alpha",
                RuntimeToolResult.success("a")
                    .withEffect(ToolCallEffect.addDocumentContent(idOf(other)))
                    .withEffect(ToolCallEffect.addDocumentContent(idOf(known)))),
            runtimeEntry(
                "c2",
                "alpha",
                RuntimeToolResult.success("b")
                    .withEffect(ToolCallEffect.addDocumentContent(idOf(known)))));

    final var input = build(knowing(known, other), batch);

    assertThat(((UserMessage) input.messages().get(1)).content())
        .containsExactly(
            textContent(ToolCallResultsInputBuilder.DOCUMENT_CONTENT_PREAMBLE),
            AgentDocumentContent.of(AgentDocumentId.of(other))
                .withDelivery(DocumentDelivery.CONTENT),
            AgentDocumentContent.of(AgentDocumentId.of(known))
                .withDelivery(DocumentDelivery.CONTENT));
    final var results = ((ToolCallResultMessage) input.messages().get(0)).results();
    assertThat(results.get(0).content())
        .containsExactly(textContent("a"), followsSentence(other), followsSentence(known));
    assertThat(results.get(1).content()).containsExactly(textContent("b"), followsSentence(known));
  }

  @Test
  void aDocumentThatACallAsksForTwiceGetsOneSentence() {
    final var entry =
        runtimeEntry(
            "c1",
            "alpha",
            RuntimeToolResult.success("a")
                .withEffect(ToolCallEffect.addDocumentContent(idOf(known)))
                .withEffect(ToolCallEffect.addDocumentContent(idOf(known))));

    final var input = build(knowing(known), batchOf(entry));

    assertThat(((ToolCallResultMessage) input.messages().get(0)).results().getFirst().content())
        .containsExactly(textContent("a"), followsSentence(known));
  }

  @Test
  void aDocumentTheResultReturnsItselfCanBeNamedByTheSameResult() {
    final var entry =
        runtimeEntry(
            "c1",
            "alpha",
            RuntimeToolResult.success(List.of(DocumentContent.documentContent(first)))
                .withEffect(ToolCallEffect.addDocumentContent(idOf(first))));

    final var input = build(WITH_DOCUMENTS, batchOf(entry));

    assertThat(input.documents())
        .containsExactly(AgentDocument.of(first, AgentDocumentOrigin.toolCall("alpha", "c1")));
    assertThat(((ToolCallResultMessage) input.messages().get(0)).results().getFirst().content())
        .containsExactly(AgentDocumentContent.of(idOf(first)), followsSentence(first));
    assertThat(((UserMessage) input.messages().get(1)).content())
        .last()
        .isEqualTo(
            AgentDocumentContent.of(AgentDocumentId.of(first))
                .withDelivery(DocumentDelivery.CONTENT));
  }

  @Test
  void aResultOfAProcessToolThatCarriesAnEffectGetsTheSentenceAsWell() {
    final var processEntry =
        new Answer(
            result("c1", "process_tool", textContent("done")),
            List.of(new ToolCallEffect.AddDocumentContent(idOf(known))));

    final var input = build(knowing(known), batchOf(processEntry));

    assertThat(((ToolCallResultMessage) input.messages().get(0)).results().getFirst().content())
        .containsExactly(textContent("done"), followsSentence(known));
    assertThat(((UserMessage) input.messages().get(1)).content())
        .containsExactly(
            textContent(ToolCallResultsInputBuilder.DOCUMENT_CONTENT_PREAMBLE),
            AgentDocumentContent.of(idOf(known)).withDelivery(DocumentDelivery.CONTENT));
  }

  @Test
  void aCallNeverSeesTheDocumentsAnotherCallReturned() {
    final var returning =
        runtimeEntry(
            "c1",
            "alpha",
            RuntimeToolResult.success(List.of(DocumentContent.documentContent(first))));
    final var naming =
        runtimeEntry(
            "c2",
            "beta",
            RuntimeToolResult.success("a")
                .withEffect(ToolCallEffect.addDocumentContent(idOf(first))));

    assertThatThrownBy(() -> build(WITH_DOCUMENTS, batchOf(returning, naming)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(
            "The runtime tool 'beta' refers to the document '%s', which the agent does not know and the result does not return"
                .formatted(idOf(first)));
  }

  @Test
  void aDocumentTheAgentDoesNotKnowIsADefectOfTheTool() {
    final var entry =
        runtimeEntry(
            "c1",
            "alpha",
            RuntimeToolResult.success("a")
                .withEffect(ToolCallEffect.addDocumentContent(AgentDocumentId.of("unknown"))));

    assertThatThrownBy(() -> build(WITH_DOCUMENTS, batchOf(entry)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(
            "The runtime tool 'alpha' refers to the document '%s', which the agent does not know and the result does not return"
                .formatted(AgentDocumentId.of("unknown")));
  }

  @Test
  void aResultOfAProcessToolThatNamesAnUnknownDocumentIsADefectToo() {
    final var processEntry =
        new Answer(
            result("c1", "process_tool", textContent("done")),
            List.of(new ToolCallEffect.AddDocumentContent(idOf(known))));

    assertThatThrownBy(() -> build(WITH_DOCUMENTS, batchOf(processEntry)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(
            "The runtime tool 'process_tool' refers to the document '%s', which the agent does not know and the result does not return"
                .formatted(idOf(known)));
  }

  @Test
  void aResultOfAnAgentThatDoesNotTrackItsDocumentsThatAsksForContentIsADefectOfTheTool() {
    final var entry =
        runtimeEntry(
            "c1",
            "alpha",
            RuntimeToolResult.success(List.of(DocumentContent.documentContent(first)))
                .withEffect(ToolCallEffect.addDocumentContent(idOf(first))));

    assertThatThrownBy(() -> build(WITHOUT_DOCUMENTS, batchOf(entry)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(
            "The runtime tool 'alpha' refers to a document by its id, which an agent instance that does not track its documents does not support");
  }

  @Test
  void aSelectionOfADocumentTheAgentDoesNotKnowIsADefectOfTheTool() {
    final var unknown = AgentDocumentId.of("unknown");
    final var entry =
        runtimeEntry(
            "c1",
            "alpha",
            RuntimeToolResult.success("a")
                .withEffect(ToolCallEffect.selectResponseDocument("k", unknown, null)));

    assertThatThrownBy(() -> build(WITH_DOCUMENTS, batchOf(entry)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(
            "The runtime tool 'alpha' refers to the document '%s', which the agent does not know and the result does not return"
                .formatted(unknown));
  }

  @Test
  void aCallNeverSelectsADocumentAnotherCallReturned() {
    final var returning =
        runtimeEntry(
            "c1",
            "alpha",
            RuntimeToolResult.success(List.of(DocumentContent.documentContent(first))));
    final var selecting =
        runtimeEntry(
            "c2",
            "beta",
            RuntimeToolResult.success("a")
                .withEffect(ToolCallEffect.selectResponseDocument("k", idOf(first), null)));

    assertThatThrownBy(() -> build(WITH_DOCUMENTS, batchOf(returning, selecting)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(
            "The runtime tool 'beta' refers to the document '%s', which the agent does not know and the result does not return"
                .formatted(idOf(first)));
  }

  @Test
  void aResultOfAnAgentThatDoesNotTrackItsDocumentsThatSelectsADocumentIsADefectOfTheTool() {
    final var entry =
        runtimeEntry(
            "c1",
            "alpha",
            RuntimeToolResult.success(List.of(DocumentContent.documentContent(first)))
                .withEffect(ToolCallEffect.selectResponseDocument("k", idOf(first), null)));

    assertThatThrownBy(() -> build(WITHOUT_DOCUMENTS, batchOf(entry)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(
            "The runtime tool 'alpha' refers to a document by its id, which an agent instance that does not track its documents does not support");
  }

  @Test
  void aBatchWithoutASelectionSelectsNoResponseDocumentAndLeavesTheContextAsItIs() {
    final var context = knowing(known);
    final var textOnly = answerOf(result("c1", "alpha", textContent("one")));

    final var input = build(context, batchOf(textOnly));

    assertThat(input.responseDocuments()).isEmpty();
    assertThat(input.agentContextWithDocuments(context)).isEqualTo(context);
    assertThat(build(context, entries()).responseDocuments()).isEmpty();
  }

  @Test
  void aSuccessfulResultThatSelectsAKnownDocumentPutsItIntoTheResponseDocumentsOfTheInput() {
    final var entry =
        runtimeEntry(
            "c1",
            "alpha",
            RuntimeToolResult.success("returned")
                .withEffect(ToolCallEffect.selectResponseDocument("report", idOf(known), "R")));
    final var context = knowing(known);

    final var input = build(context, batchOf(entry));

    assertThat(input.responseDocuments())
        .containsExactly(new ResponseDocumentSelection("report", idOf(known), "R"));
    assertThat(input.agentContextWithDocuments(context).responseDocuments())
        .containsExactly(new ResponseDocumentSelection("report", idOf(known), "R"));
    assertThat(context.responseDocuments()).isEmpty();
    // the selection changes the input's response documents only: the model reads the result as it
    // is
    assertThat(input.messages()).singleElement().isInstanceOf(ToolCallResultMessage.class);
    assertThat(((ToolCallResultMessage) input.messages().getFirst()).results().getFirst().content())
        .containsExactly(textContent("returned"));
    assertThat(input.documents()).isEmpty();
  }

  @Test
  void
      theResponseDocumentsAreSelectedInTheOrderOfTheCallsAndAKeyThatIsUsedAgainIsReplacedInPlace() {
    final var other = createDocument("other", "other.txt");
    final var batch =
        batchOf(
            runtimeEntry(
                "c1",
                "alpha",
                RuntimeToolResult.success("a")
                    .withEffect(ToolCallEffect.selectResponseDocument("a", idOf(known), "one"))
                    .withEffect(ToolCallEffect.selectResponseDocument("b", idOf(other), null))),
            runtimeEntry(
                "c2",
                "beta",
                RuntimeToolResult.success("b")
                    .withEffect(ToolCallEffect.selectResponseDocument("a", idOf(other), "three"))));
    final var context = knowing(known, other);

    final var input = build(context, batch);

    assertThat(input.responseDocuments())
        .containsExactly(
            new ResponseDocumentSelection("a", idOf(known), "one"),
            new ResponseDocumentSelection("b", idOf(other), null),
            new ResponseDocumentSelection("a", idOf(other), "three"));
    assertThat(input.agentContextWithDocuments(context).responseDocuments())
        .containsExactly(
            new ResponseDocumentSelection("a", idOf(other), "three"),
            new ResponseDocumentSelection("b", idOf(other), null));
  }

  @Test
  void aSelectionReplacesTheSelectionOfAnEarlierTurnUnderTheSameKeyInPlace() {
    final var other = createDocument("other", "other.txt");
    final var context =
        knowing(known, other)
            .withResponseDocument(new ResponseDocumentSelection("a", idOf(known), null))
            .withResponseDocument(new ResponseDocumentSelection("b", idOf(known), null));
    final var entry =
        runtimeEntry(
            "c1",
            "alpha",
            RuntimeToolResult.success("a")
                .withEffect(ToolCallEffect.selectResponseDocument("a", idOf(other), "new")));

    final var input = build(context, batchOf(entry));

    assertThat(input.responseDocuments())
        .containsExactly(new ResponseDocumentSelection("a", idOf(other), "new"));
    assertThat(input.agentContextWithDocuments(context).responseDocuments())
        .containsExactly(
            new ResponseDocumentSelection("a", idOf(other), "new"),
            new ResponseDocumentSelection("b", idOf(known), null));
  }

  @Test
  void aDocumentTheResultReturnsItselfCanBeSelectedByTheSameResult() {
    final var entry =
        runtimeEntry(
            "c1",
            "alpha",
            RuntimeToolResult.success(List.of(DocumentContent.documentContent(first)))
                .withEffect(ToolCallEffect.selectResponseDocument("created", idOf(first), null)));

    final var input = build(WITH_DOCUMENTS, batchOf(entry));

    assertThat(input.documents())
        .containsExactly(AgentDocument.of(first, AgentDocumentOrigin.toolCall("alpha", "c1")));
    assertThat(input.responseDocuments())
        .containsExactly(new ResponseDocumentSelection("created", idOf(first), null));
    final var agentContext = input.agentContextWithDocuments(WITH_DOCUMENTS);
    assertThat(agentContext.responseDocuments())
        .containsExactly(new ResponseDocumentSelection("created", idOf(first), null));
    assertThat(agentContext.documents().find(idOf(first))).isPresent();
  }

  @Test
  void anErrorResultSelectsNoResponseDocument() {
    final var entry = runtimeEntry("c1", "alpha", RuntimeToolResult.error("no"));

    final var input = build(knowing(known), batchOf(entry));

    assertThat(entry.effects()).isEmpty();
    assertThat(input.responseDocuments()).isEmpty();
  }

  @Test
  void theSelectionsAreTheSameForTheSameContextAndResults() {
    final var entry =
        runtimeEntry(
            "c1",
            "alpha",
            RuntimeToolResult.success("a")
                .withEffect(ToolCallEffect.selectResponseDocument("k", idOf(known), "d")));
    final var context = knowing(known);

    final var once = build(context, batchOf(entry));
    final var again = build(context, batchOf(entry));

    assertThat(once.responseDocuments()).isEqualTo(again.responseDocuments());
    assertThat(once.agentContextWithDocuments(context))
        .isEqualTo(again.agentContextWithDocuments(context));
  }
}
