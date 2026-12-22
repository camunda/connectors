/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.assistantMessage;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolHandler;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolCallRejection;
import io.camunda.connector.agenticai.aiagent.document.DocumentParameterResolver;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolMetadata;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistryImpl;
import io.camunda.connector.agenticai.aiagent.tool.TurnHookGatewayToolHandler;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The rejections that the gateway tool handlers add to the calls of a message at admission. */
class ToolCallAdmissionGatewayRejectionsTest {

  private static final String FILES = "files";
  private static final String MAIL = "mail";

  private static final ToolDefinition PROCESS_TOOL =
      new ToolDefinition("getWeather", "Weather", Map.of("type", "object"));
  private static final ToolDefinition FILES_TOOL = TurnHookGatewayToolHandler.tool(FILES, "open");
  private static final ToolDefinition MAIL_TOOL = TurnHookGatewayToolHandler.tool(MAIL, "send");

  private static final List<ToolDefinition> TOOLS = List.of(PROCESS_TOOL, FILES_TOOL, MAIL_TOOL);
  private static final AgentContext CONTEXT = AgentContext.empty().withToolDefinitions(TOOLS);

  private static final ToolCall WEATHER = new ToolCall("c0", "getWeather", Map.of());
  private static final ToolCall OPEN_FIRST = new ToolCall("c1", "open", Map.of());
  private static final ToolCall OPEN_AGAIN = new ToolCall("c2", "open", Map.of());
  private static final ToolCall SEND = new ToolCall("c3", "send", Map.of());

  /** The rule of a handler across the calls of a turn: one call of a tool per turn. */
  private static List<ToolCallRejection> rejectRepeatedCalls(List<ToolCall> calls) {
    final var rejections = new ArrayList<ToolCallRejection>();
    final var seen = new HashSet<String>();
    for (final var call : calls) {
      if (!seen.add(call.name())) {
        rejections.add(
            new ToolCallRejection(call.id(), "Call '%s' once per turn.".formatted(call.name())));
      }
    }
    return rejections;
  }

  private static List<ToolCallRejection> rejectAll(List<ToolCall> calls, String reason) {
    return calls.stream().map(call -> new ToolCallRejection(call.id(), reason)).toList();
  }

  private static ToolCallAdmission admissionWith(GatewayToolHandler... handlers) {
    return new ToolCallAdmission(
        new DocumentParameterResolver(TestObjectMapperSupplier.INSTANCE),
        new GatewayToolHandlerRegistryImpl(List.of(handlers)),
        true);
  }

  @Test
  void aHandlerThatOverridesNoTurnHookChangesNoCall() {
    final var handler = new TurnHookGatewayToolHandler(FILES);

    final var admitted =
        admissionWith(handler).admit(CONTEXT, TOOLS, message(WEATHER, OPEN_FIRST, OPEN_AGAIN));

    assertThat(admitted.toolCalls()).containsExactly(WEATHER, OPEN_FIRST, OPEN_AGAIN);
  }

  @Test
  void aRejectionOfAHandlerIsTheRejectionOfTheStoredCallAndTheCallIsNeverCarriedOut() {
    final var handler =
        new TurnHookGatewayToolHandler(FILES, (context, calls) -> rejectRepeatedCalls(calls));

    final var admitted =
        admissionWith(handler).admit(CONTEXT, TOOLS, message(WEATHER, OPEN_FIRST, OPEN_AGAIN));

    assertThat(admitted.toolCalls())
        .containsExactly(
            WEATHER, OPEN_FIRST, OPEN_AGAIN.withRejection("Call 'open' once per turn."));
    final var rejected = admitted.toolCalls().get(2);
    assertThat(rejected.resultSource()).isEqualTo(ToolCall.ResultSource.REJECTED);
    assertThat(rejected.isLocal()).isTrue();
  }

  @Test
  void aCallThatHasARejectionAlreadyIsNotGivenToTheHandlerAndKeepsItsRejection() {
    final var discarded =
        OPEN_FIRST.withRejection(
            "The arguments of this call were not a JSON object and were discarded.");
    final var handler =
        new TurnHookGatewayToolHandler(
            FILES, (context, calls) -> rejectAll(calls, "Rejected by the handler."));

    final var admitted =
        admissionWith(handler).admit(CONTEXT, TOOLS, message(discarded, OPEN_AGAIN));

    assertThat(handler.admissionQuestions).containsExactly(List.of(OPEN_AGAIN));
    assertThat(admitted.toolCalls())
        .containsExactly(discarded, OPEN_AGAIN.withRejection("Rejected by the handler."));
  }

