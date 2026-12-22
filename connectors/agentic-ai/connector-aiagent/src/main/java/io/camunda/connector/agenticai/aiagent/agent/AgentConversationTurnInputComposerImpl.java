/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.aiagent.agent.AgentErrorCodes.ERROR_CODE_TOOL_CALL_RESULTS_ON_EMPTY_CONTEXT;
import static io.camunda.connector.agenticai.aiagent.model.message.content.TextContent.textContent;

import io.camunda.connector.agenticai.aiagent.conversation.AgentInput;
import io.camunda.connector.agenticai.aiagent.conversation.AgentInput.UserPrompt;
import io.camunda.connector.agenticai.aiagent.conversation.PreviousConversation;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.message.MessageUtil;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.request.EventHandlingConfiguration;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistry;
import io.camunda.connector.api.error.ConnectorException;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class AgentConversationTurnInputComposerImpl implements AgentConversationTurnInputComposer {

  private static final Logger LOGGER =
      LoggerFactory.getLogger(AgentConversationTurnInputComposerImpl.class);

  private static final String EVENT_CONTENT_EMPTY =
      "An event was triggered but no content was returned.";
  private static final String EVENT_CONTENT_EMPTY_INTERRUPT_TOOL_CALLS_EMPTY_MESSAGE =
      EVENT_CONTENT_EMPTY + " All in-flight tool executions were canceled.";
  private static final String EVENT_CONTENT_EMPTY_WAIT_FOR_TOOL_CALL_RESULTS_EMPTY_MESSAGE =
      EVENT_CONTENT_EMPTY
          + " Execution waited for all in-flight tool executions to complete before proceeding.";

  private final GatewayToolHandlerRegistry gatewayToolHandlers;
  private final ToolCallResultsInputBuilder toolCallResultsInputBuilder;

  public AgentConversationTurnInputComposerImpl(
      GatewayToolHandlerRegistry gatewayToolHandlers,
      ToolCallResultsInputBuilder toolCallResultsInputBuilder) {
    this.gatewayToolHandlers = gatewayToolHandlers;
    this.toolCallResultsInputBuilder = toolCallResultsInputBuilder;
  }

  @Override
  public CompositionResult resolve(
      AgentConfiguration configuration,
      AgentContext agentContext,
      DocumentHandling documentHandling,
      PreviousConversation previousConversation,
      AgentInput agentInput) {
    // tool call results arriving without a previous conversation is most likely a modeling error
    if (agentContext.conversation() == null && !agentInput.toolCallResults().isEmpty()) {
      throw new ConnectorException(
          ERROR_CODE_TOOL_CALL_RESULTS_ON_EMPTY_CONTEXT,
          "Agent received tool call results, but the agent context was empty (no previous conversation). Is the context configured correctly?");
    }

    boolean interruptToolCallsOnEventResults = interruptToolCallsOnEventResults(configuration);

    final var events =
        agentInput.eventMessages().stream()
            .map(eventResult ->
                eventInput(eventResult, interruptToolCallsOnEventResults, documentHandling))
            .reduce(TurnInput.empty(), TurnInput::followedBy);

    boolean expectingToolCallResults =
        !previousConversation.turns().isEmpty()
            && previousConversation.turns().getLast().hasToolCalls();

    if (expectingToolCallResults) {
      boolean interruptMissingToolCalls = interruptToolCallsOnEventResults && !events.isEmpty();

      final var previousTurn = previousConversation.turns().getLast();

      final var processResults =
          resolveProcessToolCallResults(
              agentContext,
              previousTurn.processToolCalls(),
              agentInput.toolCallResults(),
              interruptMissingToolCalls);
      final var processEntries =
          processResults.arrivedResults().stream()
              .map(result -> documentHandling.processToolCallEntry(agentContext, result))
              .toList();

      // either we have all results or we interrupted the missing tool calls
      // if incomplete, we wait on further tool call results to be added
      if (!processResults.complete()) {
        return new CompositionResult.Deferred(processEntries);
      }

      // the handlers see the results that arrived, before the cancelled results are added
      final var propertyChanges =
          gatewayToolHandlers.updatedStatesAfterTurn(agentContext, processResults.arrivedResults());

      var batch = ToolCallBatch.of(previousTurn.toolCalls()).withEntries(processEntries);
      if (interruptMissingToolCalls) {
        // every call without a result is cancelled: the missing process calls and the runtime
        // calls that were not executed yet; a rejected call keeps its rejection
        batch =
            batch.withEntries(
                batch.unanswered().stream()
                    .map(call -> cancelled(agentContext, call, documentHandling))
                    .toList());
      }
      return new CompositionResult.Ready(
          agentContext, documentHandling, batch, TurnInput.empty(), events, propertyChanges);
    }

    final var userPrompt = userPromptInput(agentInput.userPrompt(), documentHandling);
    if (userPrompt.isEmpty() && events.isEmpty()) {
      LOGGER.debug("Not proceeding as no user content was found to add.");
      return new CompositionResult.NoInput();
    }
    return new CompositionResult.Ready(
        agentContext, documentHandling, ToolCallBatch.of(List.of()), userPrompt, events);
  }

  @Override
  public TurnInput assemble(CompositionResult.Ready ready) {
    final var input =
        ready.toolCallBatch().toolCalls().isEmpty()
            ? ready.userPrompt()
            : toolCallResultsInputBuilder.toolCallResultsInput(
                ready.agentContext().documents(), ready.toolCallBatch(), ready.documentHandling());
    return input.followedBy(ready.events()).withProperties(ready.propertyChanges());
  }

  /** The user message of the user prompt and its documents, empty without user content. */
  private TurnInput userPromptInput(UserPrompt userPrompt, DocumentHandling documentHandling) {

    final var messageId = MessageUtil.generateId();
    final var content = new ArrayList<Content>();

    // add user prompt text
    final var userPromptText = userPrompt.prompt();
    if (StringUtils.isNotBlank(userPromptText)) {
      content.add(textContent(userPromptText));
    }

    final var documents = documentHandling.userPromptDocuments(userPrompt, messageId);
    content.addAll(documents.content());

    if (content.isEmpty()) {
      LOGGER.debug("Not adding user message as no user content was found to add.");
      return TurnInput.empty();
    }
    return new TurnInput(
        List.of(
            UserMessage.builder()
                .id(messageId)
                .content(content)
                .metadata(MessageMetadata.defaults())
                .build()),
        documents.documents());
  }

  /**
   * @param arrivedResults the process results that arrived (correlated and gateway-transformed), in
   *     tool-call order
   * @param complete whether every process tool call has a result, or the missing ones are cancelled
   *     via interrupt
   */
  private record ProcessToolCallResults(List<ToolCallResult> arrivedResults, boolean complete) {}

  private ProcessToolCallResults resolveProcessToolCallResults(
      AgentContext agentContext,
      List<ToolCall> processToolCalls,
      List<ToolCallResult> toolCallResults,
      boolean interruptMissingToolCalls) {
    final var transformedToolCallResults =
        gatewayToolHandlers.transformToolCallResults(agentContext, toolCallResults);
    final var toolCallResultsById =
        transformedToolCallResults.stream()
            .collect(Collectors.toMap(ToolCallResult::id, Function.identity()));

    final var missingToolCalls = new ArrayList<ToolCall>();
    final var arrivedToolCallResults = new ArrayList<ToolCallResult>();
    processToolCalls.forEach(toolCall -> {
      final var result = toolCallResultsById.get(toolCall.id());
      if (result != null) {
        arrivedToolCallResults.add(result);
      } else {
        missingToolCalls.add(toolCall);
      }
    });

    // some results still missing, not interrupting due to events -> we wait for more to arrive
    if (!missingToolCalls.isEmpty() && !interruptMissingToolCalls) {
      if (LOGGER.isDebugEnabled()) {
        LOGGER.debug(
            "Not adding tool call result message as tool call IDs {} were missing in tool call results.",
            missingToolCalls.stream().map(ToolCall::id).toList());
      }
      return new ProcessToolCallResults(arrivedToolCallResults, false);
    }
    return new ProcessToolCallResults(arrivedToolCallResults, true);
  }

  /** The entry of the cancelled result of a call, built like the entry of a process result. */
  private ToolCallBatch.Entry cancelled(
      AgentContext agentContext, ToolCall toolCall, DocumentHandling documentHandling) {
    LOGGER.debug("Missing tool call result for ID: {}. Marking as canceled.", toolCall.id());
    return documentHandling.processToolCallEntry(
        agentContext,
        ToolCallResult.forCancelledToolCall(
            toolCall.id(), toolCall.name(), OffsetDateTime.now(ZoneId.systemDefault())));
  }

  /** The user message of an event and the documents of the event. */
  private TurnInput eventInput(
      ToolCallResult eventResult,
      boolean interruptToolCallsOnEventResults,
      DocumentHandling documentHandling) {
    Object eventContent = eventResult.content();
    final var messageId = MessageUtil.generateId();

    // events arrive as ToolCallResult with null id/name, so their documents have no tool call
    final var eventMessage =
        eventContent == null || isEventContentEmpty(eventContent)
            ? new DocumentHandling.MessageDocuments(
                List.of(
                    textContent(
                        interruptToolCallsOnEventResults
                            ? EVENT_CONTENT_EMPTY_INTERRUPT_TOOL_CALLS_EMPTY_MESSAGE
                            : EVENT_CONTENT_EMPTY_WAIT_FOR_TOOL_CALL_RESULTS_EMPTY_MESSAGE)),
                List.of())
            : documentHandling.eventContent(eventResult, messageId);

    return new TurnInput(
        List.of(
            UserMessage.builder()
                .id(messageId)
                .content(eventMessage.content())
                .metadata(MessageMetadata.defaults())
                .build()),
        eventMessage.documents());
  }

  private boolean isEventContentEmpty(@Nullable Object eventContent) {
    return switch (eventContent) {
      case null -> true;
      case String textContent -> StringUtils.isBlank(textContent);
      case Collection<?> collection -> collection.isEmpty();
      case Map<?, ?> map -> map.isEmpty();
      default -> false;
    };
  }

  private boolean interruptToolCallsOnEventResults(AgentConfiguration configuration) {
    final var behavior =
        Optional.ofNullable(configuration.events())
            .map(EventHandlingConfiguration::behavior)
            .orElse(null);

    return behavior == EventHandlingConfiguration.EventHandlingBehavior.INTERRUPT_TOOL_CALLS;
  }
}
