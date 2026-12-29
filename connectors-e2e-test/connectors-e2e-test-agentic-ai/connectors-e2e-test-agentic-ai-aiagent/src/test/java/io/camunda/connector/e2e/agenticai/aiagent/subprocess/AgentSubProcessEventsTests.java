/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. Camunda licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.camunda.connector.e2e.agenticai.aiagent.subprocess;

import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowAssertions.agentDocumentIdOf;
import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowAssertions.assertNoDocumentInternalsInLlmRequests;
import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowAssertions.awaitCommittedHistory;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolCallResultDocumentAssertions.assertHandleOf;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolCallResultDocumentAssertions.parseDocumentHandle;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.client.api.command.AgentInstanceHistoryContent;
import io.camunda.client.api.search.enums.AgentInstanceHistoryRole;
import io.camunda.connector.agenticai.aiagent.memory.conversation.inprocess.InProcessConversationContext;
import io.camunda.connector.agenticai.aiagent.model.AgentMetrics;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentMarker;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.message.MessageId;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.e2e.ElementTemplate;
import io.camunda.connector.e2e.ZeebeTest;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.ToolCall;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.Turn;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsRecordedConversation;
import io.camunda.connector.e2e.agenticai.assertj.AgentSubProcessResponseAssert;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.process.test.api.CamundaAssert;
import io.camunda.process.test.api.CamundaProcessTestContext;
import io.camunda.process.test.api.assertions.JobSelectors;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;

/**
 * End-to-end coverage of the agentic-AI event-handling contract: non-interrupting message-triggered
 * event sub-processes inside the AI Agent ad-hoc sub-process (AHSP). All scenarios run on a single
 * BPMN — {@code agentic-ai-ahsp-connectors-event.bpmn} — which mirrors the realistic connector tool
 * setup (SuperfluxProduct, Search_The_Web, etc.) with a user-feedback loop, plus a {@code
 * Pending_Tool} service task whose job tests intentionally hold to keep the AHSP open while events
 * are published.
 *
 * <p>Scenarios validated:
 *
 * <ul>
 *   <li>Event message published <em>before</em> AHSP activation (buffered, correlates on entry).
 *   <li>Event during in-flight tool execution with {@code WAIT_FOR_TOOL_CALL_RESULTS} (default).
 *   <li>Event during tool execution with {@code INTERRUPT_TOOL_CALLS} ("Cancel tool calls").
 *   <li>Event with empty payload — agent inserts a synthetic placeholder UserMessage (one variant
 *       per behavior, since the synthetic message text differs).
 *   <li>Multiple events on a single AHSP iteration — order preserved.
 *   <li>Event with a Camunda document nested in its payload — the document is handled as in a tool
 *       result.
 * </ul>
 *
 * <p>Each scenario asserts the expected chat conversation, agent metrics and response text, the
 * user-feedback worker firing exactly once, and the inner-instance scoping invariant via {@link
 * #assertNoToolCallVariableLeakToProcessScope(ZeebeTest)} — the direct check for the regression
 * introduced in 8.9.1 (<a
 * href="https://github.com/camunda/camunda/issues/51939">camunda/camunda#51939</a>).
 *
 * <p>For "during execution" scenarios the {@code Pending_Tool} job is left unhandled (no worker
 * registered). The test publishes the event message while the job is waiting, then either completes
 * the job via {@link CamundaProcessTestContext#completeJob} ({@code WAIT_FOR_TOOL_CALL_RESULTS}) or
 * leaves it for the engine to cancel ({@code INTERRUPT_TOOL_CALLS}).
 */
@SlowTest
public class AgentSubProcessEventsTests extends BaseAgentSubProcessTest {

  @Value("classpath:agentic-ai-ahsp-connectors-event.bpmn")
  private Resource testProcessWithEvents;

  @Autowired private CamundaProcessTestContext processTestContext;
  @Autowired private DocumentFactory documentFactory;

  private static final ObjectMapper PLAIN_OBJECT_MAPPER = new ObjectMapper();

  private static final String EVENT_MESSAGE_NAME = "ai-agent-message";
  private static final String EVENT_PAYLOAD = "Stop using tools and answer immediately.";