  @Test
  void aCallThatFailsTheSchemaCheckIsNotRejectedAgainByTheHandler() {
    final var strictTool =
        new ToolDefinition(
                "strict",
                "Strict",
                Map.of("type", "object", "properties", Map.of("n", Map.of("type", "integer"))))
            .withMetadata(new GatewayToolMetadata(FILES, "element_strict").toToolMetadata());
    final var wrongCall = new ToolCall("c1", "strict", Map.of("n", "text"));
    final var rightCall = new ToolCall("c2", "strict", Map.of("n", 1));
    final var handler =
        new TurnHookGatewayToolHandler(
            FILES, (context, calls) -> rejectAll(calls, "Rejected by the handler."));

    final var admitted =
        admissionWith(handler)
            .admit(
                AgentContext.empty().withToolDefinitions(List.of(strictTool)),
                List.of(strictTool),
                message(wrongCall, rightCall));

    assertThat(handler.admissionQuestions).containsExactly(List.of(rightCall));
    assertThat(admitted.toolCalls().get(0).rejection())
        .startsWith("The arguments do not match the input schema of the tool 'strict'");
    assertThat(admitted.toolCalls().get(1).rejection()).isEqualTo("Rejected by the handler.");
  }

  @Test
  void aHandlerGetsTheCallsOfItsOwnToolsAndCannotRejectTheCallOfAnotherTool() {
    final var files =
        new TurnHookGatewayToolHandler(
            FILES,
            (context, calls) -> {
              final var all = new ArrayList<>(rejectAll(calls, "Rejected by files."));
              all.add(new ToolCallRejection(SEND.id(), "Files rejects a call of mail."));
              all.add(new ToolCallRejection(WEATHER.id(), "Files rejects a call of the process."));
              return all;
            });
    final var mail = new TurnHookGatewayToolHandler(MAIL, (context, calls) -> List.of());

    final var admitted =
        admissionWith(files, mail).admit(CONTEXT, TOOLS, message(WEATHER, OPEN_FIRST, SEND));

    assertThat(files.admissionQuestions).containsExactly(List.of(OPEN_FIRST));
    assertThat(mail.admissionQuestions).containsExactly(List.of(SEND));
    assertThat(admitted.toolCalls())
        .containsExactly(WEATHER, OPEN_FIRST.withRejection("Rejected by files."), SEND);
  }

  @Test
  void aHandlerIsNotAskedWhenTheMessageHasNoCallOfItsTools() {
    final var handler =
        new TurnHookGatewayToolHandler(FILES, (context, calls) -> rejectRepeatedCalls(calls));

    admissionWith(handler).admit(CONTEXT, TOOLS, message(WEATHER, SEND));

    assertThat(handler.admissionQuestions).isEmpty();
  }

  @Test
  void aCallOfAToolThatIsNotOfferedIsRejectedAndNotGivenToTheHandler() {
    final var handler =
        new TurnHookGatewayToolHandler(FILES, (context, calls) -> rejectRepeatedCalls(calls));
    final var unknown = new ToolCall("c4", "open", Map.of());

    final var admitted =
        admissionWith(handler).admit(CONTEXT, List.of(PROCESS_TOOL), message(unknown));

    assertThat(admitted.toolCalls())
        .containsExactly(unknown.withRejection("The tool 'open' does not exist."));
    assertThat(handler.admissionQuestions).isEmpty();
  }

  @Test
  void theFirstRejectionOfACallStandsWhenAHandlerRejectsItTwice() {
    final var handler =
        new TurnHookGatewayToolHandler(
            FILES,
            (context, calls) ->
                List.of(
                    new ToolCallRejection(OPEN_FIRST.id(), "First reason."),
                    new ToolCallRejection(OPEN_FIRST.id(), "Second reason.")));

    final var admitted = admissionWith(handler).admit(CONTEXT, TOOLS, message(OPEN_FIRST));

    assertThat(admitted.toolCalls()).containsExactly(OPEN_FIRST.withRejection("First reason."));
  }

  private static AssistantMessage message(ToolCall... calls) {
    return assistantMessage("calling tools", List.of(calls));
  }
}
