/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.ExternalDocument;
import io.camunda.connector.runtime.core.document.InlineDocument;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class UnsupportedDocumentReferenceExceptionTest {

  private static final Document EXTERNAL =
      new ExternalDocument("https://example.com/report.pdf?token=secret", "report.pdf", u -> null);
  private static final Document INLINE =
      new InlineDocument("secret content", "report.txt", "text/plain");

  @Test
  void onlyCamundaDocumentsAreSupported() {
    final var camundaDocument =
        new DocumentFactoryImpl(InMemoryDocumentStore.INSTANCE)
            .create(DocumentCreationRequest.from("data".getBytes(StandardCharsets.UTF_8)).build());

    assertThat(AgentDocument.isSupported(camundaDocument)).isTrue();
    assertThat(AgentDocument.isSupported(camundaDocument.reference())).isTrue();
    assertThat(AgentDocument.isSupported(EXTERNAL)).isFalse();
    assertThat(AgentDocument.isSupported(INLINE)).isFalse();
  }

  private static UnsupportedDocumentReferenceException ingesting(
      Document document, AgentDocumentOrigin origin) {
    return catchThrowableOfType(
        UnsupportedDocumentReferenceException.class,
        () -> AgentDocument.ingest(List.of(document), origin));
  }

  @Test
  void namesTheKindOfTheDocumentAndTheUserPrompt() {
    final var origin = AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID);

    assertThat(ingesting(EXTERNAL, origin))
        .hasMessage(
            "Only Camunda documents can be passed to the AI Agent, but the user prompt contains an external document.");
    assertThat(ingesting(INLINE, origin))
        .hasMessage(
            "Only Camunda documents can be passed to the AI Agent, but the user prompt contains an inline document.");
  }

  @Test
  void namesTheToolOfTheResultWhenItHasOne() {
    final var origin = AgentDocumentOrigin.toolCall("getReport", "c1");

    assertThat(ingesting(INLINE, origin))
        .hasMessage(
            "Only Camunda documents can be passed to the AI Agent, but the result of the tool 'getReport' contains an inline document.");
    assertThat(ingesting(EXTERNAL, origin))
        .hasMessage(
            "Only Camunda documents can be passed to the AI Agent, but the result of the tool 'getReport' contains an external document.");
  }

  @Test
  void leavesOutTheToolOfAResultWithoutAName() {
    assertThat(ingesting(EXTERNAL, AgentDocumentOrigin.toolCall(null, "c1")))
        .hasMessage(
            "Only Camunda documents can be passed to the AI Agent, but the result of a tool contains an external document.");
    assertThat(ingesting(INLINE, AgentDocumentOrigin.toolCall(" ", "c1")))
        .hasMessage(
            "Only Camunda documents can be passed to the AI Agent, but the result of a tool contains an inline document.");
  }

  @Test
  void carriesTheErrorCodeTheJobFailsWith() {
    assertThat(
            ingesting(EXTERNAL, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID))
                .getErrorCode())
        .isEqualTo("UNSUPPORTED_DOCUMENT_REFERENCE");
  }

  @Test
  void namesTheEvent() {
    assertThat(ingesting(EXTERNAL, AgentDocumentOrigin.event(TestDocuments.MESSAGE_ID)))
        .hasMessage(
            "Only Camunda documents can be passed to the AI Agent, but an event contains an external document.");
  }
}
