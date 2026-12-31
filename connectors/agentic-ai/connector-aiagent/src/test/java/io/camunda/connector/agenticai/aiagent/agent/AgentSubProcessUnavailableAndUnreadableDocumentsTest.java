/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TEST_CHAT_MODEL;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TEST_SYSTEM_PROMPT;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TOOL_DEFINITIONS;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.assistantMessage;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.userMessage;
import static io.camunda.connector.agenticai.testutil.TestDocuments.createDocument;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.camunda.client.api.command.ClientHttpException;
import io.camunda.connector.agenticai.aiagent.agent.AgentInitializationResult.ReadyToConverse;
import io.camunda.connector.agenticai.aiagent.agentinstance.AgentInstanceClient;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatModel;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatRequest;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatResult;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationStore;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeTool;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolResult;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolCallEffect;
import io.camunda.connector.agenticai.aiagent.chatmodel.ChatModelRegistry;
import io.camunda.connector.agenticai.aiagent.conversation.AgentConversation;
import io.camunda.connector.agenticai.aiagent.document.AgentDocumentUnavailableException;
import io.camunda.connector.agenticai.aiagent.document.AgentDocumentUnreadableException;
import io.camunda.connector.agenticai.aiagent.document.DocumentParameterResolver;
import io.camunda.connector.agenticai.aiagent.document.DocumentRestorer;
import io.camunda.connector.agenticai.aiagent.memory.conversation.ConversationStoreRegistry;
import io.camunda.connector.agenticai.aiagent.memory.conversation.inprocess.InProcessConversationContext;
import io.camunda.connector.agenticai.aiagent.memory.conversation.inprocess.InProcessConversationStore;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentMetrics;
import io.camunda.connector.agenticai.aiagent.model.AgentMetrics.TokenUsage;
import io.camunda.connector.agenticai.aiagent.model.AgentState;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentMarker;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.request.PromptConfiguration;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.systemprompt.SystemPromptComposer;
import io.camunda.connector.agenticai.aiagent.tool.ToolCallProcessVariable;
import io.camunda.connector.agenticai.aiagent.tool.runtime.RuntimeTools;
import io.camunda.connector.agenticai.aiagent.tool.runtime.StubRuntimeTool;
import io.camunda.connector.agenticai.testutil.TestAgentFeatures;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.document.DocumentLinkParameters;
import io.camunda.connector.api.document.DocumentMetadata;
import io.camunda.connector.api.document.DocumentReference;
import io.camunda.connector.api.error.ConnectorException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Answers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * A document whose content is sent to the model and that is no longer in its store: the request
 * handler marks it and the documents of the window that are missing too, and calls the model once
 * more. A document whose content type the model provider cannot read ({@code application/zip} for
 * the model of this test): the request handler sends a note in place of its content for the rest of
 * the model call and calls the model again, and marks nothing. The documents are the documents of a
 * store double that answers a status per document, and the model reads the content of every
 * document of its request like a provider does.
 */
@ExtendWith(MockitoExtension.class)
class AgentSubProcessUnavailableAndUnreadableDocumentsTest {

  private static final String SENTENCE = "The content of this document is no longer available.";

  private static final String UNREADABLE_SENTENCE =
      "The model provider cannot read the content of this document (content type application/zip).";

  private static final String UNREADABLE_CONTENT_TYPE = "application/zip";

  private static final AgentContext CONTEXT =
      AgentContext.builder()
          .features(TestAgentFeatures.DOCUMENT_REFERENCES_ON)
          .state(AgentState.READY)
          .toolDefinitions(TOOL_DEFINITIONS)
          .build();

  private static final AgentMetrics METRICS = new AgentMetrics(1, new TokenUsage(10, 20), 0);

  @Mock private AgentInitializer agentInitializer;
  @Mock private ConversationStoreRegistry conversationStoreRegistry;
  @Mock private AgentConversationTurnInputComposer agentInputComposer;
  @Mock private ChatModelRegistry chatModelRegistry;
  @Mock private ChatModel chatModel;
  @Mock private SystemPromptComposer systemPromptComposer;
  @Mock private AgentResponseHandler responseHandler;
  @Mock private AgentInstanceClient agentInstanceClient;

