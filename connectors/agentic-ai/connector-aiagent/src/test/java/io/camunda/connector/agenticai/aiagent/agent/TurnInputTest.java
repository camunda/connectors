/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.userMessage;
import static io.camunda.connector.agenticai.testutil.TestDocuments.createDocument;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentFeatures;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.ResponseDocumentSelection;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.api.document.Document;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class TurnInputTest {

  private static final AgentContext CONTEXT =
      AgentContext.empty().withFeatures(List.of(AgentFeatures.DOCUMENTS));

  @Test
  void addsItsDocumentsToTheDocumentsOfTheContextInOrder() {
    final var first =
        AgentDocument.of(
            createDocument("one", "one.txt"),
            AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID));
    final var second =
        AgentDocument.of(
            createDocument("two", "two.txt"), AgentDocumentOrigin.toolCall("search", "call-1"));
    final var input = new TurnInput(List.of(userMessage("hi")), List.of(first, second));

    final var agentContext = input.agentContextWithDocuments(CONTEXT);

    assertThat(agentContext.documents().all()).containsExactly(first, second);
    assertThat(agentContext.features()).isEqualTo(CONTEXT.features());
    // the same input gives the same context
    assertThat(input.agentContextWithDocuments(CONTEXT)).isEqualTo(agentContext);
  }

  @Test
  void keepsItsMessagesWhenItsDocumentsAreAdded() {
    final var message = userMessage("hi");
    final var document =
        AgentDocument.of(
            createDocument("one", "one.txt"),
            AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID));
    final var input = new TurnInput(List.of(message), List.of(document));

    assertThat(input.agentContextWithDocuments(CONTEXT).documents().all())
        .containsExactly(document);
    assertThat(input.messages()).containsExactly(message);
  }

  @Test
  void addsNothingWithoutDocuments() {
    assertThat(new TurnInput(List.of(userMessage("hi"))).agentContextWithDocuments(CONTEXT))
        .isSameAs(CONTEXT);
  }

  @Test
  void followedByKeepsTheMessagesAndDocumentsOfBothInputsInOrder() {
    final var firstMessage = userMessage("a");
    final var secondMessage = userMessage("b");
    final var first =
        AgentDocument.of(
            createDocument("one", "one.txt"),
            AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID));
    final var second =
        AgentDocument.of(
            createDocument("two", "two.txt"), AgentDocumentOrigin.event(TestDocuments.MESSAGE_ID));

    final var input =
        new TurnInput(List.of(firstMessage), List.of(first))
            .followedBy(new TurnInput(List.of(secondMessage), List.of(second)));

    assertThat(input)
        .isEqualTo(new TurnInput(List.of(firstMessage, secondMessage), List.of(first, second)));
  }

  @Test
  void setsItsPropertiesInTheContextAndKeepsTheOtherEntries() {
    final var context =
        CONTEXT
            .withProperty("kept", "as it is")
            .withProperty("files", Map.of("cursor", "before", "stale", true));
    final var input =
        new TurnInput(List.of(userMessage("hi")))
            .withProperties(
                Map.of("files", Map.of("cursor", "after"), "mail", Map.of("ids", List.of("a"))));

    final var updated = input.agentContextWithDocuments(context);

    assertThat(updated.properties())
        .containsOnly(
            Map.entry("kept", "as it is"),
            // the entry is replaced as a whole
            Map.entry("files", Map.of("cursor", "after")),
            Map.entry("mail", Map.of("ids", List.of("a"))));
    assertThat(context.properties())
        .containsEntry("files", Map.of("cursor", "before", "stale", true));
    // the same input gives the same context
    assertThat(input.agentContextWithDocuments(context)).isEqualTo(updated);
  }

  @Test
  void followedByMergesThePropertiesOfBothInputsAndTheLaterValueWins() {
    final var first =
        new TurnInput(List.of(userMessage("a")))
            .withProperties(Map.of("x", Map.of("n", 1), "y", Map.of("n", 1)));
    final var second =
        new TurnInput(List.of(userMessage("b"))).withProperties(Map.of("y", Map.of("n", 2)));

    assertThat(first.followedBy(second).properties())
        .containsOnly(Map.entry("x", Map.of("n", 1)), Map.entry("y", Map.of("n", 2)));
    assertThat(first.followedBy(TurnInput.empty()).properties()).isEqualTo(first.properties());
  }

  @Test
  void anInputWithoutPropertiesChangesNoProperty() {
    assertThat(TurnInput.empty().properties()).isEmpty();
    assertThat(
            new TurnInput(List.of(userMessage("a")), List.of(), List.of())
                .agentContextWithDocuments(CONTEXT.withProperty("x", 1)))
        .isEqualTo(CONTEXT.withProperty("x", 1));
  }

  private static ResponseDocumentSelection selection(
      String key, Document document, @Nullable String description) {
    return new ResponseDocumentSelection(key, AgentDocumentId.of(document), description);
  }

  @Test
  void selectsTheResponseDocumentsInOrderAndRegistersTheDocuments() {
    final var report = createDocument("report", "report.txt");
    final var summary = createDocument("summary", "summary.txt");
    final var input =
        new TurnInput(
            List.of(userMessage("hi")),
            List.of(
                AgentDocument.of(report, AgentDocumentOrigin.toolCall("search", "call-1")),
                AgentDocument.of(
                    summary, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID))),
            List.of(selection("b", summary, null), selection("a", report, "first")));

    final var agentContext = input.agentContextWithDocuments(CONTEXT);

    assertThat(agentContext.responseDocuments())
        .containsExactly(selection("b", summary, null), selection("a", report, "first"));
    assertThat(agentContext.documents().find(AgentDocumentId.of(report))).isPresent();
    assertThat(agentContext.documents().find(AgentDocumentId.of(summary))).isPresent();
    assertThat(CONTEXT.responseDocuments()).isEmpty();
  }

  @Test
  void aLaterSelectionUnderTheSameKeyReplacesTheEarlierOneInPlace() {
    final var report = createDocument("report", "report.txt");
    final var summary = createDocument("summary", "summary.txt");
    final var input =
        new TurnInput(
            List.of(),
            List.of(),
            List.of(
                selection("b", report, null),
                selection("a", summary, "later"),
                selection("a", report, "latest")));

    final var agentContext =
        input.agentContextWithDocuments(
            CONTEXT.withResponseDocument(selection("a", report, "earlier")));

    assertThat(agentContext.responseDocuments())
        .containsExactly(selection("a", report, "latest"), selection("b", report, null));
  }

  @Test
  void aSelectionCanNameADocumentTheSameInputRegisters() {
    final var report = createDocument("report", "report.txt");
    final var input =
        new TurnInput(
            List.of(userMessage("hi")),
            List.of(AgentDocument.of(report, AgentDocumentOrigin.toolCall("search", "call-1"))),
            List.of(selection("a", report, null)));

    final var agentContext = input.agentContextWithDocuments(CONTEXT);

    assertThat(agentContext.responseDocuments()).containsExactly(selection("a", report, null));
    assertThat(agentContext.documents().find(AgentDocumentId.of(report))).isPresent();
  }

  @Test
  void followedByKeepsTheSelectionsOfBothInputsInOrder() {
    final var report = createDocument("report", "report.txt");
    final var summary = createDocument("summary", "summary.txt");
    final var input =
        new TurnInput(List.of(userMessage("a")), List.of(), List.of(selection("a", report, "x")))
            .followedBy(
                new TurnInput(
                    List.of(userMessage("b")), List.of(), List.of(selection("a", summary, "y"))));

    assertThat(input.responseDocuments())
        .containsExactly(selection("a", report, "x"), selection("a", summary, "y"));
    assertThat(input.agentContextWithDocuments(CONTEXT).responseDocuments())
        .containsExactly(selection("a", summary, "y"));
  }
}
