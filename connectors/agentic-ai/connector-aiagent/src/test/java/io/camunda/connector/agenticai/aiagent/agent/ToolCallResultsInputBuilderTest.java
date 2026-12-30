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
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentMarker;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.agenticai.aiagent.model.document.ResponseDocumentSelection;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolKind;
import io.camunda.connector.agenticai.aiagent.tool.runtime.RuntimeToolExecution;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.api.document.Document;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Collections;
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
            .map(answer -> handling.runtimeToolCallEntry(answer.result(), answer.effects()))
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

  /** The block the builder appends to a result that asks for the content of the document. */
  private static Content contentMarker(Document document) {
    return objectContent(new AgentDocumentMarker(idOf(document), DocumentDelivery.CONTENT).toMap());
  }

  private static Map<String, Object> referenceMarker(Document document) {
    return new AgentDocumentMarker(idOf(document), DocumentDelivery.REFERENCE).toMap();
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
  void aResultKeepsAPropertyWithANullValue() {
    final var withNull =
        result("c1", "alpha", textContent("one"))
            .withProperties(Collections.singletonMap("extra", null));

    final var input = build(WITH_DOCUMENTS, batchOf(answerOf(withNull)));

    final var results = ((ToolCallResultMessage) input.messages().getFirst()).results();
    assertThat(results).singleElement().isEqualTo(withNull);
    assertThat(results.getFirst().properties()).containsEntry("extra", null);
  }

  @Test
  void aResultThatAsksForDocumentContentKeepsAPropertyWithANullValue() {
    final var withNull =
        result("c1", "alpha", textContent("one"))
            .withProperties(Collections.singletonMap("extra", null));

    final var input =
        build(
            knowing(known),
            batchOf(new Answer(withNull, List.of(ToolCallEffect.addDocumentContent(idOf(known))))));

    final var results = ((ToolCallResultMessage) input.messages().getFirst()).results();
    assertThat(results).hasSize(1);
    assertThat(results.getFirst().content()).contains(contentMarker(known));
    assertThat(results.getFirst().properties()).containsEntry("extra", null);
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
  void withTheDocumentsFeatureEveryDocumentOfAResultIsItsMarkerInPlace() {
    final var input = build(WITH_DOCUMENTS, entries());

    final var results = ((ToolCallResultMessage) input.messages().getFirst()).results();
    assertThat(results.get(0).content())
        .containsExactly(textContent("one"), objectContent(referenceMarker(first)));
    assertThat(results.get(1).content()).containsExactly(textContent("two"));
    assertThat(results.get(2).content())
        .containsExactly(
            objectContent(
                Map.of("file", referenceMarker(nested), "again", referenceMarker(third))));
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
  void aSuccessfulResultThatNamesAKnownDocumentEndsWithTheMarkerOfItsContent() {
    final var entry =
        runtimeEntry(
            "c1",
            "alpha",
            RuntimeToolResult.success("loaded")
                .withEffect(ToolCallEffect.addDocumentContent(idOf(known))));

    final var input = build(knowing(known), batchOf(entry));

    assertThat(input.messages()).singleElement().isInstanceOf(ToolCallResultMessage.class);
    assertThat(((ToolCallResultMessage) input.messages().get(0)).results().getFirst().content())
        .containsExactly(textContent("loaded"), contentMarker(known));
    assertThat(input.documents()).isEmpty();
  }

  @Test
  void aResultWithoutContentOfItsOwnEndsWithTheMarkerOnly() {
    final var entry =
        runtimeEntry(
            "c1",
            "alpha",
            RuntimeToolResult.success(List.of())
                .withEffect(ToolCallEffect.addDocumentContent(idOf(known))));

    final var input = build(knowing(known), batchOf(entry));

    assertThat(((ToolCallResultMessage) input.messages().get(0)).results().getFirst().content())
        .containsExactly(contentMarker(known));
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
    final var earlierTurn = build(knowing(known), batchOf(loading("c1", known)));
    final var laterTurn = build(knowing(known), batchOf(loading("c2", known)));

    for (final var input : List.of(earlierTurn, laterTurn)) {
      assertThat(input.messages()).hasSize(1);
      assertThat(((ToolCallResultMessage) input.messages().get(0)).results().getFirst().content())
          .containsExactly(textContent("loaded"), contentMarker(known));
    }
  }

  @Test
  void everyResultThatAsksForTheContentOfADocumentGetsItsMarker() {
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

    assertThat(input.messages()).singleElement().isInstanceOf(ToolCallResultMessage.class);
    final var results = ((ToolCallResultMessage) input.messages().get(0)).results();
    assertThat(results.get(0).content())
        .containsExactly(textContent("a"), contentMarker(other), contentMarker(known));
    assertThat(results.get(1).content()).containsExactly(textContent("b"), contentMarker(known));
  }

  @Test
  void aDocumentThatACallAsksForTwiceGetsOneMarker() {
    final var entry =
        runtimeEntry(
            "c1",
            "alpha",
            RuntimeToolResult.success("a")
                .withEffect(ToolCallEffect.addDocumentContent(idOf(known)))
                .withEffect(ToolCallEffect.addDocumentContent(idOf(known))));

    final var input = build(knowing(known), batchOf(entry));

    assertThat(((ToolCallResultMessage) input.messages().get(0)).results().getFirst().content())
        .containsExactly(textContent("a"), contentMarker(known));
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
        .containsExactly(objectContent(referenceMarker(first)), contentMarker(first));
  }

  @Test
  void aResultOfAProcessToolThatCarriesAnEffectGetsTheMarkerAsWell() {
    final var processEntry =
        new Answer(
            result("c1", "process_tool", textContent("done")),
            List.of(new ToolCallEffect.AddDocumentContent(idOf(known))));

    final var input = build(knowing(known), batchOf(processEntry));

    assertThat(((ToolCallResultMessage) input.messages().get(0)).results().getFirst().content())
        .containsExactly(textContent("done"), contentMarker(known));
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
