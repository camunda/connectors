/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.agenticai.aiagent.agentinstance.ToolCallArgumentDocument;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentState;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.testutil.TestAgentFeatures;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.api.document.Document;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The documents that tool calls got in their arguments, per document handling. */
class ArgumentDocumentsTest {

  private final Document first = TestDocuments.createDocument("first", "first.txt");
  private final Document second = TestDocuments.createDocument("second", "second.txt");
  private final AgentContext tracking =
      AgentContext.builder()
          .state(AgentState.READY)
          .features(TestAgentFeatures.DOCUMENT_REFERENCES_ON)
          .build()
          .withDocuments(
              AgentDocuments.empty()
                  .register(
                      List.of(
                          AgentDocument.of(
                              first, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID)),
                          AgentDocument.of(
                              second, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID)))));
  private final DocumentHandling trackedHandling =
      TestDocuments.documentHandlingResolver().resolve(tracking);

  private static Map<String, Object> handleOf(Document document) {
    return Map.of("type", AgentDocumentHandle.TYPE, "id", AgentDocumentId.of(document).value());
  }

  private static ToolCall call(String id, Map<String, Object> arguments) {
    return new ToolCall(id, "tool", arguments);
  }

  private Map<String, List<ToolCallArgumentDocument>> tracked(ToolCall... calls) {
    return trackedHandling.argumentDocuments(
        List.of(calls), tracking, TestDocuments.documentFactory());
  }

  @Test
  void theDocumentsOfTheHandlesInTheArgumentsAreTheArgumentDocumentsOfTheCall() {
    final var result =
        tracked(
            call("call-1", Map.of("file", handleOf(first), "files", List.of(handleOf(second)))));

    assertThat(result).containsOnlyKeys("call-1");
    assertThat(result.get("call-1"))
        .extracting(argumentDocument -> argumentDocument.handle().id())
        .containsExactlyInAnyOrder(
            AgentDocumentId.of(first).value(), AgentDocumentId.of(second).value());
    assertThat(result.get("call-1"))
        .extracting(argumentDocument -> AgentDocumentId.of(argumentDocument.document()))
        .containsExactlyInAnyOrder(AgentDocumentId.of(first), AgentDocumentId.of(second));
  }

  @Test
  void aDocumentThatTheArgumentsNameTwiceIsOneArgumentDocument() {
    final var result =
        tracked(call("call-1", Map.of("file", handleOf(first), "again", List.of(handleOf(first)))));

    assertThat(result.get("call-1")).hasSize(1);
  }

  @Test
  void theHandleOfAnArgumentDocumentIsTheHandleThatTheModelReadForTheDocument() {
    final var result = tracked(call("call-1", Map.of("file", handleOf(first))));

    assertThat(result.get("call-1"))
        .singleElement()
        .extracting(ToolCallArgumentDocument::handle)
        .isEqualTo(AgentDocumentHandle.of(tracking.documents(), AgentDocumentId.of(first)));
  }

  @Test
  void aRejectedCallAndACallWithoutAKnownDocumentHaveNoEntry() {
    final var unknown =
        Map.<String, Object>of("type", AgentDocumentHandle.TYPE, "id", "doc_ffffffffffff");
    final var rejected = call("call-1", Map.of("file", handleOf(first))).withRejection("no tool");
    final var withUnknownHandle = call("call-2", Map.of("file", unknown));
    final var withoutHandle = call("call-3", Map.of("text", "plain"));

    assertThat(tracked(rejected, withUnknownHandle, withoutHandle)).isEmpty();
  }

  @Test
  void oddArgumentsGiveNoEntryAndDoNotThrow() {
    final var odd = new HashMap<String, Object>();
    odd.put("nothing", null);
    odd.put("number", 7);
    odd.put("broken", "{not json");
    odd.put("handleWithoutId", Map.of("type", AgentDocumentHandle.TYPE));

    assertThat(tracked(call("call-1", odd))).isEmpty();
  }

  @Test
  void aHandlingThatDoesNotTrackItsDocumentsHasNoArgumentDocuments() {
    final var untracked = AgentContext.builder().state(AgentState.READY).build();
    final var untrackedHandling = TestDocuments.documentHandlingResolver().resolve(untracked);

    assertThat(
            untrackedHandling.argumentDocuments(
                List.of(call("call-1", Map.of("file", handleOf(first)))),
                untracked,
                TestDocuments.documentFactory()))
        .isEmpty();
  }
}