  private static final String INITIAL_USER_PROMPT = "Explore some of your tools!";
  private static final String FINAL_AI_RESPONSE = "Alright, I will stop and respond directly.";
  private static final String SUPERFLUX_TOOL_NAME = "SuperfluxProduct";
  private static final String SUPERFLUX_TOOL_ARGS = "{\"a\": 5, \"b\": 3}";
  private static final String SUPERFLUX_TOOL_RESULT = "24";
  private static final String SUPERFLUX_TOOL_CALL_ID = "superflux111";
  private static final String PENDING_TOOL_NAME = "Pending_Tool";
  private static final String PENDING_TOOL_RESULT = "Pending tool completed externally.";
  private static final String PENDING_TOOL_CALL_ID = "pending222";

  private static final String EVENT_CONTENT_EMPTY_WAIT =
      "An event was triggered but no content was returned."
          + " Execution waited for all in-flight tool executions to complete before proceeding.";
  private static final String EVENT_CONTENT_EMPTY_INTERRUPT =
      "An event was triggered but no content was returned."
          + " All in-flight tool executions were canceled.";
  private static final String CANCELLED_TOOL_RESULT = "Tool execution was canceled.";

  private static final String EVENT_NOTE = "The signed contract arrived.";
  private static final String EVENT_FILE = "contract.txt";

  private static AgentMetrics twoIterationMetrics(int toolCalls) {
    return new AgentMetrics(2, new AgentMetrics.TokenUsage(110, 220), toolCalls);
  }

  /** Re-rolled per test method to keep message correlations isolated. */
  private String eventCorrelationKey;

  @BeforeEach
  void rollCorrelationKey() {
    eventCorrelationKey = "ai-agent-event-correlation-" + UUID.randomUUID();
  }

  /**
   * Event message is buffered before the process is started. When the AHSP enters and creates the
   * message subscription, the buffered message correlates immediately and the event SP fires —
   * usually before the agent's first chat call, so the event UserMessage lands next to the initial
   * user prompt rather than after the tool results.
   */
  @Test
  void eventBeforeProcessActivation_withPayload() throws Exception {
    OpenAiCompletionsChatModelStubs.stubConversation(
        Turn.toolCalls(
            "I will use the superflux tool.",
            10,
            20,
            ToolCall.of(SUPERFLUX_TOOL_CALL_ID, SUPERFLUX_TOOL_NAME, SUPERFLUX_TOOL_ARGS)),
        Turn.text(FINAL_AI_RESPONSE, 100, 200));
    enqueueUserFeedback(userSatisfiedFeedback());

    publishEventMessage(EVENT_PAYLOAD);
    final var zeebeTest = startProcessInstance(e -> e);

    awaitProcessCompletion(zeebeTest);

    assertCompleted(
        zeebeTest,
        1,
        ExpectedMessage.system(SYSTEM_PROMPT),
        ExpectedMessage.user(INITIAL_USER_PROMPT),
        ExpectedMessage.user(EVENT_PAYLOAD),
        ExpectedMessage.assistantWithToolCalls(
            "I will use the superflux tool.", SUPERFLUX_TOOL_NAME),
        ExpectedMessage.toolCallResult(SUPERFLUX_TOOL_CALL_ID, SUPERFLUX_TOOL_RESULT));
  }

  /** Default {@code WAIT_FOR_TOOL_CALL_RESULTS}: agent waits for all tools before proceeding. */
  @Test
  void eventDuringToolExecution_waitForToolCallResults_withPayload() throws Exception {
    runEventDuringExecution(EVENT_PAYLOAD, EVENT_PAYLOAD, PENDING_TOOL_RESULT);
  }

  /**
   * Empty event payload with {@code WAIT_FOR_TOOL_CALL_RESULTS}: agent inserts the synthetic
   * placeholder UserMessage that ends with " Execution waited for all in-flight tool executions to
   * complete before proceeding."
   */
  @Test
  void eventDuringToolExecution_emptyPayload() throws Exception {
    runEventDuringExecution("", EVENT_CONTENT_EMPTY_WAIT, PENDING_TOOL_RESULT);
  }

