/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import io.camunda.client.api.command.AgentInstanceUpdateStatus;
import io.camunda.connector.agenticai.aiagent.agent.AgentInitializationResult.DeferConversation;
import io.camunda.connector.agenticai.aiagent.agent.AgentInitializationResult.DiscoverTools;
import io.camunda.connector.agenticai.aiagent.agent.AgentInitializationResult.ReadyToConverse;
import io.camunda.connector.agenticai.aiagent.agentinstance.AgentInstanceClient;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatModel;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatModelRejectedException;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatRequest;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatResult;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ContentFilteredException;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ContextWindowExceededException;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.GuardrailInterventionException;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSession;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationStore;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationStoreRequest;
import io.camunda.connector.agenticai.aiagent.chatmodel.ChatModelRegistry;
import io.camunda.connector.agenticai.aiagent.conversation.AgentConversation;
import io.camunda.connector.agenticai.aiagent.conversation.AgentConversationTurn;
import io.camunda.connector.agenticai.aiagent.conversation.AgentInput;
import io.camunda.connector.agenticai.aiagent.conversation.PreviousConversation;
import io.camunda.connector.agenticai.aiagent.conversation.TurnReconstructor;
import io.camunda.connector.agenticai.aiagent.document.AgentDocumentUnavailableException;
import io.camunda.connector.agenticai.aiagent.document.AgentDocumentUnreadableException;
import io.camunda.connector.agenticai.aiagent.document.UnavailableDocumentProbe;
import io.camunda.connector.agenticai.aiagent.memory.conversation.ConversationStoreRegistry;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.model.AgentInstanceKey;
import io.camunda.connector.agenticai.aiagent.model.AgentMetrics;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.MessageUtil;
import io.camunda.connector.agenticai.aiagent.model.message.SystemMessage;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.systemprompt.SystemPromptComposer;
import io.camunda.connector.agenticai.aiagent.tool.ToolCallProcessVariable;
import io.camunda.connector.agenticai.aiagent.tool.runtime.RuntimeTools;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.outbound.ConnectorResponse;
import io.camunda.connector.api.outbound.JobCompletionFailure;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public abstract class BaseAgentRequestHandler<
        C extends AgentExecutionContext, R extends ConnectorResponse>
    implements AgentRequestHandler<C, R> {

  private static final Logger LOGGER = LoggerFactory.getLogger(BaseAgentRequestHandler.class);

  private final AgentInitializer agentInitializer;
  private final ConversationStoreRegistry conversationStoreRegistry;
  private final AgentConversationTurnInputComposer agentInputComposer;
  private final ChatModelRegistry chatModelRegistry;
  private final SystemPromptComposer systemPromptComposer;
  private final AgentResponseHandler responseHandler;
  private final AgentInstanceClient agentInstanceClient;
  private final RuntimeTools runtimeTools;
  private final ToolCallAdmission toolCallAdmission;
  private final LocalToolCallExecutor localToolCallExecutor;
  private final DocumentHandlingResolver documentHandlingResolver;

  public BaseAgentRequestHandler(
      AgentInitializer agentInitializer,
      ConversationStoreRegistry conversationStoreRegistry,
      AgentConversationTurnInputComposer agentInputComposer,
      ChatModelRegistry chatModelRegistry,
      SystemPromptComposer systemPromptComposer,
      AgentResponseHandler responseHandler,
      AgentInstanceClient agentInstanceClient,
      RuntimeTools runtimeTools,
      ToolCallAdmission toolCallAdmission,
      LocalToolCallExecutor localToolCallExecutor,
      DocumentHandlingResolver documentHandlingResolver) {
    this.agentInitializer = agentInitializer;
    this.conversationStoreRegistry = conversationStoreRegistry;
    this.agentInputComposer = agentInputComposer;
    this.chatModelRegistry = chatModelRegistry;
    this.systemPromptComposer = systemPromptComposer;
    this.responseHandler = responseHandler;
    this.agentInstanceClient = agentInstanceClient;
    this.runtimeTools = runtimeTools;
    this.toolCallAdmission = toolCallAdmission;
    this.localToolCallExecutor = localToolCallExecutor;
    this.documentHandlingResolver = documentHandlingResolver;
  }

  @Override
  public R handleRequest(final C executionContext) {
    return switch (agentInitializer.initializeAgent(executionContext)) {
      case DiscoverTools(var agentContext, var toolDiscoveryToolCalls) -> {
        LOGGER.debug(
            "AI Agent initialization dispatching {} gateway tool discovery calls. Completing job without further processing.",
            toolDiscoveryToolCalls.size());
        yield dispatchToolDiscovery(executionContext, agentContext, toolDiscoveryToolCalls);
      }
      case DeferConversation() -> {
        LOGGER.debug(
            "AI Agent initialization tool discovery is still in progress. Completing job without further processing.");
        yield handleNoOp(executionContext);
      }
      case ReadyToConverse(var agentContext, var toolCallResults) -> {
        LOGGER.debug("Handling agent request with {} tool call results", toolCallResults.size());
        yield converse(executionContext, agentContext, toolCallResults);
      }
    };
  }

  private R converse(
      final C executionContext,
      final AgentContext agentContext,
      final List<ToolCallResult> toolCallResults) {
    final var store =
        conversationStoreRegistry.getConversationStore(executionContext, agentContext);

    // the documents feature of an instance never changes: its document handling is resolved once
    final var documentHandling = documentHandlingResolver.resolve(agentContext);
    try (var session = store.createSession(executionContext, agentContext)) {
      // AgentConfiguration#toolDefinitions() becomes the authoritative current tool list for the
      // rest of this invocation once populated here: the durable tool definitions of the
      // AgentContext plus the runtime tools enabled for this agent, which are never persisted.
      final var configuration =
          executionContext
              .configuration()
              .withToolDefinitions(
                  toolDefinitions(executionContext, agentContext, documentHandling));
      final var agentInput =
          AgentInput.from(
              configuration.userPrompt(),
              configuration.documents().userPromptDelivery(),
              toolCallResults);

      LOGGER.trace("Loading previous conversation (if any) for rehydration");
      final var loadedMessages = session.loadMessages(agentContext).messages();
      final var previousConversation =
          TurnReconstructor.reconstruct(loadedMessages, agentContext.metadata());

      LOGGER.trace("Composing turn input from history and invocation state");
      return switch (agentInputComposer.resolve(
          configuration, agentContext, documentHandling, previousConversation, agentInput)) {
        case CompositionResult.Deferred(var arrivedEntries) -> {
          LOGGER.debug("No input ready to add, completing job without agent response");
          reportArrivedToolCallResults(
              executionContext,
              agentContext,
              documentHandling,
              arrivedEntries,
              previousConversation);
          yield handleNoOp(executionContext);
        }
        case CompositionResult.NoInput ignored -> {
          LOGGER.debug("No input could be composed for this turn");
          yield handleNoInput(executionContext);
        }
        case CompositionResult.Ready ready -> {
          // before the local tool calls are executed: a job at the limit executes no tool
          throwIfLimitsReached(agentContext.metrics(), configuration);
          final var input = answerLocalToolCalls(executionContext, ready);
          final var contextWithDocuments = input.agentContextWithDocuments(ready.agentContext());
          yield proceed(
              executionContext,
              contextWithDocuments,
              documentHandling,
              configuration,
              previousConversation,
              input.messages(),
              session,
              store);
        }
      };
    }
  }

  /**
   * The definitions of the tools offered to the model in this job: the tools of the process and the
   * enabled runtime tools. The check of the schema limits runs before the check of the runtime tool
   * names and the check of the document parameters.
   *
   * @throws ConnectorException with code {@code TOOL_INPUT_SCHEMA_INVALID} if the input schema of a
   *     tool is over the limits of {@link ToolInputSchemaLimits#requireWithinLimits}, with code
   *     {@code RUNTIME_TOOL_NAME_CONFLICT} if a tool of the process has the name of an enabled
   *     runtime tool, or if the document handling of the agent instance does not support a document
   *     parameter of an offered tool (see {@link
   *     DocumentHandling#requireSupportedDocumentParameters})
   */
  private List<ToolDefinition> toolDefinitions(
      AgentExecutionContext executionContext,
      AgentContext agentContext,
      DocumentHandling documentHandling) {
    final var processToolDefinitions = agentContext.toolDefinitions();
    final var runtimeToolDefinitions =
        runtimeTools.enabledDefinitions(executionContext, agentContext);
    final var toolDefinitions =
        Stream.concat(processToolDefinitions.stream(), runtimeToolDefinitions.stream()).toList();
    requireToolInputSchemasWithinLimits(toolDefinitions);
    final var runtimeToolNames =
        runtimeToolDefinitions.stream().map(ToolDefinition::name).collect(Collectors.toSet());
    processToolDefinitions.stream()
        .map(ToolDefinition::name)
        .filter(runtimeToolNames::contains)
        .findFirst()
        .ifPresent(name -> {
          throw new ConnectorException(
              AgentErrorCodes.ERROR_CODE_RUNTIME_TOOL_NAME_CONFLICT,
              "Tool name conflict: the tool '%s' of the process has the name of a runtime tool of the AI Agent. Rename the tool in the process."
                  .formatted(name));
        });
    documentHandling.requireSupportedDocumentParameters(toolDefinitions);
    return toolDefinitions;
  }

  private static void requireToolInputSchemasWithinLimits(List<ToolDefinition> toolDefinitions) {
    toolDefinitions.forEach(ToolInputSchemaLimits::requireWithinLimits);
  }

  /**
   * Reports the results of {@code arrivedEntries} to agent instance history, in the history view
   * that the start of the turn writes for them, except for the known limit that {@link
   * DocumentHandling#historyViewOfArrivedResults} names. No-ops when empty or when there is no
   * previous turn to correlate against.
   */
  private void reportArrivedToolCallResults(
      C executionContext,
      AgentContext agentContext,
      DocumentHandling documentHandling,
      List<ToolCallBatch.Entry> arrivedEntries,
      PreviousConversation previousConversation) {
    if (arrivedEntries.isEmpty() || previousConversation.turns().isEmpty()) {
      return;
    }
    agentInstanceClient.applyToolCallResults(
        executionContext,
        agentContext.agentInstanceKey(),
        documentHandling.historyViewOfArrivedResults(
            arrivedEntries.stream().map(ToolCallBatch.Entry::result).toList(),
            arrivedEntries.stream()
                .flatMap(entry -> entry.documents().documents().stream())
                .toList(),
            agentContext,
            executionContext.documentFactory()),
        previousConversation.turns().getLast());
  }

  private R proceed(
      final C executionContext,
      final AgentContext agentContext,
      final DocumentHandling documentHandling,
      final AgentConfiguration agentConfiguration,
      final PreviousConversation previousConversation,
      final List<Message> inputMessages,
      final ConversationSession session,
      final ConversationStore store) {
    var systemMessage = createSystemMessage(executionContext, agentContext);
    final var conversation =
        AgentConversation.rehydrate(
            agentConfiguration, agentContext, previousConversation, systemMessage, inputMessages);

    final var agentInstanceKey = conversation.agentInstanceKey();
    // called before ingest, so the current turn is still pending and lastTurn() is the turn
    // preceding it — i.e. the one whose tool calls originated the current turn's tool results.
    // Non-tool-result input items (e.g. the user message) are stamped with this turn-ingestion
    // timestamp; tool-result items use their own resolved completedAt instead (ADR 008).
    reportTurnStart(executionContext, agentConfiguration, documentHandling, conversation);

    final AgentConversation updatedConversation;
    try (final var chatModel = chatModelRegistry.resolve(agentConfiguration.chatModel())) {
      updatedConversation =
          driveContinuationLoop(
              executionContext,
              agentConfiguration,
              documentHandling,
              conversation,
              chatModel,
              agentInstanceKey);
    }

    LOGGER.debug("Storing conversation messages to session");
    final var storedRef =
        session.storeMessages(
            updatedConversation.toAgentContext(),
            ConversationStoreRequest.of(updatedConversation.allMessages()));

    final var storedConversation = updatedConversation.withStoredConversation(storedRef);
    final var agentResponse = responseHandler.createResponse(storedConversation);

    LOGGER.debug("Request processing completed with agent response, completing job");

    final var messageStorageCompletionListener =
        createStoreCompletionListener(executionContext, store, agentResponse);
    return buildConnectorResponse(
        executionContext, storedConversation, agentResponse, messageStorageCompletionListener);
  }

  private enum NextStep {
    /** The turn is complete: the response is handed out. */
    STOP,
    /**
     * The provider paused the turn (for example Anthropic's {@code pause_turn}): the model is
     * called again to continue it.
     */
    CONTINUE,
    /**
     * Every call of the message is a local tool call: the agent adds the results and calls the
     * model again.
     */
    LOCAL_TOOL_CALL_RESULTS
  }

  private record ModelResponse(AgentConversation conversation, ChatResult chatResult) {}

  /**
   * Drives the chat model until a response needs no further round in this job, ingesting each round
   * as its own turn. Further rounds follow a {@code Continuation} result and a message that has
   * local tool calls only, the calls of runtime tools and rejected calls. A message that calls
   * process tools ends the loop, also when it has local tool calls too: their results are added
   * when the turn that follows the process results is composed.
   */
  private AgentConversation driveContinuationLoop(
      C executionContext,
      AgentConfiguration agentConfiguration,
      DocumentHandling documentHandling,
      AgentConversation conversation,
      ChatModel chatModel,
      @Nullable AgentInstanceKey agentInstanceKey) {
    var workingConversation = conversation;
    NextStep nextStep;
    do {
      final var response =
          callModel(
              executionContext,
              agentConfiguration,
              documentHandling,
              workingConversation,
              chatModel);
      workingConversation = response.conversation();
      final var currentTurn = workingConversation.currentTurn();
      nextStep = nextStep(response.chatResult(), currentTurn);

      reportTurnCompletion(
          executionContext, agentInstanceKey, workingConversation, nextStep != NextStep.STOP);

      switch (nextStep) {
        case CONTINUE -> {
          LOGGER.debug(
              "Provider requested continuation (iterationKey={}); resuming with another round",
              currentTurn.iterationKey());

          throwIfLimitsReached(workingConversation, agentConfiguration);
          workingConversation = workingConversation.nextContinuationRound();
        }
        case LOCAL_TOOL_CALL_RESULTS ->
            workingConversation =
                addLocalToolCallResults(
                    executionContext, agentConfiguration, documentHandling, workingConversation);
        case STOP -> {
          if (currentTurn.hasLocalToolCalls()) {
            LOGGER.debug(
                "{} calls of turn (iterationKey={}) get their results from the agent with the next turn; {} go to the process",
                currentTurn.localToolCalls().size(),
                currentTurn.iterationKey(),
                currentTurn.processToolCalls().size());
          }
        }
      }
    } while (nextStep != NextStep.STOP);
    return workingConversation;
  }

  private static NextStep nextStep(ChatResult chatResult, AgentConversationTurn currentTurn) {
    if (chatResult instanceof ChatResult.Continuation) {
      return NextStep.CONTINUE;
    }
    return currentTurn.hasLocalToolCalls() && !currentTurn.hasProcessToolCalls()
        ? NextStep.LOCAL_TOOL_CALL_RESULTS
        : NextStep.STOP;
  }

  /**
   * Calls the chat model, and again when a document in the window makes the call fail, each time
   * with the window expanded again:
   *
   * <ul>
   *   <li>A document whose content is sent is not in its store: the call fails with an {@link
   *       AgentDocumentUnavailableException}, possibly wrapped by the provider. The call checks the
   *       other documents of the window whose content is sent and marks every missing document in
   *       the agent documents of the conversation. It does this once per model call.
   *   <li>The converter of the provider cannot read the content type of a document: the call fails
   *       with an {@link AgentDocumentUnreadableException}, possibly wrapped by the provider. The
   *       expansion then sends a note in place of the content of that document in the rest of this
   *       model call. Nothing is marked or stored, so the next model call decides again.
   * </ul>
   *
   * Each retry follows a failure for a document that this call has not handled yet; any other
   * failure propagates. A retry has no side effects to undo: the metrics, the turn and the
   * documents of the response are handled with the response.
   */
  private ModelResponse callModel(
      C executionContext,
      AgentConfiguration agentConfiguration,
      DocumentHandling documentHandling,
      AgentConversation conversation,
      ChatModel chatModel) {
    LOGGER.debug(
        "Sending turn (iterationKey={}) to the model", conversation.currentTurn().iterationKey());

    var callConversation = conversation;
    var unavailableHandled = false;
    final var unreadable = new LinkedHashSet<AgentDocumentId>();
    ChatResult chatResult;
    while (true) {
      final var snapshot =
          documentHandling.forModel(
              callConversation.window(agentConfiguration.contextWindowSize()),
              callConversation.persistedContext(),
              executionContext.documentFactory(),
              Set.copyOf(unreadable));
      try {
        chatResult = executeChatModel(chatModel, executionContext, snapshot);
        break;
      } catch (RuntimeException e) {
        final var unavailable =
            ExceptionUtils.throwableOfType(e, AgentDocumentUnavailableException.class);
        final var unreadableId =
            Optional.ofNullable(
                    ExceptionUtils.throwableOfType(e, AgentDocumentUnreadableException.class))
                .flatMap(AgentDocumentUnreadableException::documentId);
        if (unavailable != null && !unavailableHandled) {
          unavailableHandled = true;
          callConversation =
              markUnavailableDocuments(callConversation, snapshot, unavailable.documentId());
        } else if (unreadableId.isPresent() && unreadable.add(unreadableId.get())) {
          LOGGER.info(
              "The model provider cannot read the content of the document {}, sending a note in its place",
              unreadableId.get().value());
        } else {
          throw e;
        }
      }
    }

    final var assistantMessage =
        toolCallAdmission.admit(
            callConversation.persistedContext(),
            agentConfiguration.toolDefinitions(),
            chatResult.assistantMessage());
    return new ModelResponse(
        callConversation.ingest(assistantMessage, chatResult.metrics()), chatResult);
  }

  /**
   * The conversation with every missing document of {@code snapshot} marked unavailable: the
   * document the model call failed on and the other documents whose content the store does not
   * serve.
   */
  private static AgentConversation markUnavailableDocuments(
      AgentConversation conversation, ConversationSnapshot snapshot, AgentDocumentId failedId) {
    final var unavailable = UnavailableDocumentProbe.find(snapshot, failedId);
    LOGGER.info(
        "The content of the documents {} is not in the document store, marking them as unavailable",
        unavailable.stream().map(AgentDocumentId::value).toList());
    return conversation.withDocuments(
        conversation.persistedContext().documents().markUnavailable(unavailable));
  }

  /**
   * Exactly one status per round (engine constraint): a round that is followed by another one
   * within this job re-asserts THINKING alongside its assistant item, the final round sends its
   * terminal status instead. Every tool call the model requested counts as a tool call of the turn,
   * runtime or not.
   */
  private void reportTurnCompletion(
      C executionContext,
      @Nullable AgentInstanceKey agentInstanceKey,
      AgentConversation conversation,
      boolean anotherRoundFollows) {
    final var status =
        anotherRoundFollows
            ? AgentInstanceUpdateStatus.THINKING
            : nextAgentInstanceState(conversation.currentTurnMetrics().toolCalls());
    agentInstanceClient.applyTurnCompletion(
        executionContext,
        agentInstanceKey,
        conversation.currentTurn(),
        OffsetDateTime.now(ZoneId.systemDefault()),
        status);
  }

  private AgentConversation addLocalToolCallResults(
      C executionContext,
      AgentConfiguration agentConfiguration,
      DocumentHandling documentHandling,
      AgentConversation conversation) {
    final var currentTurn = conversation.currentTurn();
    LOGGER.debug(
        "Adding the results of the local tool calls of turn (iterationKey={}); calling the model again",
        currentTurn.iterationKey());

    throwIfLimitsReached(conversation, agentConfiguration);
    // the documents of the results are registered after all calls ran, in call order, so a call
    // never sees what another call of the same message returned
    final var input =
        answerLocalToolCalls(
            executionContext,
            CompositionResult.Ready.of(
                conversation.persistedContext(),
                documentHandling,
                ToolCallBatch.of(currentTurn.toolCalls())));
    final var agentContext = input.agentContextWithDocuments(conversation.persistedContext());
    final var nextConversation = conversation.nextRuntimeToolRound(input.messages(), agentContext);
    // the previous turn is the one whose tool calls these results belong to
    reportTurnStart(executionContext, agentConfiguration, documentHandling, nextConversation);
    return nextConversation;
  }

  /**
   * Reports the start of the current turn of {@code conversation} to agent instance history, with
   * the history view of its input messages.
   */
  private void reportTurnStart(
      C executionContext,
      AgentConfiguration agentConfiguration,
      DocumentHandling documentHandling,
      AgentConversation conversation) {
    agentInstanceClient.applyTurnStart(
        executionContext,
        agentConfiguration,
        conversation.agentInstanceKey(),
        documentHandling.historyView(
            conversation.currentTurn().inputMessages(),
            conversation.persistedContext(),
            executionContext.documentFactory()),
        conversation.currentTurn(),
        conversation.lastTurn(),
        OffsetDateTime.now(ZoneId.systemDefault()));
  }

  /** The input of the next turn, with the results of the local tool calls of the batch. */
  private TurnInput answerLocalToolCalls(
      AgentExecutionContext executionContext, CompositionResult.Ready ready) {
    return agentInputComposer.assemble(
        ready.withResults(
            localToolCallExecutor.execute(
                executionContext,
                ready.agentContext(),
                ready.documentHandling(),
                ready.unansweredToolCalls())));
  }

  /**
   * Calls the chat model, translating a {@link ChatModelRejectedException} - thrown directly by the
   * provider when it recognizes a known, unrecoverable-for-now condition - into the equivalent
   * coded {@link ConnectorException}. Exhaustive over the sealed hierarchy, so a future subtype
   * fails to compile here until handled.
   */
  private ChatResult executeChatModel(
      ChatModel chatModel, AgentExecutionContext executionContext, ConversationSnapshot snapshot) {
    try {
      return chatModel.execute(new ChatRequest(executionContext, snapshot));
    } catch (ChatModelRejectedException e) {
      throw switch (e) {
        case ContentFilteredException cfe ->
            new ConnectorException(
                AgentErrorCodes.ERROR_CODE_MODEL_RESPONSE_CONTENT_FILTERED,
                cfe.getMessage(),
                cfe,
                rejectionErrorVariables(cfe));
        case ContextWindowExceededException cwe ->
            new ConnectorException(
                AgentErrorCodes.ERROR_CODE_MODEL_CONTEXT_WINDOW_EXCEEDED,
                cwe.getMessage(),
                cwe,
                rejectionErrorVariables(cwe));
        case GuardrailInterventionException gie ->
            new ConnectorException(
                AgentErrorCodes.ERROR_CODE_MODEL_RESPONSE_GUARDRAIL_INTERVENED,
                gie.getMessage(),
                gie,
                rejectionErrorVariables(gie));
      };
    }
  }

  /**
   * Surfaces the stop reason and any text the provider had already produced before the rejection as
   * a nested {@code rejection} error variable, so that a BPMN error boundary event can read what
   * the model was doing when it was cut off. Empty when the provider rejected the request before
   * producing any partial result at all.
   */
  private static Map<String, Object> rejectionErrorVariables(ChatModelRejectedException e) {
    final var partialResult = e.partialResult();
    if (partialResult == null) {
      return Map.of();
    }

    final var assistantMessage = partialResult.assistantMessage();
    final Map<String, Object> rejection = new LinkedHashMap<>();
    if (assistantMessage.stopReason() != null) {
      rejection.put("stopReason", assistantMessage.stopReason().value());
    }
    final var text = MessageUtil.contentText(assistantMessage);
    if (!text.isBlank()) {
      rejection.put("text", text);
    }
    return rejection.isEmpty() ? Map.of() : Map.of("rejection", Map.copyOf(rejection));
  }

  private void throwIfLimitsReached(
      AgentConversation conversation, AgentConfiguration configuration) {
    throwIfLimitsReached(conversation.totalMetrics(), configuration);
  }

  private void throwIfLimitsReached(AgentMetrics metrics, AgentConfiguration configuration) {
    LOGGER.trace("Validating configured limits for agent execution");
    var limit = configuration.maxModelCalls();
    if (metrics.modelCalls() >= limit) {
      throw new ConnectorException(
          AgentErrorCodes.ERROR_CODE_MAXIMUM_NUMBER_OF_MODEL_CALLS_REACHED,
          "Maximum number of model calls reached (modelCalls: %d, limit: %d)"
              .formatted(metrics.modelCalls(), limit));
    }
  }

  private @Nullable SystemMessage createSystemMessage(
      AgentExecutionContext executionContext, AgentContext agentContext) {
    LOGGER.trace("Composing system message");
    var composedPrompt = systemPromptComposer.compose(executionContext, agentContext);
    if (StringUtils.isBlank(composedPrompt)) {
      return null;
    }
    return SystemMessage.builder().content(MessageUtil.singleTextContent(composedPrompt)).build();
  }

  private AgentInstanceUpdateStatus nextAgentInstanceState(int toolCallsDelta) {
    return toolCallsDelta == 0
        ? AgentInstanceUpdateStatus.IDLE
        : AgentInstanceUpdateStatus.TOOL_CALLING;
  }

  private R dispatchToolDiscovery(
      C executionContext, AgentContext agentContext, List<ToolCall> discoveryToolCalls) {
    var response =
        AgentResponse.builder()
            .context(agentContext)
            .toolCalls(discoveryToolCalls.stream().map(ToolCallProcessVariable::from).toList())
            .build();
    agentInstanceClient.applyToolDiscoveryStart(executionContext, agentContext.agentInstanceKey());
    return buildConnectorResponse(executionContext, null, response, null);
  }

  /** Called when no agent response should be produced this turn. Default: no-op response. */
  protected R handleNoOp(C executionContext) {
    return buildConnectorResponse(executionContext, null, null, null);
  }

  /**
   * Called when {@link AgentConversationTurnInputComposer} returns {@link
   * CompositionResult.NoInput} — no input (user prompt, documents or events) could be composed for
   * this turn. Subclasses decide whether this is a hard error (throw) or a benign wait (no-op
   * response), and own the error code/message and logging.
   */
  protected abstract R handleNoInput(C executionContext);

  /**
   * Builds the connector response from the agent response. Conversation, agent response, and
   * listener may be null (e.g. on no-op, cancellation, or tool-discovery paths). The conversation
   * is provided on the proceed path so subclasses can derive response details (e.g. whether to
   * cancel remaining tool instances) from the turn input.
   */
  protected abstract R buildConnectorResponse(
      final C executionContext,
      @Nullable final AgentConversation conversation,
      @Nullable final AgentResponse agentResponse,
      @Nullable final AgentJobCompletionListener completionListener);

  private static <C extends AgentExecutionContext>
      @Nullable AgentJobCompletionListener createStoreCompletionListener(
          C executionContext, ConversationStore store, @Nullable AgentResponse agentResponse) {
    if (agentResponse == null) {
      return null;
    }
    var context = agentResponse.context();
    return new AgentJobCompletionListener() {
      @Override
      public void onJobCompleted() {
        store.onJobCompleted(executionContext, context);
      }

      @Override
      public void onJobCompletionFailed(JobCompletionFailure failure) {
        store.onJobCompletionFailed(executionContext, context, failure);
      }
    };
  }
}