  @Mock(answer = Answers.RETURNS_DEEP_STUBS)
  private AgentSubProcessExecutionContext agentExecutionContext;

  private final StoreDouble store = new StoreDouble();
  private final List<ChatRequest> requests = new ArrayList<>();
  private boolean providerWrapsFailures;

  /** The document that the runtime tool {@code acme_load_document} asks the agent to add. */
  private @Nullable Document documentToLoad;

  private AgentSubProcessRequestHandler requestHandler;

  @BeforeEach
  void setUp() {
    final var loadDocumentTool =
        StubRuntimeTool.of(
            "acme_load_document",
            (context, call) ->
                RuntimeToolResult.success("Loaded the document.")
                    .withEffect(
                        ToolCallEffect.addDocumentContent(
                            AgentDocumentId.of(Objects.requireNonNull(documentToLoad)))));
    final var lookupTool =
        StubRuntimeTool.of(
            "acme_lookup", (context, call) -> RuntimeToolResult.success("found the customer"));
    final var runtimeTools =
        new RuntimeTools(
            List.<RuntimeTool>of(loadDocumentTool, lookupTool),
            TestObjectMapperSupplier.INSTANCE,
            new DocumentParameterResolver(TestObjectMapperSupplier.INSTANCE));
    requestHandler =
        new AgentSubProcessRequestHandler(
            agentInitializer,
            conversationStoreRegistry,
            agentInputComposer,
            chatModelRegistry,
            systemPromptComposer,
            responseHandler,
            agentInstanceClient,
            runtimeTools,
            new ToolCallAdmission(
                new DocumentParameterResolver(TestObjectMapperSupplier.INSTANCE), true),
            new LocalToolCallExecutor(runtimeTools),
            TestDocuments.documentHandlingResolver());
    ConversationStore conversationStore = new InProcessConversationStore();
    doReturn(conversationStore)
        .when(conversationStoreRegistry)
        .getConversationStore(eq(agentExecutionContext), any(AgentContext.class));
    doReturn(
            new AgentConfiguration(
                TEST_CHAT_MODEL,
                TEST_SYSTEM_PROMPT,
                new PromptConfiguration.UserPromptConfiguration("user prompt", List.of()),
                null,
                null,
                null,
                null))
        .when(agentExecutionContext)
        .configuration();
    doReturn(store).when(agentExecutionContext).documentFactory();
  }

  /** A document whose content is sent to the model and that is no longer in its store. */
  @Nested
  class UnavailableDocuments {

    @Test
    void callsTheModelAgainWithTheSentenceWhenADocumentOfThePromptIsMissing() {
      final var a = document("a");
      store.missing(a);
      givenAgent(CONTEXT, prompt(a), a);
      givenModel(done());
      givenResponseOfTheLastTurn();

      final var response = requestHandler.handleRequest(agentExecutionContext);

      verify(chatModel, times(2)).execute(any());
      assertThat(documentBlocksOf(requests.get(0))).hasSize(1);
      final var retried = promptContentOf(requests.get(1));
      assertThat(retried).noneMatch(DocumentContent.class::isInstance);
      assertSentenceFollowsHandleOf(retried, a);

      final var agentResponse = response.responseValue();
      assertThat(agentResponse).isNotNull();
      assertThat(agentResponse.context().documents().all())
          .singleElement()
          .satisfies(entry -> {
            assertThat(entry.id()).isEqualTo(AgentDocumentId.of(a));
            assertThat(entry.unavailable()).isTrue();
          });
      // the retry repeats no side effect of the turn
      assertThat(agentResponse.context().metrics()).isEqualTo(METRICS);
      verify(agentInstanceClient)
          .applyTurnStart(eq(agentExecutionContext), any(), any(), any(), any(), any(), any());
      verify(agentInstanceClient)
          .applyTurnCompletion(eq(agentExecutionContext), any(), any(), any(), any());
    }