  /**
   * {@code INTERRUPT_TOOL_CALLS} (label "Cancel tool calls"): when the event arrives while a tool
   * is still in flight, the agent emits a synthetic cancelled result for the missing tool and
   * proceeds. The engine cancels the pending {@code Pending_Tool} as part of AHSP completion — the
   * test does not complete the captured job.
   */
  @Test
  void eventDuringToolExecution_cancelToolCalls_withPayload() throws Exception {
    runEventDuringExecutionWithCancel(EVENT_PAYLOAD, EVENT_PAYLOAD);
  }

  /**
   * {@code INTERRUPT_TOOL_CALLS} with an empty payload: the agent inserts the synthetic placeholder
   * UserMessage that ends with " All in-flight tool executions were canceled." (the
   * interrupt-specific variant of {@code EVENT_CONTENT_EMPTY}).
   */
  @Test
  void eventDuringToolExecution_cancelToolCalls_emptyPayload() throws Exception {
    runEventDuringExecutionWithCancel("", EVENT_CONTENT_EMPTY_INTERRUPT);
  }

  /**
   * Two events arrive on the same subscription during a single AHSP iteration. The agent partitions
   * {@code toolCallResults} into id-bearing tool results and id-less event entries ({@code
   * AgentMessagesHandlerImpl#addUserMessages}); each event becomes its own UserMessage and the
   * published order must be preserved in the chat request.
   */
  @Test
  void multipleEventsDuringToolExecution_preservesOrder() throws Exception {
    final var firstEventPayload = "First event arrived.";
    final var secondEventPayload = "Second event arrived.";

    OpenAiCompletionsChatModelStubs.stubConversation(
        Turn.toolCalls(
            "Calling the superflux and pending tools.",
            10,
            20,
            ToolCall.of(SUPERFLUX_TOOL_CALL_ID, SUPERFLUX_TOOL_NAME, SUPERFLUX_TOOL_ARGS),
            ToolCall.of(PENDING_TOOL_CALL_ID, PENDING_TOOL_NAME, "{}")),
        Turn.text(FINAL_AI_RESPONSE, 100, 200));
    enqueueUserFeedback(userSatisfiedFeedback());

    final var zeebeTest = startProcessInstance(e -> e);

    awaitPendingToolJobCreated(zeebeTest);

    publishEventMessage(firstEventPayload);
    awaitEventSubprocessCompletions(zeebeTest, 1);
    publishEventMessage(secondEventPayload);
    awaitEventSubprocessCompletions(zeebeTest, 2);

    completePendingToolJob(PENDING_TOOL_RESULT);

    awaitProcessCompletion(zeebeTest);

    assertCompleted(
        zeebeTest,
        2,
        ExpectedMessage.system(SYSTEM_PROMPT),
        ExpectedMessage.user(INITIAL_USER_PROMPT),
        ExpectedMessage.assistantWithToolCalls(
            "Calling the superflux and pending tools.", SUPERFLUX_TOOL_NAME, PENDING_TOOL_NAME),
        ExpectedMessage.toolCallResult(SUPERFLUX_TOOL_CALL_ID, SUPERFLUX_TOOL_RESULT),
        ExpectedMessage.toolCallResult(PENDING_TOOL_CALL_ID, PENDING_TOOL_RESULT),
        ExpectedMessage.user(firstEventPayload),
        ExpectedMessage.user(secondEventPayload));
  }

