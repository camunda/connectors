/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.assistantMessage;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.userMessage;
import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.agenticai.aiagent.conversation.AgentInput;
import io.camunda.connector.agenticai.aiagent.conversation.PreviousConversation;
import io.camunda.connector.agenticai.aiagent.conversation.TurnReconstructor;
import io.camunda.connector.agenticai.aiagent.memory.conversation.inprocess.InProcessConversationContext;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentState;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.request.EventHandlingConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.EventHandlingConfiguration.EventHandlingBehavior;
import io.camunda.connector.agenticai.aiagent.model.request.PromptConfiguration.UserPromptConfiguration;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistryImpl;
import io.camunda.connector.agenticai.aiagent.tool.TurnHookGatewayToolHandler;
import io.camunda.connector.agenticai.testutil.TestAgentFeatures;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** The state that the gateway tool handlers return for the arrived results of a turn. */
class AgentConversationTurnInputComposerGatewayStateTest {

  private static final String FILES = "files";
  private static final String MAIL = "mail";

  private static final ToolDefinition WEATHER_TOOL =
      new ToolDefinition("getWeather", "Weather", Map.of("type", "object"));
  private static final ToolDefinition OPEN_TOOL = TurnHookGatewayToolHandler.tool(FILES, "open");
  private static final ToolDefinition SEND_TOOL = TurnHookGatewayToolHandler.tool(MAIL, "send");

  private static final AgentContext CONTEXT =
      AgentContext.builder()
          .state(AgentState.READY)
          .features(TestAgentFeatures.DOCUMENT_REFERENCES_ON)
          .conversation(InProcessConversationContext.builder("conv").build())
          .toolDefinitions(List.of(WEATHER_TOOL, OPEN_TOOL, SEND_TOOL))
          .properties(
              Map.of("unrelated", "kept", FILES, Map.of("ids", List.of("earlier"), "stale", true)))
          .build();

  private static final AgentConfiguration CONFIG =
      new AgentConfiguration(
          castToNonNull(null), castToNonNull(null), castToNonNull(null), null, null, null, null);

  private static final AgentConfiguration INTERRUPTING_CONFIG =
      new AgentConfiguration(
          castToNonNull(null),
          castToNonNull(null),
          castToNonNull(null),
          null,
          null,
          new EventHandlingConfiguration(EventHandlingBehavior.INTERRUPT_TOOL_CALLS),
          null);

  private static final ToolCall OPEN_FIRST = new ToolCall("c1", "open", Map.of());
  private static final ToolCall SEND = new ToolCall("c2", "send", Map.of());
  private static final ToolCall WEATHER = new ToolCall("c3", "getWeather", Map.of());
  private static final ToolCall OPEN_SECOND = new ToolCall("c4", "open", Map.of());

  private final TurnHookGatewayToolHandler files =
      new TurnHookGatewayToolHandler(FILES)
          .updatingState((context, results) -> Optional.of(withEarlier(context, FILES, results)));
  private final TurnHookGatewayToolHandler mail =
      new TurnHookGatewayToolHandler(MAIL)
          .updatingState((context, results) -> Optional.of(withEarlier(context, MAIL, results)));

  private final GatewayToolHandlerRegistryImpl registry =
      new GatewayToolHandlerRegistryImpl(List.of(files, mail));
  private final AgentConversationTurnInputComposerImpl composer =
      new AgentConversationTurnInputComposerImpl(registry, new ToolCallResultsInputBuilder());

  /**
   * A state that is a function of the stored state and the results: the earlier ids and these. It
   * holds nothing else, so an entry that the agent merged instead of replaced would show it.
   */
  private static Map<String, Object> withEarlier(
      AgentContext context, String type, List<ToolCallResult> results) {
    final var stored = (Map<?, ?>) context.properties().getOrDefault(type, Map.of());
    final var earlier =
        Optional.ofNullable(stored.get("ids")).map(ids -> (List<?>) ids).orElse(List.of()).stream()
            .map(String::valueOf);
    return Map.of("ids", Stream.concat(earlier, results.stream().map(ToolCallResult::id)).toList());
  }

  private static ToolCallResult result(ToolCall call) {
    return ToolCallResult.builder().id(call.id()).name(call.name()).content("done").build();
  }

  private static PreviousConversation previousConversationWith(ToolCall... calls) {
    final List<Message> stored =
        List.of(userMessage("hi"), assistantMessage("calling", List.of(calls)));
    return TurnReconstructor.reconstruct(stored);
  }

  private CompositionResult resolve(
      AgentConfiguration configuration,
      PreviousConversation previous,
      List<ToolCallResult> results) {
    final var input =
        AgentInput.from(
            new UserPromptConfiguration("user input", List.of()),
            DocumentDelivery.CONTENT,
            results);
    return composer.resolve(
        configuration,
        CONTEXT,
        TestDocuments.documentHandlingResolver(registry).resolve(CONTEXT),
        previous,
        input);
  }

  private TurnInput assembled(CompositionResult result) {
    assertThat(result).isInstanceOf(CompositionResult.Ready.class);
    return composer.assemble((CompositionResult.Ready) result);
  }