    @Test
    void marksEveryMissingDocumentOfTheWindowInOneRetryAndOpensTheOthersOnce() {
      final var a = document("a");
      final var b = document("b");
      final var c = document("c");
      store.missing(a);
      store.missing(b);
      store.stored(c);
      givenAgent(CONTEXT, prompt(a, b, a, c), a, b, c);
      givenModel(done());
      givenResponseOfTheLastTurn();

      final var response = requestHandler.handleRequest(agentExecutionContext);

      verify(chatModel, times(2)).execute(any());
      final var agentResponse = response.responseValue();
      assertThat(agentResponse).isNotNull();
      assertThat(agentResponse.context().documents().all())
          .extracting(AgentDocument::id, AgentDocument::unavailable)
          .containsExactlyInAnyOrder(
              tuple(AgentDocumentId.of(a), true),
              tuple(AgentDocumentId.of(b), true),
              tuple(AgentDocumentId.of(c), false));
      // the probe opens a document that the model call did not fail on once, and never the failed
      // one
      assertThat(store.stored(c).openings()).isEqualTo(1);
      assertThat(store.stored(b).openings()).isEqualTo(1);
      assertThat(store.stored(a).openings()).isZero();
      // the retry sends the content of the document that is there, once
      assertThat(store.stored(c).byteReads()).isEqualTo(1);
      assertThat(documentBlocksOf(requests.get(1)))
          .singleElement()
          .satisfies(block ->
              assertThat(AgentDocumentId.of(block.document())).isEqualTo(AgentDocumentId.of(c)));
    }

    @Test
    void neverReadsADocumentThatIsMarkedAlreadyAndCallsTheModelOnce() {
      final var a = document("a");
      store.missing(a);
      final var marked =
          AgentDocuments.empty()
              .register(
                  List.of(
                      AgentDocument.of(
                          a, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID))))
              .markUnavailable(List.of(AgentDocumentId.of(a)));
      givenAgent(CONTEXT.withDocuments(marked), prompt(a));
      givenModel(done());
      givenResponseOfTheLastTurn();

      requestHandler.handleRequest(agentExecutionContext);

      verify(chatModel, times(1)).execute(any());
      assertSentenceFollowsHandleOf(promptContentOf(requests.get(0)), a);
      assertThat(store.stored(a).byteReads()).isZero();
      assertThat(store.stored(a).base64Reads()).isZero();
      assertThat(store.stored(a).openings()).isZero();
    }

    @Test
    void propagatesAFailureOfTheStoreThatIsNotMissingWithoutRetryAndMark() {
      final var a = document("a");
      store.failing(a, 500);
      givenAgent(CONTEXT, prompt(a), a);
      givenModel(done());

      assertThatThrownBy(() -> requestHandler.handleRequest(agentExecutionContext))
          .isInstanceOfSatisfying(
              ClientHttpException.class, e -> assertThat(e.code()).isEqualTo(500));

      verify(chatModel, times(1)).execute(any());
    }

    @Test
    void retriesWhenTheProviderWrapsTheFailureOfTheDocument() {
      final var a = document("a");
      store.missing(a);
      providerWrapsFailures = true;
      givenAgent(CONTEXT, prompt(a), a);
      givenModel(done());
      givenResponseOfTheLastTurn();

      final var response = requestHandler.handleRequest(agentExecutionContext);

      verify(chatModel, times(2)).execute(any());
      assertThat(response.responseValue()).isNotNull();
      assertThat(response.responseValue().context().documents().all())
          .singleElement()
          .satisfies(entry -> assertThat(entry.unavailable()).isTrue());
    }

    @Test
    void propagatesAMissingDocumentOfTheSecondCallWithoutAThirdCall() {
      final var a = document("a");
      final var c = document("c");
      store.missing(a);
      // the probe opens the content of c, but reading it fails: it leaves the store after the probe
      store.missingOnRead(c);
      givenAgent(CONTEXT, prompt(a, c), a, c);
      givenModel(done());

      assertThatThrownBy(() -> requestHandler.handleRequest(agentExecutionContext))
          .isInstanceOfSatisfying(
              AgentDocumentUnavailableException.class,
              e -> assertThat(e.documentId()).isEqualTo(AgentDocumentId.of(c)));

      verify(chatModel, times(2)).execute(any());
    }

