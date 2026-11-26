/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.testutil.TestAgentFeatures;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import java.util.List;
import org.junit.jupiter.api.Test;

class DocumentHandlingResolverTest {

  private static final AgentContext TRACKED =
      AgentContext.empty().withFeatures(TestAgentFeatures.DOCUMENT_REFERENCES_ON);
  private static final AgentContext UNTRACKED = AgentContext.empty();

  @Test
  void resolvesTheDocumentHandlingOfAnAgentInstanceByItsDocumentsFeature() {
    final var documentHandlingResolver = TestDocuments.documentHandlingResolver();

    assertThat(documentHandlingResolver.resolve(TRACKED))
        .isInstanceOf(TrackedDocumentHandling.class);
    assertThat(documentHandlingResolver.resolve(UNTRACKED))
        .isInstanceOf(UntrackedDocumentHandling.class);
  }

  @Test
  void theHandlingOfAnUntrackedInstanceExtractsTheDocumentsOfAProcessResultWithTheGivenExtractor() {
    final var document = TestDocuments.createDocument("report", "report.txt");
    final var result =
        ToolCallResult.builder().id("call-1").name("search").content("found it").build();
    final var extractor = mock(ToolCallResultDocumentExtractor.class);
    when(extractor.extractDocuments(any()))
        .thenReturn(
            List.of(
                new ToolCallResultDocumentExtractor.ToolCallDocuments(
                    "call-1", "search", List.of(document))));
    final var documentHandlingResolver =
        new DocumentHandlingResolver(
            TestDocuments.objectHandleRenderer(),
            extractor,
            new ToolCallResultsInputBuilder(),
            TestDocuments.documentExpander());

    final var entry = documentHandlingResolver.resolve(UNTRACKED).processToolCallEntry(result);

    assertThat(entry.extractedDocuments()).containsExactly(document);
  }

  @Test
  void theHandlingOfAnUntrackedInstanceHandsTheWindowToTheModelAsItIs() {
    final var window =
        new ConversationSnapshot(
            List.of(
                UserMessage.builder()
                    .content(
                        List.of(
                            DocumentContent.documentContent(
                                TestDocuments.createDocument("hello", "hello.txt"))))
                    .build()),
            List.of());

    assertThat(
            TestDocuments.documentHandlingResolver()
                .resolve(UNTRACKED)
                .expand(window, UNTRACKED, TestDocuments.documentFactory()))
        .isSameAs(window);
  }
}