  @Test
  void handlersThatOverrideNoTurnHookChangeNoProperty() {
    final var plainRegistry =
        new GatewayToolHandlerRegistryImpl(
            List.of(new TurnHookGatewayToolHandler(FILES), new TurnHookGatewayToolHandler(MAIL)));
    final var plainComposer =
        new AgentConversationTurnInputComposerImpl(
            plainRegistry, new ToolCallResultsInputBuilder());
    final var input =
        AgentInput.from(
            new UserPromptConfiguration("user input", List.of()),
            DocumentDelivery.CONTENT,
            List.of(result(OPEN_FIRST), result(SEND)));

    final var resolved =
        plainComposer.resolve(
            CONFIG,
            CONTEXT,
            TestDocuments.documentHandlingResolver(plainRegistry).resolve(CONTEXT),
            previousConversationWith(OPEN_FIRST, SEND),
            input);

    assertThat(resolved).isInstanceOf(CompositionResult.Ready.class);
    final var ready = (CompositionResult.Ready) resolved;
    assertThat(ready.propertyChanges()).isEmpty();
    final var turnInput = plainComposer.assemble(ready);
    assertThat(turnInput.properties()).isEmpty();
    assertThat(turnInput.agentContextWithDocuments(CONTEXT)).isEqualTo(CONTEXT);
  }

  @Test
  void eachHandlerGetsTheArrivedResultsOfItsToolsInCallOrderAndChangesOnlyItsOwnEntry() {
    // the results arrive in another order than the calls
    final var arrived =
        List.of(result(OPEN_SECOND), result(WEATHER), result(SEND), result(OPEN_FIRST));

    final var resolved =
        resolve(CONFIG, previousConversationWith(OPEN_FIRST, SEND, WEATHER, OPEN_SECOND), arrived);

    assertThat(files.stateQuestions)
        .singleElement()
        .satisfies(results ->
            assertThat(results).extracting(ToolCallResult::id).containsExactly("c1", "c4"));
    assertThat(mail.stateQuestions)
        .singleElement()
        .satisfies(
            results -> assertThat(results).extracting(ToolCallResult::id).containsExactly("c2"));
    assertThat(((CompositionResult.Ready) resolved).propertyChanges())
        .containsOnlyKeys(FILES, MAIL);

    final var updated = assembled(resolved).agentContextWithDocuments(CONTEXT);

    assertThat(updated.properties())
        .containsOnly(
            Map.entry("unrelated", "kept"),
            // the entry is replaced as a whole: "stale" of the stored entry is gone
            Map.entry(FILES, Map.of("ids", List.of("earlier", "c1", "c4"))),
            Map.entry(MAIL, Map.of("ids", List.of("c2"))));
    assertThat(updated.withProperties(CONTEXT.properties())).isEqualTo(CONTEXT);
  }

  @Test
  void aHandlerGetsNeitherACancelledResultNorTheResultOfARejectedCall() {
    final var rejected = OPEN_SECOND.withRejection("Call 'open' once per turn.");
    final var event = ToolCallResult.builder().content("An event occurred").build();

    final var resolved =
        resolve(
            INTERRUPTING_CONFIG,
            previousConversationWith(OPEN_FIRST, rejected, SEND),
            // the process also sends a result for the rejected call, which no turn waits for
            List.of(result(OPEN_FIRST), result(rejected), event));

    // the result of the call to mail is missing and cancelled, so mail has nothing to learn from
    assertThat(files.stateQuestions)
        .singleElement()
        .satisfies(
            results -> assertThat(results).extracting(ToolCallResult::id).containsExactly("c1"));
    assertThat(mail.stateQuestions).isEmpty();
    assertThat(((CompositionResult.Ready) resolved).propertyChanges()).containsOnlyKeys(FILES);
    assertThat(assembled(resolved).agentContextWithDocuments(CONTEXT).properties())
        .containsEntry(FILES, Map.of("ids", List.of("earlier", "c1")))
        .doesNotContainKey(MAIL);
  }

  @Test
  void aTurnThatIsStillWaitingForResultsAsksNoHandlerAndChangesNothing() {
    final var resolved =
        resolve(CONFIG, previousConversationWith(OPEN_FIRST, SEND), List.of(result(OPEN_FIRST)));

    assertThat(resolved).isInstanceOf(CompositionResult.Deferred.class);
    assertThat(files.stateQuestions).isEmpty();
    assertThat(mail.stateQuestions).isEmpty();
  }

  @Test
  void aHandlerIsNotAskedWithoutAResultOfItsTools() {
    final var resolved =
        resolve(
            CONFIG,
            previousConversationWith(WEATHER, SEND),
            List.of(result(WEATHER), result(SEND)));

    assertThat(files.stateQuestions).isEmpty();
    assertThat(((CompositionResult.Ready) resolved).propertyChanges()).containsOnlyKeys(MAIL);
  }

  @Test
  void aJobThatRunsAgainWithTheSameStoredContextAndResultsGetsTheSameContext() {
    final var previous = previousConversationWith(OPEN_FIRST, SEND, WEATHER, OPEN_SECOND);
    final var arrived =
        List.of(result(OPEN_FIRST), result(SEND), result(WEATHER), result(OPEN_SECOND));

    final var firstRun =
        assembled(resolve(CONFIG, previous, arrived)).agentContextWithDocuments(CONTEXT);
    final var secondRun =
        assembled(resolve(CONFIG, previous, arrived)).agentContextWithDocuments(CONTEXT);

    assertThat(secondRun).isEqualTo(firstRun);
    // the second run starts from the stored context again, not from the result of the first run
    assertThat(secondRun.properties())
        .containsEntry(FILES, Map.of("ids", List.of("earlier", "c1", "c4")));
  }
}