    @Test
    void propagatesAFailureOfTheProbeThatIsNotMissingWithoutAnotherModelCall() {
      final var a = document("a");
      final var b = document("b");
      store.missing(a);
      store.failingOnOpen(b, 503);
      givenAgent(CONTEXT, prompt(a, b), a, b);
      givenModel(done());

      assertThatThrownBy(() -> requestHandler.handleRequest(agentExecutionContext))
          .isInstanceOfSatisfying(
              ClientHttpException.class, e -> assertThat(e.code()).isEqualTo(503));

      verify(chatModel, times(1)).execute(any());
    }

    @Test
    void keepsTheMarkInTheLaterRoundsOfTheJobAndNeverReadsTheDocumentAgain() {
      final var a = document("a");
      store.missing(a);
      givenAgent(CONTEXT, prompt(a), a);
      // round 1 fails and is retried, answers with a call of a runtime tool, round 2 completes
      givenModel(toolCall("call-1", "acme_lookup"), done());
      givenResponseOfTheLastTurn();

      final var response = requestHandler.handleRequest(agentExecutionContext);

      verify(chatModel, times(3)).execute(any());
      // only the first call of the job read the document
      assertThat(store.stored(a).byteReads()).isEqualTo(1);
      assertSentenceFollowsHandleOf(promptContentOf(requests.get(2)), a);
      assertThat(response.responseValue()).isNotNull();
      assertThat(response.responseValue().context().documents().all())
          .singleElement()
          .satisfies(entry -> assertThat(entry.unavailable()).isTrue());
    }

    @Test
    void keepsTheMarkInTheContinuationRoundsOfTheJob() {
      final var a = document("a");
      store.missing(a);
      givenAgent(CONTEXT, prompt(a), a);
      givenModel(new ChatResult.Continuation(assistantMessage("partial"), METRICS), done());
      givenResponseOfTheLastTurn();

      final var response = requestHandler.handleRequest(agentExecutionContext);

      verify(chatModel, times(3)).execute(any());
      assertThat(store.stored(a).byteReads()).isEqualTo(1);
      assertSentenceFollowsHandleOf(promptContentOf(requests.get(2)), a);
      assertThat(response.responseValue()).isNotNull();
      assertThat(response.responseValue().context().documents().all())
          .singleElement()
          .satisfies(entry -> assertThat(entry.unavailable()).isTrue());
    }

    @Test
    void answersADocumentThatAToolAsksToLoadAndIsMissingWithTheSentenceInTheDerivedMessage() {
      final var a = document("a");
      store.missing(a);
      documentToLoad = a;
      final var known =
          AgentDocuments.empty()
              .register(
                  List.of(
                      AgentDocument.of(
                          a, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID))));
      givenAgent(CONTEXT.withDocuments(known), new TurnInput(List.of(userMessage("Load it"))));
      givenModel(toolCall("call-1", "acme_load_document"), done());
      givenResponseOfTheLastTurn();

      final var response = requestHandler.handleRequest(agentExecutionContext);

