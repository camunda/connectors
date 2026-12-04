/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.memory.conversation;

import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.assistantMessage;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.userMessage;
import static io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent.forRejectedToolCall;
import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.camunda.connector.agenticai.aiagent.agent.AgentConversationTurnInputComposerImpl;
import io.camunda.connector.agenticai.aiagent.agent.CompositionResult;
import io.camunda.connector.agenticai.aiagent.agent.ToolCallAdmission;
import io.camunda.connector.agenticai.aiagent.agent.ToolCallResultsInputBuilder;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationStore;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationStoreRequest;
import io.camunda.connector.agenticai.aiagent.conversation.AgentInput;
import io.camunda.connector.agenticai.aiagent.conversation.TurnReconstructor;
import io.camunda.connector.agenticai.aiagent.document.DocumentParameterResolver;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.request.PromptConfiguration.UserPromptConfiguration;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolKind;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistryImpl;
import io.camunda.connector.agenticai.testutil.TestAgentFeatures;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Checks that a conversation store keeps the decision of the tool call admission: a rejected call
 * is still rejected after the conversation is stored and loaded, and the agent answers it with its
 * rejection. A subclass supplies the store and an execution context that selects it, and nothing
 * else. Each test stores in one session of the store and loads in a second one, so the store MUST
 * load what its first session stored: a fake backend keeps what it writes.
 */
public abstract class ConversationStoreToolCallAdmissionTest {

  private static final ToolCall VALID = new ToolCall("call_valid", "getWeather", Map.of());
  private static final ToolCall RUNTIME =
      new ToolCall("call_runtime", "acme_lookup", Map.of("customer", "42"));
  private static final ToolCall UNKNOWN_TOOL = new ToolCall("call_tool", "acme_unknown", Map.of());
  private static final ToolCall UNKNOWN_DOCUMENT =
      new ToolCall(
          "call_document",
          "upload",
          Map.of("doc", Map.of("type", AgentDocumentHandle.TYPE, "id", "doc_000000000000")));

  private static final Set<String> REJECTED_IDS = Set.of(UNKNOWN_TOOL.id(), UNKNOWN_DOCUMENT.id());

  protected abstract ConversationStore store();

  protected abstract AgentExecutionContext executionContext();

  @ParameterizedTest(name = "{0} keeps its rejection when the conversation is stored and loaded")
  @MethodSource("rejectedCalls")
  protected void aRejectedCallKeepsItsRejectionWhenTheConversationIsStoredAndLoaded(ToolCall call)
      throws Exception {
    final var scenario = admitStoreAndLoad();

    final var loaded = scenario.loadedCall(call.id());
    assertThat(loaded.rejection()).isEqualTo(scenario.admittedCall(call.id()).rejection());
    assertThat(loaded.isLocal()).isTrue();
    assertThat(loaded.resultSource()).isEqualTo(ToolCall.ResultSource.REJECTED);
  }

  static Stream<Arguments> rejectedCalls() {
    return Stream.of(
        Arguments.of(Named.of("a call of an unknown tool", UNKNOWN_TOOL)),
        Arguments.of(Named.of("a call with an unknown document reference", UNKNOWN_DOCUMENT)));
  }

  @Test
  protected void aCallOfARuntimeToolKeepsItsKindWhenTheConversationIsStoredAndLoaded()
      throws Exception {
    final var scenario = admitStoreAndLoad();

    final var loaded = scenario.loadedCall(RUNTIME.id());
    assertThat(loaded.kind()).isEqualTo(ToolKind.RUNTIME);
    assertThat(loaded.rejection()).isNull();
    assertThat(loaded.resultSource()).isEqualTo(ToolCall.ResultSource.RUNTIME);
    assertThat(loaded.isLocal()).isTrue();
  }

  @Test
  protected void anAdmittedProcessCallHasNoRejectionWhenTheConversationIsStoredAndLoaded()
      throws Exception {
    final var loaded = admitStoreAndLoad().loadedCall(VALID.id());

    assertThat(loaded.rejection()).isNull();
    assertThat(loaded.resultSource()).isEqualTo(ToolCall.ResultSource.PROCESS);
    assertThat(loaded.isLocal()).isFalse();
  }