  /**
   * An event carries a Camunda document nested in its payload, and the agent instance tracks its
   * documents. The event is handled like a tool result: the model reads the payload with the handle
   * of the document in place, without a preamble, without a message with the content and without
   * the handle repeated anywhere else. The stored conversation holds the payload with the marker of
   * the document in place, the document is registered with the event as its origin, and the history
   * of the agent instance shows the payload as the model read it, followed by the document once.
   */
  @Test
  void eventWithADocument_showsTheHandleInPlaceOnly() throws Exception {
    final var document =
        documentFactory.create(
            DocumentCreationRequest.from("signed".getBytes(StandardCharsets.UTF_8))
                .contentType("text/plain")
                .fileName(EVENT_FILE)
                .build());
    // the payload as a process variable: the document as its Camunda document reference
    final Map<String, Object> payload =
        PLAIN_OBJECT_MAPPER.readValue(
            objectMapper.writeValueAsString(
                Map.of("note", EVENT_NOTE, "attachments", List.of(document))),
            new TypeReference<>() {});
    assertThat(PLAIN_OBJECT_MAPPER.writeValueAsString(payload)).contains("camunda.document.type");

    OpenAiCompletionsChatModelStubs.stubConversation(
        Turn.toolCalls(
            "Calling the superflux and pending tools.",
            10,
            20,
            ToolCall.of(SUPERFLUX_TOOL_CALL_ID, SUPERFLUX_TOOL_NAME, SUPERFLUX_TOOL_ARGS),
            ToolCall.of(PENDING_TOOL_CALL_ID, PENDING_TOOL_NAME, "{}")),
        Turn.text(FINAL_AI_RESPONSE, 100, 200));
    enqueueUserFeedback(userSatisfiedFeedback());

    final var zeebeTest = startProcessInstance(e -> e);

    awaitPendingToolJobCreated(zeebeTest);
    publishEventMessage(payload);
    awaitEventSubprocessCompletions(zeebeTest, 1);
    completePendingToolJob(PENDING_TOOL_RESULT);

    awaitProcessCompletion(zeebeTest);

    final var recorded = OpenAiCompletionsRecordedConversation.recorded();
    assertThat(recorded.modelCallCount()).isEqualTo(2);
    assertNoDocumentInternalsInLlmRequests(recorded.providerNeutralRequests());

    // the event is the last message: no message with a preamble or the content follows it
    final var messages = recorded.lastRequest().messages();
    assertThat(messages)
        .extracting(m -> m.role())
        .containsExactly("system", "user", "assistant", "tool", "tool", "user");

    // the event message is the payload only, with the handle in place
    final var eventParts = messages.getLast().contentParts();
    assertThat(eventParts).as("the parts of the event message").hasSize(1);
    assertThat(eventParts.getFirst().path("type").asText()).isEqualTo("text");
    final var eventText = eventParts.getFirst().path("text").asText();
    final var eventTree = PLAIN_OBJECT_MAPPER.readTree(eventText);
    final var handle = parseDocumentHandle(eventText);
    JSONAssert.assertEquals(
        PLAIN_OBJECT_MAPPER.writeValueAsString(
            Map.of(
                "note",
                EVENT_NOTE,
                "attachments",
                List.of(PLAIN_OBJECT_MAPPER.readTree(handle.text())))),
        eventText,
        JSONCompareMode.STRICT);

    // the request shows the document once
    final var idPattern = Pattern.compile(Pattern.quote(handle.id().value()));
    assertThat(
            messages.stream()
                .mapToLong(m -> idPattern.matcher(m.textContent()).results().count())
                .sum())
        .as("occurrences of the document id in the messages")
        .isEqualTo(1);

    final var agentInstanceKey = new AtomicLong();
    final var eventMessageId = new AtomicReference<MessageId>();
    assertAgentResponse(
        zeebeTest,
        agentResponse -> {
          AgentSubProcessResponseAssert.assertThat(agentResponse)
              .isReady()
              .hasMetrics(twoIterationMetrics(2))
              .hasResponseText(FINAL_AI_RESPONSE)
              .hasOnlyAgentDocumentSatisfying(registered -> {
                assertHandleOf(registered, handle, EVENT_FILE, "text/plain", null);
                assertThat(registered.origin())
                    .isInstanceOfSatisfying(
                        AgentDocumentOrigin.Event.class,
                        origin -> eventMessageId.set(origin.messageId()));
              });

          // the stored event message holds the payload with the marker of the document in place
          assertThat(agentResponse.context().conversation())
              .isInstanceOfSatisfying(
                  InProcessConversationContext.class,
                  conversation -> {
                    final var stored =
                        conversation.messages().stream()
                            .filter(UserMessage.class::isInstance)
                            .map(UserMessage.class::cast)
                            .filter(m -> m.id().equals(eventMessageId.get()))
                            .toList();
                    assertThat(stored).as("the stored event message").singleElement();
                    assertThat(stored.getFirst().content())
                        .singleElement()
                        .isInstanceOfSatisfying(
                            ObjectContent.class,
                            content ->
                                assertThat(content.content())
                                    .isEqualTo(
                                        Map.of(
                                            "note",
                                            EVENT_NOTE,
                                            "attachments",
                                            List.of(
                                                Map.of(
                                                    "type",
                                                    AgentDocumentMarker.TYPE,
                                                    "id",
                                                    handle.id().value())))));
                  });
          agentInstanceKey.set(agentResponse.context().metadata().agentInstanceKey().value());
        });

    // the history shows the payload as the model read it, followed by the document once
    final var history =
        awaitCommittedHistory(camundaClient, agentInstanceKey.get(), FINAL_AI_RESPONSE);
    final var eventItems =
        history.stream()
            .filter(item -> item.getRole() == AgentInstanceHistoryRole.USER)
            .filter(item ->
                item.getContent().stream()
                    .anyMatch(AgentInstanceHistoryContent.DocumentContent.class::isInstance))
            .toList();
    assertThat(eventItems).as("history items with a document").singleElement();
    final var eventBlocks = eventItems.getFirst().getContent();
    assertThat(eventBlocks).hasSize(2);
    assertThat(eventBlocks.get(0))
        .isInstanceOfSatisfying(
            AgentInstanceHistoryContent.ObjectContent.class,
            object ->
                assertThat(PLAIN_OBJECT_MAPPER.<JsonNode>valueToTree(object.getObject()))
                    .isEqualTo(eventTree));
    assertThat(eventBlocks.get(1))
        .isInstanceOfSatisfying(
            AgentInstanceHistoryContent.DocumentContent.class,
            documentBlock -> assertThat(agentDocumentIdOf(documentBlock)).isEqualTo(handle.id()));

    // no history item holds a marker
    history.forEach(item ->
        item.getContent().stream()
            .filter(AgentInstanceHistoryContent.ObjectContent.class::isInstance)
            .map(AgentInstanceHistoryContent.ObjectContent.class::cast)
            .forEach(object ->
                assertThat(PLAIN_OBJECT_MAPPER.valueToTree(object.getObject()).toString())
                    .doesNotContain(AgentDocumentMarker.TYPE)));
  }