      verify(chatModel, times(3)).execute(any());
      // the second request has the derived message with the content, which is missing: the third
      // request has the sentence after the handle in the derived message
      assertThat(documentBlocksOf(requests.get(1))).hasSize(1);
      final var derived = (UserMessage) requests.get(2).snapshot().messages().getLast();
      assertThat(derived.content()).noneMatch(DocumentContent.class::isInstance);
      assertSentenceFollowsHandleOf(derived.content(), a);
      assertThat(response.responseValue()).isNotNull();
      assertThat(response.responseValue().context().documents().all())
          .singleElement()
          .satisfies(entry -> assertThat(entry.unavailable()).isTrue());
    }

    @Test
    void keepsFailingForAnAgentInstanceThatDoesNotTrackItsDocuments() {
      final var historic = document("historic");
      store.missing(historic);
      final var history =
          List.<Message>of(
              userMessage(List.of(DocumentContent.documentContent(store.stored(historic)))),
              assistantMessage("hello"));
      final var untracked =
          AgentContext.builder()
              .state(AgentState.READY)
              .toolDefinitions(TOOL_DEFINITIONS)
              .conversation(InProcessConversationContext.builder("conv").messages(history).build())
              .build();
      givenAgent(untracked, new TurnInput(List.of(userMessage("Write a haiku about the sea"))));
      givenModel(done());

      assertThatThrownBy(() -> requestHandler.handleRequest(agentExecutionContext))
          .isInstanceOfSatisfying(
              ClientHttpException.class, e -> assertThat(e.code()).isEqualTo(404));

      verify(chatModel, times(1)).execute(any());
    }
  }

  /** A document whose content type the model provider cannot read. */
  @Nested
  class UnreadableDocuments {

    @Test
    void callsTheModelAgainWithTheNoteWhenTheProviderCannotReadADocumentOfThePrompt() {
      final var z = zip("z");
      givenAgent(CONTEXT, prompt(z), z);
      givenModel(done());
      givenResponseOfTheLastTurn();

      final var response = requestHandler.handleRequest(agentExecutionContext);

      verify(chatModel, times(2)).execute(any());
      assertThat(documentBlocksOf(requests.get(0))).hasSize(1);
      final var retried = promptContentOf(requests.get(1));
      assertThat(retried).noneMatch(DocumentContent.class::isInstance);
      assertSentenceFollowsHandleOf(retried, z, UNREADABLE_SENTENCE);

      final var agentResponse = response.responseValue();
      assertThat(agentResponse).isNotNull();
      // nothing is marked or stored for a document that the provider cannot read
      assertThat(agentResponse.context().documents().all())
          .singleElement()
          .satisfies(entry -> {
            assertThat(entry.id()).isEqualTo(AgentDocumentId.of(z));
            assertThat(entry.unavailable()).isFalse();
          });
      assertThat(agentResponse.context().metrics()).isEqualTo(METRICS);
      verify(agentInstanceClient)
          .applyTurnStart(eq(agentExecutionContext), any(), any(), any(), any(), any(), any());
    }

    @Test
    void callsTheModelOnceMorePerDocumentThatTheProviderCannotRead() {
      final var z1 = zip("z1");
      final var z2 = zip("z2");
      givenAgent(CONTEXT, prompt(z1, z2), z1, z2);
      givenModel(done());
      givenResponseOfTheLastTurn();

      requestHandler.handleRequest(agentExecutionContext);

      verify(chatModel, times(3)).execute(any());
      final var last = promptContentOf(requests.get(2));
      assertThat(last).noneMatch(DocumentContent.class::isInstance);
      assertSentenceFollowsHandleOf(last, z1, UNREADABLE_SENTENCE);
      assertSentenceFollowsHandleOf(last, z2, UNREADABLE_SENTENCE);
    }

    @Test
    void sendsTheContentAgainInTheNextModelCallOfTheJob() {
      final var z = zip("z");
      givenAgent(CONTEXT, prompt(z), z);
      // each model call first sends the content, fails and is retried with the note
      givenModel(toolCall("call-1", "acme_lookup"), done());
      givenResponseOfTheLastTurn();

      final var response = requestHandler.handleRequest(agentExecutionContext);

      verify(chatModel, times(4)).execute(any());
      assertThat(documentBlocksOf(requests.get(0))).hasSize(1);
      assertSentenceFollowsHandleOf(promptContentOf(requests.get(1)), z, UNREADABLE_SENTENCE);
      assertThat(documentBlocksOf(requests.get(2))).hasSize(1);
      assertSentenceFollowsHandleOf(promptContentOf(requests.get(3)), z, UNREADABLE_SENTENCE);
      assertThat(response.responseValue()).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void handlesADocumentTheProviderCannotReadAndAMissingDocumentInEitherOrder(
        boolean unreadableFirst) {
      final var z = zip("z");
      final var a = document("a");
      store.missing(a);
      givenAgent(
          CONTEXT,
          unreadableFirst ? prompt(z, a) : prompt(a, z),
          unreadableFirst ? z : a,
          unreadableFirst ? a : z);
      givenModel(done());
      givenResponseOfTheLastTurn();

      final var response = requestHandler.handleRequest(agentExecutionContext);

      verify(chatModel, times(3)).execute(any());
      final var last = promptContentOf(requests.get(2));
      assertThat(last).noneMatch(DocumentContent.class::isInstance);
      assertSentenceFollowsHandleOf(last, z, UNREADABLE_SENTENCE);
      assertSentenceFollowsHandleOf(last, a, SENTENCE);
      assertThat(response.responseValue()).isNotNull();
      assertThat(response.responseValue().context().documents().all())
          .extracting(AgentDocument::id, AgentDocument::unavailable)
          .containsExactlyInAnyOrder(
              tuple(AgentDocumentId.of(z), false), tuple(AgentDocumentId.of(a), true));
    }

    @Test
    void
        answersADocumentThatAToolAsksToLoadAndTheProviderCannotReadWithTheNoteInTheDerivedMessage() {
      final var z = zip("z");
      documentToLoad = z;
      final var known =
          AgentDocuments.empty()
              .register(
                  List.of(
                      AgentDocument.of(
                          z, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID))));
      givenAgent(CONTEXT.withDocuments(known), new TurnInput(List.of(userMessage("Load it"))));
      givenModel(toolCall("call-1", "acme_load_document"), done());
      givenResponseOfTheLastTurn();

      final var response = requestHandler.handleRequest(agentExecutionContext);

      // the second request has the derived message with the content, which the provider cannot read
      verify(chatModel, times(3)).execute(any());
      assertThat(documentBlocksOf(requests.get(1))).hasSize(1);
      assertThat(documentBlocksOf(requests.get(2))).isEmpty();
      final var derived = (UserMessage) requests.get(2).snapshot().messages().getLast();
      assertSentenceFollowsHandleOf(derived.content(), z, UNREADABLE_SENTENCE);
      assertThat(response.responseValue()).isNotNull();
    }

    @Test
    void propagatesTheFailureWhenTheSameDocumentIsUnreadableAgain() {
      final var z = zip("z");
      givenAgent(CONTEXT, prompt(z), z);
      final var failure =
          new ConnectorException(
              "FAILED_MODEL_CALL",
              "Unsupported content type",
              AgentDocumentUnreadableException.causeFor(
                  new DocumentRestorer(store)
                      .restoreForModel(
                          AgentDocument.of(
                              z, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID)))));
      doReturn(chatModel).when(chatModelRegistry).resolve(any());
      doThrow(failure).when(chatModel).execute(any());

      assertThatThrownBy(() -> requestHandler.handleRequest(agentExecutionContext))
          .isSameAs(failure);

      verify(chatModel, times(2)).execute(any());
    }

    @Test
    void keepsFailingWithTheErrorOfTheConverterForAnAgentInstanceThatDoesNotTrackItsDocuments() {
      final var z = zip("z");
      final var history =
          List.<Message>of(
              userMessage(List.of(DocumentContent.documentContent(z))), assistantMessage("hello"));
      final var untracked =
          AgentContext.builder()
              .state(AgentState.READY)
              .toolDefinitions(TOOL_DEFINITIONS)
              .conversation(InProcessConversationContext.builder("conv").messages(history).build())
              .build();
      givenAgent(untracked, new TurnInput(List.of(userMessage("Write a haiku about the sea"))));
      givenModel(done());

      assertThatThrownBy(() -> requestHandler.handleRequest(agentExecutionContext))
          .isInstanceOfSatisfying(
              ConnectorException.class,
              e -> {
                assertThat(e.getErrorCode()).isEqualTo("FAILED_MODEL_CALL");
                assertThat(e.getMessage()).startsWith("Unsupported content type 'application/zip'");
              });

      verify(chatModel, times(1)).execute(any());
    }
  }

  // ---- fixtures

  /** A document of a type that the model of this test cannot read. */
  private static Document zip(String content) {
    return TestDocuments.documentFactory()
        .create(
            DocumentCreationRequest.from(content.getBytes(StandardCharsets.UTF_8))
                .contentType(UNREADABLE_CONTENT_TYPE)
                .fileName(content + ".zip")
                .build());
  }

  private static Document document(String content) {
    return createDocument(content, content + ".txt");
  }

  /** A user message with the content of the documents: a text and each document as a marker. */
  private static UserMessage prompt(Document... documents) {
    final var content = new ArrayList<Content>();
    content.add(TextContent.textContent("Look at the documents"));
    for (final var document : documents) {
      content.add(
          ObjectContent.objectContent(
              new AgentDocumentMarker(AgentDocumentId.of(document), DocumentDelivery.CONTENT)
                  .toMap()));
    }
    return UserMessage.builder().content(content).build();
  }

  private void givenAgent(AgentContext context, UserMessage prompt, Document... newDocuments) {
    final var documents =
        Arrays.stream(newDocuments)
            .map(document ->
                AgentDocument.of(
                    document, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID)))
            .toList();
    givenAgent(context, new TurnInput(List.of(prompt), documents));
  }

  private void givenAgent(AgentContext context, TurnInput firstTurnInput) {
    when(systemPromptComposer.compose(any(), any())).thenReturn("You are a helpful assistant.");
    doAnswer(invocation ->
            CompositionResult.Ready.of(
                invocation.getArgument(1, AgentContext.class),
                invocation.getArgument(2, DocumentHandling.class),
                ToolCallBatch.of(List.of())))
        .when(agentInputComposer)
        .resolve(any(), any(), any(), any(), any());
    doAnswer(
            invocation -> {
              final var ready = invocation.getArgument(0, CompositionResult.Ready.class);
              return ready.toolCallBatch().toolCalls().isEmpty()
                  ? firstTurnInput
                  : new ToolCallResultsInputBuilder()
                      .toolCallResultsInput(
                          ready.agentContext().documents(),
                          ready.toolCallBatch(),
                          ready.documentHandling());
            })
        .when(agentInputComposer)
        .assemble(any());
    when(agentInitializer.initializeAgent(agentExecutionContext))
        .thenReturn(new ReadyToConverse(context, List.of()));
  }

  /** The response of the end of a run; a run that fails before its end never creates it. */
  private void givenResponseOfTheLastTurn() {
    when(responseHandler.createResponse(any(AgentConversation.class)))
        .thenAnswer(i -> {
          final var conversation = i.getArgument(0, AgentConversation.class);
          final var lastTurn = conversation.lastTurn().orElseThrow();
          final var assistantMessage = lastTurn.assistantMessage();
          assertThat(assistantMessage).isNotNull();
          return AgentResponse.builder()
              .context(conversation.toAgentContext())
              .responseMessage(assistantMessage)
              .toolCalls(
                  lastTurn.processToolCalls().stream().map(ToolCallProcessVariable::from).toList())
              .build();
        });
  }

  private static ChatResult done() {
    return new ChatResult.Completed(assistantMessage("done"), METRICS);
  }

  private static ChatResult toolCall(String id, String name) {
    return new ChatResult.Completed(
        AssistantMessage.builder().toolCalls(List.of(new ToolCall(id, name, Map.of()))).build(),
        METRICS);
  }

  /**
   * The model reads the content of every document of its request before it answers, like a provider
   * does, and answers the given results in order.
   */
  private void givenModel(ChatResult... results) {
    doReturn(chatModel).when(chatModelRegistry).resolve(any());
    final var queue = new ArrayDeque<>(List.of(results));
    doAnswer(
            invocation -> {
              final var request = invocation.getArgument(0, ChatRequest.class);
              requests.add(request);
              try {
                for (final var block : documentBlocksOf(request)) {
                  if (UNREADABLE_CONTENT_TYPE.equals(
                      block.document().metadata().getContentType())) {
                    throw new ConnectorException(
                        "FAILED_MODEL_CALL",
                        "Unsupported content type '%s' for document with reference '%s'"
                            .formatted(UNREADABLE_CONTENT_TYPE, block.document().reference()),
                        AgentDocumentUnreadableException.causeFor(block.document()));
                  }
                  block.document().asByteArray();
                }
              } catch (RuntimeException e) {
                if (providerWrapsFailures) {
                  throw new ConnectorException("MODEL_CALL_FAILED", "Model call failed", e);
                }
                throw e;
              }
              return queue.removeFirst();
            })
        .when(chatModel)
        .execute(any());
  }

  private static List<Content> contentOf(Message message) {
    return switch (message) {
      case UserMessage userMessage -> userMessage.content();
      case ToolCallResultMessage resultMessage ->
          resultMessage.results().stream().flatMap(result -> result.content().stream()).toList();
      default -> List.of();
    };
  }

  private static List<DocumentContent> documentBlocksOf(ChatRequest request) {
    return request.snapshot().messages().stream()
        .flatMap(message -> contentOf(message).stream())
        .filter(DocumentContent.class::isInstance)
        .map(DocumentContent.class::cast)
        .toList();
  }

  /** The content of the user message with the prompt of the request: the first user message. */
  private static List<Content> promptContentOf(ChatRequest request) {
    return request.snapshot().messages().stream()
        .filter(UserMessage.class::isInstance)
        .map(message -> ((UserMessage) message).content())
        .findFirst()
        .orElseThrow();
  }

  private static void assertSentenceFollowsHandleOf(List<Content> contents, Document document) {
    assertSentenceFollowsHandleOf(contents, document, SENTENCE);
  }

  private static void assertSentenceFollowsHandleOf(
      List<Content> contents, Document document, String sentence) {
    final var id = AgentDocumentId.of(document).value();
    final var handleIndex = new ArrayList<Integer>();
    for (int i = 0; i < contents.size(); i++) {
      if (contents.get(i) instanceof TextContent text && text.text().contains(id)) {
        handleIndex.add(i);
      }
    }
    assertThat(handleIndex).as("the handle of the document").hasSize(1);
    assertThat(contents.get(handleIndex.getFirst() + 1))
        .isEqualTo(TextContent.textContent(sentence));
  }

  /** A document store whose documents answer what the test says, and count what is read. */
  private static final class StoreDouble implements DocumentFactory {

    private final Map<AgentDocumentId, StoredDocument> tracked = new HashMap<>();

    /** The document of the store: the one that the agent and the model read. */
    StoredDocument stored(Document live) {
      return tracked.computeIfAbsent(AgentDocumentId.of(live), id -> new StoredDocument(live));
    }

    /** The store answers 404 for every read and for opening the content. */
    void missing(Document live) {
      final var failure = new ClientHttpException(404, "Not Found");
      stored(live).failReads(failure).failOpen(failure);
    }

    /** The store opens the content, but reading it answers 404. */
    void missingOnRead(Document live) {
      stored(live).failReads(new ClientHttpException(404, "Not Found"));
    }

    /** The store answers the status for every read and for opening the content. */
    void failing(Document live, int status) {
      final var failure = new ClientHttpException(status, "Failed");
      stored(live).failReads(failure).failOpen(failure);
    }

    /** The store answers the status when the content is opened; reading it is not affected. */
    void failingOnOpen(Document live, int status) {
      stored(live).failOpen(new ClientHttpException(status, "Failed"));
    }

    @Override
    public Document resolve(DocumentReference reference) {
      final var live = TestDocuments.documentFactory().resolve(reference);
      final Document stored = tracked.get(AgentDocumentId.of(live));
      return stored != null ? stored : live;
    }

    @Override
    public Document create(DocumentCreationRequest request) {
      throw new UnsupportedOperationException();
    }
  }

  /**
   * A document of the store: it answers like the live document, unless the test makes a read or
   * opening the content fail, and it counts the reads and the openings, also the failed ones.
   */
  private static final class StoredDocument implements Document {

    private final Document live;
    private @Nullable RuntimeException readFailure;
    private @Nullable RuntimeException openFailure;
    private int byteReads;
    private int base64Reads;
    private int openings;

    StoredDocument(Document live) {
      this.live = live;
    }

    StoredDocument failReads(RuntimeException failure) {
      readFailure = failure;
      return this;
    }

    StoredDocument failOpen(RuntimeException failure) {
      openFailure = failure;
      return this;
    }

    int byteReads() {
      return byteReads;
    }

    int base64Reads() {
      return base64Reads;
    }

    int openings() {
      return openings;
    }

    @Override
    public DocumentMetadata metadata() {
      return live.metadata();
    }

    @Override
    public String asBase64() {
      base64Reads++;
      if (readFailure != null) {
        throw readFailure;
      }
      return live.asBase64();
    }

    @Override
    public InputStream asInputStream() {
      openings++;
      if (openFailure != null) {
        throw openFailure;
      }
      return live.asInputStream();
    }

    @Override
    public byte[] asByteArray() {
      byteReads++;
      if (readFailure != null) {
        throw readFailure;
      }
      return live.asByteArray();
    }

    @Override
    public DocumentReference reference() {
      return live.reference();
    }

    @Override
    public String generateLink(DocumentLinkParameters parameters) {
      return live.generateLink(parameters);
    }
  }
}