  @Test
  protected void
      theAgentAnswersTheRejectedCallsOfALoadedConversationWithTheirRejectionAndNeverExecutesThem()
          throws Exception {
    final var scenario = admitStoreAndLoad();
    final var previous =
        TurnReconstructor.reconstruct(scenario.loaded(), scenario.context().metadata());
    final var documentHandling =
        TestDocuments.documentHandlingResolver().resolve(scenario.context());
    final var composer =
        new AgentConversationTurnInputComposerImpl(
            new GatewayToolHandlerRegistryImpl(), new ToolCallResultsInputBuilder());
    final var weatherResult =
        new ToolCallResult(
            VALID.id(),
            VALID.name(),
            null,
            "Sunny",
            OffsetDateTime.now(ZoneId.systemDefault()),
            false,
            Map.of());
    final var lookupResult =
        new ToolCallResult(
            RUNTIME.id(),
            RUNTIME.name(),
            null,
            "Customer 42",
            OffsetDateTime.now(ZoneId.systemDefault()),
            false,
            Map.of());

    final var composition =
        composer.resolve(
            new AgentConfiguration(
                castToNonNull(null),
                castToNonNull(null),
                castToNonNull(null),
                null,
                null,
                null,
                null),
            scenario.context(),
            documentHandling,
            previous,
            AgentInput.from(
                new UserPromptConfiguration("", List.of()),
                DocumentDelivery.CONTENT,
                List.of(weatherResult)));

    assertThat(composition).isInstanceOf(CompositionResult.Ready.class);
    final var ready = (CompositionResult.Ready) composition;
    assertThat(previous.turns().getLast().processToolCalls())
        .extracting(ToolCall::id)
        .containsExactly(VALID.id());
    assertThat(ready.unansweredToolCalls()).extracting(ToolCall::id).containsExactly(RUNTIME.id());

    final var answered =
        ready.withResults(
            List.of(
                documentHandling.runtimeToolCallEntry(
                    ToolCallResultContent.from(lookupResult), List.of())));
    final var results =
        ((ToolCallResultMessage) composer.assemble(answered).messages().getFirst()).results();
    assertThat(results)
        .extracting(ToolCallResultContent::id)
        .containsExactly(VALID.id(), RUNTIME.id(), UNKNOWN_TOOL.id(), UNKNOWN_DOCUMENT.id());
    assertThat(results)
        .extracting(ToolCallResultContent::id, ToolCallResultContent::error)
        .containsExactly(
            tuple(VALID.id(), false),
            tuple(RUNTIME.id(), false),
            tuple(UNKNOWN_TOOL.id(), true),
            tuple(UNKNOWN_DOCUMENT.id(), true));
    assertThat(results)
        .filteredOn(result -> REJECTED_IDS.contains(result.id()))
        .extracting(ToolCallResultContent::id, ToolCallResultContent::content)
        .containsExactly(
            tuple(
                UNKNOWN_TOOL.id(),
                forRejectedToolCall(
                        scenario.admittedCall(UNKNOWN_TOOL.id()),
                        OffsetDateTime.now(ZoneId.systemDefault()))
                    .content()),
            tuple(
                UNKNOWN_DOCUMENT.id(),
                forRejectedToolCall(
                        scenario.admittedCall(UNKNOWN_DOCUMENT.id()),
                        OffsetDateTime.now(ZoneId.systemDefault()))
                    .content()));
  }

  private Scenario admitStoreAndLoad() throws JsonProcessingException {
    final var store = store();
    final var executionContext = executionContext();
    final var document =
        AgentDocument.of(
            TestDocuments.createDocument("report data", "report.txt"),
            AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID));
    final var agentContext =
        AgentContext.empty()
            .withFeatures(TestAgentFeatures.DOCUMENT_REFERENCES_ON)
            .withDocuments(AgentDocuments.empty().register(List.of(document)));
    final var tools =
        List.of(
            new ToolDefinition("getWeather", "Weather", Map.of("type", "object")),
            ToolDefinition.runtime("acme_lookup", "Lookup", Map.of("type", "object")),
            new ToolDefinition(
                "upload",
                "Upload",
                Map.of(
                    "type",
                    "object",
                    "properties",
                    Map.of("doc", AgentDocumentHandle.schema("The file")))));
    final var admitted =
        new ToolCallAdmission(new DocumentParameterResolver(TestObjectMapperSupplier.INSTANCE))
            .admit(
                agentContext,
                tools,
                assistantMessage(
                    "calling tools", List.of(VALID, RUNTIME, UNKNOWN_TOOL, UNKNOWN_DOCUMENT)));
    assertThat(Scenario.call(admitted, VALID.id()).rejection()).isNull();
    assertThat(Scenario.call(admitted, RUNTIME.id()).rejection()).isNull();
    assertThat(Scenario.call(admitted, RUNTIME.id()).kind()).isEqualTo(ToolKind.RUNTIME);
    assertThat(Scenario.call(admitted, UNKNOWN_TOOL.id()).rejection()).isNotNull();
    assertThat(Scenario.call(admitted, UNKNOWN_DOCUMENT.id()).rejection()).isNotNull();

    final AgentContext stored;
    try (var session = store.createSession(executionContext, agentContext)) {
      session.loadMessages(agentContext);
      stored =
          agentContext.withConversation(
              session.storeMessages(
                  agentContext, ConversationStoreRequest.of(List.of(userMessage("hi"), admitted))));
    }

    final var mapper = TestObjectMapperSupplier.INSTANCE;
    final var reloaded = mapper.readValue(mapper.writeValueAsString(stored), AgentContext.class);
    try (var session = store.createSession(executionContext, reloaded)) {
      return new Scenario(reloaded, admitted, session.loadMessages(reloaded).messages());
    }
  }

  private record Scenario(AgentContext context, AssistantMessage admitted, List<Message> loaded) {

    ToolCall admittedCall(String id) {
      return call(admitted, id);
    }

    ToolCall loadedCall(String id) {
      return call((AssistantMessage) loaded.getLast(), id);
    }

    static ToolCall call(AssistantMessage message, String id) {
      return message.toolCalls().stream()
          .filter(call -> id.equals(call.id()))
          .findFirst()
          .orElseThrow();
    }
  }
}
