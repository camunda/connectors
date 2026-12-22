/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.testutil.TestDocuments.createDocument;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolResult;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolCallEffect;
import io.camunda.connector.agenticai.aiagent.document.DocumentReferenceXmlTag;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.model.AgentFeatures;
import io.camunda.connector.agenticai.aiagent.model.AgentState;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentMarker;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.agenticai.aiagent.model.document.ResponseDocumentSelection;
import io.camunda.connector.agenticai.aiagent.model.document.UnsupportedDocumentReferenceException;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolKind;
import io.camunda.connector.agenticai.aiagent.tool.runtime.RuntimeToolExecution;
import io.camunda.connector.agenticai.aiagent.tool.runtime.RuntimeTools;
import io.camunda.connector.agenticai.testutil.TestAgentFeatures;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.runtime.core.document.ExternalDocument;
import io.camunda.connector.runtime.core.document.InlineDocument;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LocalToolCallExecutorTest {

  private static final AgentContext AGENT_CONTEXT =
      AgentContext.builder().state(AgentState.READY).build();

  private static final AgentContext TRACKED_AGENT_CONTEXT =
      AGENT_CONTEXT.withFeatures(List.of(AgentFeatures.DOCUMENTS));

  private static final Document KNOWN_DOCUMENT = createDocument("known", "known.txt");
  private static final AgentDocumentId KNOWN_ID = AgentDocumentId.of(KNOWN_DOCUMENT);
  private static final AgentContext AGENT_CONTEXT_WITH_DOCUMENT =
      AGENT_CONTEXT
          .withFeatures(List.of(AgentFeatures.DOCUMENTS))
          .withDocuments(
              AgentDocuments.empty()
                  .register(
                      List.of(
                          AgentDocument.of(
                              KNOWN_DOCUMENT,
                              AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID)))));

  private static final ToolCall RUNTIME_CALL =
      new ToolCall("runtime-1", "getWeather", Map.of("city", "Berlin")).withKind(ToolKind.RUNTIME);
  private static final ToolCall SECOND_RUNTIME_CALL =
      new ToolCall("runtime-2", "getDateTime", Map.of()).withKind(ToolKind.RUNTIME);
  private static final ToolCall REJECTED_CALL =
      new ToolCall("rejected-1", "unknownTool", Map.of())
          .withRejection("The tool 'unknownTool' does not exist.");
  private static final ToolCall PROCESS_CALL = new ToolCall("process-1", "someTask", Map.of());

  private static final DocumentHandlingResolver DOCUMENT_HANDLING_RESOLVER =
      TestDocuments.documentHandlingResolver();

  private RuntimeTools runtimeTools;
  private AgentExecutionContext executionContext;
  private LocalToolCallExecutor executor;

  @BeforeEach
  void setUp() {
    runtimeTools = mock(RuntimeTools.class);
    executionContext = mock(AgentExecutionContext.class);
    executor = new LocalToolCallExecutor(runtimeTools);
  }

  /**
   * Executes the calls with the document handling of the agent instance, like the request handler.
   */
  private List<ToolCallBatch.Entry> execute(AgentContext agentContext, List<ToolCall> calls) {
    return executor.execute(
        executionContext, agentContext, DOCUMENT_HANDLING_RESOLVER.resolve(agentContext), calls);
  }

  private static RuntimeToolExecution runtimeExecution(RuntimeToolResult result) {
    final var now = OffsetDateTime.parse("2026-10-05T10:00:00Z");
    return new RuntimeToolExecution(RUNTIME_CALL, result, now, now);
  }

  private static RuntimeToolExecution execution(ToolCall call, String text) {
    final var now = OffsetDateTime.parse("2026-10-05T10:00:00Z");
    return new RuntimeToolExecution(call, RuntimeToolResult.success(text), now, now);
  }

  @Test
  void executesTheRuntimeCallsOnce() {
    var runtimeCalls = List.of(RUNTIME_CALL, SECOND_RUNTIME_CALL);
    var executions =
        List.of(execution(RUNTIME_CALL, "Sunny"), execution(SECOND_RUNTIME_CALL, "15:00"));
    when(runtimeTools.execute(executionContext, AGENT_CONTEXT, runtimeCalls))
        .thenReturn(executions);

    var entries = execute(AGENT_CONTEXT, runtimeCalls);

    verify(runtimeTools, times(1)).execute(executionContext, AGENT_CONTEXT, runtimeCalls);
    verifyNoMoreInteractions(runtimeTools);
    assertThat(entries)
        .containsExactly(
            new ToolCallBatch.Entry(
                executions.get(0).toolCallResult(), ArrivedResultDocuments.none(), List.of()),
            new ToolCallBatch.Entry(
                executions.get(1).toolCallResult(), ArrivedResultDocuments.none(), List.of()));
  }

  @Test
  void keepsTheEffectsOfAResult() {
    var execution =
        runtimeExecution(
            RuntimeToolResult.success("loaded")
                .withEffect(ToolCallEffect.addDocumentContent(KNOWN_ID)));
    when(runtimeTools.execute(executionContext, AGENT_CONTEXT_WITH_DOCUMENT, List.of(RUNTIME_CALL)))
        .thenReturn(List.of(execution));

    var entries = execute(AGENT_CONTEXT_WITH_DOCUMENT, List.of(RUNTIME_CALL));

    assertThat(entries)
        .containsExactly(
            new ToolCallBatch.Entry(
                execution.toolCallResult(),
                ArrivedResultDocuments.none(),
                List.of(new ToolCallEffect.AddDocumentContent(KNOWN_ID))));
  }

  @Test
  void anErrorResultHasNoEffects() {
    when(runtimeTools.execute(executionContext, AGENT_CONTEXT, List.of(RUNTIME_CALL)))
        .thenReturn(List.of(runtimeExecution(RuntimeToolResult.error("no"))));

    var entries = execute(AGENT_CONTEXT, List.of(RUNTIME_CALL));

    assertThat(entries).singleElement().satisfies(entry -> assertThat(entry.effects()).isEmpty());
  }

  @Test
  void aResultMayNameTheDocumentsItReturns() {
    var returned = createDocument("returned", "returned.txt");
    var id = AgentDocumentId.of(returned);
    var execution =
        runtimeExecution(
            RuntimeToolResult.success(List.of(DocumentContent.documentContent(returned)))
                .withEffect(ToolCallEffect.addDocumentContent(id)));
    when(runtimeTools.execute(executionContext, TRACKED_AGENT_CONTEXT, List.of(RUNTIME_CALL)))
        .thenReturn(List.of(execution));

    var entries = execute(TRACKED_AGENT_CONTEXT, List.of(RUNTIME_CALL));

    assertThat(entries)
        .singleElement()
        .satisfies(entry ->
            assertThat(entry.effects()).containsExactly(new ToolCallEffect.AddDocumentContent(id)));
  }

  @Test
  void keepsTheSelectionOfAKnownDocumentForTheResponse() {
    var selection = new ResponseDocumentSelection("report", KNOWN_ID, "The report");
    var execution =
        runtimeExecution(
            RuntimeToolResult.success("ok")
                .withEffect(
                    ToolCallEffect.selectResponseDocument("report", KNOWN_ID, "The report")));
    when(runtimeTools.execute(executionContext, AGENT_CONTEXT_WITH_DOCUMENT, List.of(RUNTIME_CALL)))
        .thenReturn(List.of(execution));

    var entries = execute(AGENT_CONTEXT_WITH_DOCUMENT, List.of(RUNTIME_CALL));

    assertThat(entries)
        .singleElement()
        .satisfies(entry ->
            assertThat(entry.effects())
                .containsExactly(new ToolCallEffect.SelectResponseDocument(selection)));
  }

  @Test
  void aResultMayReturnADocumentAndSelectItForTheResponse() {
    var returned = createDocument("returned", "returned.txt");
    var id = AgentDocumentId.of(returned);
    var execution =
        runtimeExecution(
            RuntimeToolResult.success(List.of(DocumentContent.documentContent(returned)))
                .withEffect(ToolCallEffect.selectResponseDocument("created", id, null)));
    when(runtimeTools.execute(executionContext, TRACKED_AGENT_CONTEXT, List.of(RUNTIME_CALL)))
        .thenReturn(List.of(execution));

    var entries = execute(TRACKED_AGENT_CONTEXT, List.of(RUNTIME_CALL));

    assertThat(entries)
        .singleElement()
        .satisfies(entry ->
            assertThat(entry.effects())
                .containsExactly(
                    new ToolCallEffect.SelectResponseDocument(
                        new ResponseDocumentSelection("created", id, null))));
  }

  @Test
  void anAgentThatDoesNotTrackItsDocumentsTakesEveryKindOfDocumentFromAResult() {
    var inline = new InlineDocument("inline", "inline.txt", "text/plain");
    var external =
        new ExternalDocument("https://example.com/report.pdf", "report.pdf", url -> null);
    var execution =
        runtimeExecution(
            RuntimeToolResult.success(
                List.of(
                    DocumentContent.documentContent(inline),
                    DocumentContent.documentContent(external))));
    when(runtimeTools.execute(executionContext, AGENT_CONTEXT, List.of(RUNTIME_CALL)))
        .thenReturn(List.of(execution));

    var entries = execute(AGENT_CONTEXT, List.of(RUNTIME_CALL));

    assertThat(entries)
        .containsExactly(
            new ToolCallBatch.Entry(
                execution.toolCallResult(),
                new ArrivedResultDocuments(
                    List.of(),
                    List.of(
                        TextContent.textContent(
                            DocumentReferenceXmlTag.from(inline, "runtime-1", "getWeather")
                                .toXml()),
                        DocumentContent.documentContent(inline),
                        TextContent.textContent(
                            DocumentReferenceXmlTag.from(external, "runtime-1", "getWeather")
                                .toXml()),
                        DocumentContent.documentContent(external))),
                List.of()));
  }

  @Test
  void anAgentThatTracksItsDocumentsRejectsAnExternalDocumentOfAResultWithTheNameOfTheTool() {
    var external =
        new ExternalDocument("https://example.com/report.pdf", "report.pdf", url -> null);
    when(runtimeTools.execute(executionContext, TRACKED_AGENT_CONTEXT, List.of(RUNTIME_CALL)))
        .thenReturn(
            List.of(
                runtimeExecution(
                    RuntimeToolResult.success(
                        List.of(DocumentContent.documentContent(external))))));

    assertThatThrownBy(() -> execute(TRACKED_AGENT_CONTEXT, List.of(RUNTIME_CALL)))
        .isInstanceOf(UnsupportedDocumentReferenceException.class)
        .hasMessage(
            "Only Camunda documents can be passed to the AI Agent, but the result of the tool 'getWeather' contains an external document.");
  }

  @Test
  void anAgentThatTracksItsDocumentsRejectsAnInlineDocumentNestedInAnObjectOfAResult() {
    var inline = new InlineDocument("inline", "inline.txt", "text/plain");
    when(runtimeTools.execute(executionContext, TRACKED_AGENT_CONTEXT, List.of(RUNTIME_CALL)))
        .thenReturn(
            List.of(
                runtimeExecution(
                    RuntimeToolResult.success(
                        List.of(ObjectContent.objectContent(Map.of("file", inline)))))));

    assertThatThrownBy(() -> execute(TRACKED_AGENT_CONTEXT, List.of(RUNTIME_CALL)))
        .isInstanceOf(UnsupportedDocumentReferenceException.class)
        .hasMessage(
            "Only Camunda documents can be passed to the AI Agent, but the result of the tool 'getWeather' contains an inline document.");
  }

  @Test
  void anAgentThatTracksItsDocumentsRejectsAnExternalDocumentOfAResultThatAsksForContent() {
    var external =
        new ExternalDocument("https://example.com/report.pdf", "report.pdf", url -> null);
    when(runtimeTools.execute(executionContext, TRACKED_AGENT_CONTEXT, List.of(RUNTIME_CALL)))
        .thenReturn(
            List.of(
                runtimeExecution(
                    RuntimeToolResult.success(List.of(DocumentContent.documentContent(external)))
                        .withEffect(
                            ToolCallEffect.addDocumentContent(AgentDocumentId.of("doc_1"))))));

    assertThatThrownBy(() -> execute(TRACKED_AGENT_CONTEXT, List.of(RUNTIME_CALL)))
        .isInstanceOf(UnsupportedDocumentReferenceException.class)
        .hasMessage(
            "Only Camunda documents can be passed to the AI Agent, but the result of the tool 'getWeather' contains an external document.");
  }

  @Test
  void rejectsTheEffectsOfAResultOfAnAgentThatDoesNotTrackItsDocuments() {
    var returned = createDocument("returned", "returned.txt");
    var id = AgentDocumentId.of(returned);
    var execution =
        runtimeExecution(
            RuntimeToolResult.success(List.of(DocumentContent.documentContent(returned)))
                .withEffect(ToolCallEffect.addDocumentContent(id)));
    when(runtimeTools.execute(executionContext, AGENT_CONTEXT, List.of(RUNTIME_CALL)))
        .thenReturn(List.of(execution));

    assertThatThrownBy(() -> execute(AGENT_CONTEXT, List.of(RUNTIME_CALL)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(
            "The runtime tool 'getWeather' refers to a document by its id, which an agent instance that does not track its documents does not support");
  }

  @Test
  void aRejectedCallFailsBeforeAnyRuntimeToolRuns() {
    var calls = List.of(RUNTIME_CALL, REJECTED_CALL);

    assertThatThrownBy(() -> execute(AGENT_CONTEXT, calls))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("rejected-1")
        .hasMessageContaining("REJECTED");

    verifyNoInteractions(runtimeTools);
  }

  @Test
  void aRejectedCallOfARuntimeToolFailsBeforeAnyRuntimeToolRuns() {
    var calls = List.of(RUNTIME_CALL.withRejection("The call is not allowed."));

    assertThatThrownBy(() -> execute(AGENT_CONTEXT, calls))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("runtime-1");

    verifyNoInteractions(runtimeTools);
  }

  @Test
  void noCallsGiveNoEntriesAndNoRuntimeToolCall() {
    var entries = execute(AGENT_CONTEXT, List.of());

    assertThat(entries).isEmpty();
    verifyNoInteractions(runtimeTools);
  }

  @Test
  void aProcessCallFailsBeforeAnyRuntimeToolRuns() {
    var calls = List.of(RUNTIME_CALL, PROCESS_CALL);

    assertThatThrownBy(() -> execute(AGENT_CONTEXT, calls))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("process-1")
        .hasMessageContaining("someTask");

    verifyNoInteractions(runtimeTools);
  }

  private record Attachment(String name, Document file) {}

  @Test
  void aTrackedInstanceRegistersTheDocumentInATypedRecordOfAResult() {
    final var tracked =
        AgentContext.builder()
            .state(AgentState.READY)
            .features(TestAgentFeatures.DOCUMENT_REFERENCES_ON)
            .build();
    final var document = TestDocuments.createDocument("content", "report.txt");
    final var content = ObjectContent.objectContent(new Attachment("report", document));
    final var now = OffsetDateTime.parse("2026-10-05T10:00:00Z");
    final var calls = List.of(RUNTIME_CALL);
    when(runtimeTools.execute(executionContext, tracked, calls))
        .thenReturn(
            List.of(
                new RuntimeToolExecution(
                    RUNTIME_CALL, RuntimeToolResult.success(List.of(content)), now, now)));

    final var entries = execute(tracked, calls);

    assertThat(entries)
        .containsExactly(
            new ToolCallBatch.Entry(
                ToolCallResultContent.builder()
                    .id("runtime-1")
                    .name("getWeather")
                    .content(
                        List.of(
                            ObjectContent.objectContent(
                                Map.of(
                                    "name",
                                    "report",
                                    "file",
                                    new AgentDocumentMarker(
                                            AgentDocumentId.of(document),
                                            DocumentDelivery.REFERENCE)
                                        .toMap()))))
                    .completedAt(now)
                    .build(),
                new ArrivedResultDocuments(
                    List.of(
                        AgentDocument.of(
                            document, AgentDocumentOrigin.toolCall("getWeather", "runtime-1"))),
                    List.of()),
                List.of()));
  }

  @Test
  void anUntrackedInstanceFindsTheDocumentInATypedRecordOfAResult() {
    final var document = TestDocuments.createDocument("content", "report.txt");
    final var content = ObjectContent.objectContent(new Attachment("report", document));
    final var now = OffsetDateTime.parse("2026-10-05T10:00:00Z");
    final var calls = List.of(RUNTIME_CALL);
    when(runtimeTools.execute(executionContext, AGENT_CONTEXT, calls))
        .thenReturn(
            List.of(
                new RuntimeToolExecution(
                    RUNTIME_CALL, RuntimeToolResult.success(List.of(content)), now, now)));

    final var entries = execute(AGENT_CONTEXT, calls);

    assertThat(entries)
        .containsExactly(
            new ToolCallBatch.Entry(
                ToolCallResultContent.builder()
                    .id("runtime-1")
                    .name("getWeather")
                    .content(List.of(content))
                    .completedAt(now)
                    .build(),
                new ArrivedResultDocuments(
                    List.of(),
                    List.of(
                        TextContent.textContent(
                            DocumentReferenceXmlTag.from(document, "runtime-1", "getWeather")
                                .toXml()),
                        DocumentContent.documentContent(document))),
                List.of()));
  }
}
