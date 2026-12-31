/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.api.document.Document;
import org.junit.jupiter.api.Test;

class AgentDocumentUnreadableExceptionTest {

  @Test
  void namesTheAgentDocumentOfADocumentRestoredForTheModelCall() {
    final var id = AgentDocumentId.of("doc_000000000001");

    final var cause =
        AgentDocumentUnreadableException.causeFor(new RestoredDocument(id, mock(Document.class)));

    assertThat(cause).isNotNull();
    assertThat(cause.documentId()).isEqualTo(id);
    assertThat(cause).hasNoCause();
  }

  @Test
  void isNoCauseForADocumentThatWasNotRestoredForTheModelCall() {
    assertThat(AgentDocumentUnreadableException.causeFor(mock(Document.class))).isNull();
  }
}