  // ---- shared scenarios for the "during execution" variants ---------------

  private void runEventDuringExecution(
      String publishedPayload, String expectedEventText, String pendingToolResultValue)
      throws Exception {
    OpenAiCompletionsChatModelStubs.stubConversation(
        Turn.toolCalls(
            "Calling the superflux and pending tools.",
            10,
            20,
            ToolCall.of(SUPERFLUX_TOOL_CALL_ID, SUPERFLUX_TOOL_NAME, SUPERFLUX_TOOL_ARGS),
            ToolCall.of(PENDING_TOOL_CALL_ID, PENDING_TOOL_NAME, "{}")),
        Turn.text(FINAL_AI_RESPONSE, 100, 200));
    enqueueUserFeedback(userSatisfiedFeedback());

    final var zeebeTest = startProcessInstance(e -> e);

    awaitPendingToolJobCreated(zeebeTest);
    publishEventMessage(publishedPayload);
    awaitEventSubprocessCompletions(zeebeTest, 1);
    completePendingToolJob(pendingToolResultValue);

    awaitProcessCompletion(zeebeTest);

    assertCompleted(
        zeebeTest,
        2,
        ExpectedMessage.system(SYSTEM_PROMPT),
        ExpectedMessage.user(INITIAL_USER_PROMPT),
        ExpectedMessage.assistantWithToolCalls(
            "Calling the superflux and pending tools.", SUPERFLUX_TOOL_NAME, PENDING_TOOL_NAME),
        ExpectedMessage.toolCallResult(SUPERFLUX_TOOL_CALL_ID, SUPERFLUX_TOOL_RESULT),
        ExpectedMessage.toolCallResult(PENDING_TOOL_CALL_ID, pendingToolResultValue),
        ExpectedMessage.user(expectedEventText));
  }

