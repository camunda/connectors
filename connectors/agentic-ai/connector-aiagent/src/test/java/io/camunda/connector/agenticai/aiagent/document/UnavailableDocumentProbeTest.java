/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.camunda.client.api.command.ClientHttpException;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.api.document.Document;
import java.io.InputStream;
import java.util.List;
import org.junit.jupiter.api.Test;

class UnavailableDocumentProbeTest {

  private static final AgentDocumentId FAILED = AgentDocumentId.of("doc_00000000000f");
  private static final AgentDocumentId FIRST = AgentDocumentId.of("doc_000000000001");
  private static final AgentDocumentId SECOND = AgentDocumentId.of("doc_000000000002");
  private static final AgentDocumentId PRESENT = AgentDocumentId.of("doc_000000000003");

  private static Document missing() {
    final var document = mock(Document.class);
    when(document.asInputStream()).thenThrow(new ClientHttpException(404, "Not Found"));
    return document;
  }

  private static Document present(InputStream stream) {
    final var document = mock(Document.class);
    when(document.asInputStream()).thenReturn(stream);
    return document;
  }

  private static Content content(AgentDocumentId id, Document document) {
    return DocumentContent.documentContent(new UnavailableAwareDocument(id, document));
  }

  private static UserMessage user(Content... content) {
    return UserMessage.builder().content(List.of(content)).build();
  }

  private static ToolCallResultMessage derivedAfterResults(Content... content) {
    return ToolCallResultMessage.builder()
        .results(
            List.of(
                ToolCallResultContent.builder()
                    .id("c1")
                    .name("tool")
                    .content(List.of(content))
                    .build()))
        .build();
  }

  private static ConversationSnapshot snapshot(Message... messages) {
    return new ConversationSnapshot(List.of(messages), List.of());
  }

  @Test
  void findsTheFailedDocumentAndEveryOtherMissingDocumentOfTheWindow() {
    final var stream = mock(InputStream.class);
    final var snapshot =
        snapshot(
            user(content(FAILED, missing()), content(FIRST, missing())),
            derivedAfterResults(content(PRESENT, present(stream)), content(SECOND, missing())));

    final var found = UnavailableDocumentProbe.find(snapshot, FAILED);

    assertThat(found).containsExactly(FAILED, FIRST, SECOND);
  }

  @Test
  void closesTheContentOfADocumentThatExistsAtOnce() throws Exception {
    final var stream = mock(InputStream.class);
    final var snapshot = snapshot(user(content(PRESENT, present(stream))));

    final var found = UnavailableDocumentProbe.find(snapshot, FAILED);

    assertThat(found).containsExactly(FAILED);
    verify(stream).close();
    verify(stream, never()).read();
    verify(stream, never()).readAllBytes();
  }

  @Test
  void checksADocumentOnlyOnceWhenItIsMoreThanOnceInTheWindow() {
    final var document = missing();
    final var snapshot =
        snapshot(
            user(content(FIRST, document)),
            derivedAfterResults(content(FIRST, document)),
            user(content(FIRST, document)));

    final var found = UnavailableDocumentProbe.find(snapshot, FAILED);

    assertThat(found).containsExactly(FAILED, FIRST);
    verify(document, times(1)).asInputStream();
  }

  @Test
  void doesNotCheckTheDocumentTheModelCallFailedOn() {
    final var failedDocument = missing();
    final var snapshot = snapshot(user(content(FAILED, failedDocument), content(FIRST, missing())));

    final var found = UnavailableDocumentProbe.find(snapshot, FAILED);

    assertThat(found).containsExactly(FAILED, FIRST);
    verify(failedDocument, never()).asInputStream();
  }

  @Test
  void ignoresADocumentThatIsNotRestoredForTheModel() {
    final var live = mock(Document.class);
    final var snapshot = snapshot(user(DocumentContent.documentContent(live)));

    final var found = UnavailableDocumentProbe.find(snapshot, FAILED);

    assertThat(found).containsExactly(FAILED);
    verify(live, never()).asInputStream();
  }

  @Test
  void aProbeFailureThatIsNotAMissingDocumentPropagatesUnchanged() {
    final var failure = new ClientHttpException(503, "Unavailable");
    final var broken = mock(Document.class);
    when(broken.asInputStream()).thenThrow(failure);
    final var snapshot = snapshot(user(content(FIRST, missing()), content(SECOND, broken)));

    assertThatThrownBy(() -> UnavailableDocumentProbe.find(snapshot, FAILED)).isSameAs(failure);
  }
}