  private void runEventDuringExecutionWithCancel(String publishedPayload, String expectedEventText)
      throws Exception {
    OpenAiCompletionsChatModelStubs.stubConversation(
        Turn.toolCalls(
            "Calling the superflux and pending tools.",
            10,
            20,
            ToolCall.of(SUPERFLUX_TOOL_CALL_ID, SUPERFLUX_TOOL_NAME, SUPERFLUX_TOOL_ARGS),
            ToolCall.of(PENDING_TOOL_CALL_ID, PENDING_TOOL_NAME, "{}")),
        Turn.text(FINAL_AI_RESPONSE, 100, 200));
    enqueueUserFeedback(userSatisfiedFeedback());

    final var zeebeTest =
        startProcessInstance(e -> e.property("data.events.behavior", "INTERRUPT_TOOL_CALLS"));

    awaitPendingToolJobCreated(zeebeTest);
    publishEventMessage(publishedPayload);

    awaitProcessCompletion(zeebeTest);

    assertCompleted(
        zeebeTest,
        2,
        ExpectedMessage.system(SYSTEM_PROMPT),
        ExpectedMessage.user(INITIAL_USER_PROMPT),
        ExpectedMessage.assistantWithToolCalls(
            "Calling the superflux and pending tools.", SUPERFLUX_TOOL_NAME, PENDING_TOOL_NAME),
        ExpectedMessage.toolCallResult(SUPERFLUX_TOOL_CALL_ID, SUPERFLUX_TOOL_RESULT),
        ExpectedMessage.toolCallResult(PENDING_TOOL_CALL_ID, CANCELLED_TOOL_RESULT),
        ExpectedMessage.user(expectedEventText));
  }

  // ---- helpers ------------------------------------------------------------

  private ZeebeTest startProcessInstance(Function<ElementTemplate, ElementTemplate> modifier)
      throws IOException {
    return createProcessInstance(
        testProcessWithEvents,
        modifier,
        Map.of("userPrompt", INITIAL_USER_PROMPT, "eventCorrelationKey", eventCorrelationKey));
  }

  private void assertCompleted(
      ZeebeTest zeebeTest, int expectedToolCalls, ExpectedMessage... expectedMessages) {
    final var recorded = OpenAiCompletionsRecordedConversation.recorded();
    assertThat(recorded.modelCallCount()).isEqualTo(2);
    assertConversationMessages(recorded.lastRequest(), expectedMessages);
    assertReadyAgentResponse(zeebeTest, twoIterationMetrics(expectedToolCalls));
    assertThat(userFeedbackJobWorkerCounter.get()).isEqualTo(1);
    assertNoToolCallVariableLeakToProcessScope(zeebeTest);
  }

  private void assertReadyAgentResponse(ZeebeTest zeebeTest, AgentMetrics expectedMetrics) {
    assertAgentResponse(
        zeebeTest,
        agentResponse ->
            AgentSubProcessResponseAssert.assertThat(agentResponse)
                .isReady()
                .hasMetrics(expectedMetrics)
                .hasResponseMessageText(FINAL_AI_RESPONSE)
                .hasResponseText(FINAL_AI_RESPONSE));
  }

  private void publishEventMessage(Object payload) {
    camundaClient
        .newPublishMessageCommand()
        .messageName(EVENT_MESSAGE_NAME)
        .correlationKey(eventCorrelationKey)
        .variable("eventPayload", payload)
        .timeToLive(Duration.ofSeconds(30))
        .send()
        .join();
  }

  private void awaitPendingToolJobCreated(ZeebeTest zeebeTest) {
    CamundaAssert.assertThat(zeebeTest.getProcessInstanceEvent())
        .hasActiveElements(PENDING_TOOL_NAME);
  }

  private void awaitEventSubprocessCompletions(ZeebeTest zeebeTest, int expectedCount) {
    CamundaAssert.assertThat(zeebeTest.getProcessInstanceEvent())
        .hasCompletedElement("Event_Script", expectedCount);
  }

  private void completePendingToolJob(String toolCallResultValue) {
    processTestContext.completeJob(
        JobSelectors.byElementId(PENDING_TOOL_NAME), Map.of("toolCallResult", toolCallResultValue));
  }
}
