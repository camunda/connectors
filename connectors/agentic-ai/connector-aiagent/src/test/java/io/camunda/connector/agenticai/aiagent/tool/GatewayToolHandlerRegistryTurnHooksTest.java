/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.tool;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** How the registry hands the results of a turn to the gateway tool handlers. */
class GatewayToolHandlerRegistryTurnHooksTest {

  private static final ToolDefinition PROCESS_TOOL =
      new ToolDefinition("getWeather", "Weather", Map.of("type", "object"));
  private static final AgentContext CONTEXT =
      AgentContext.empty()
          .withToolDefinitions(
              List.of(
                  PROCESS_TOOL,
                  TurnHookGatewayToolHandler.tool("files", "open"),
                  TurnHookGatewayToolHandler.tool("mail", "send")));

  private final TurnHookGatewayToolHandler files =
      new TurnHookGatewayToolHandler("files")
          .updatingState((context, results) -> Optional.of(Map.of("count", results.size())));
  private final TurnHookGatewayToolHandler mail =
      new TurnHookGatewayToolHandler("mail").updatingState((context, results) -> Optional.empty());
  private final GatewayToolHandlerRegistryImpl registry =
      new GatewayToolHandlerRegistryImpl(List.of(files, mail));

  private static ToolCallResult result(String id, String name) {
    return ToolCallResult.builder().id(id).name(name).content("done").build();
  }

  @Test
  void aHandlerChangesOnlyItsOwnEntryAndAnEmptyAnswerChangesNothing() {
    final var changes =
        registry.updatedStatesAfterTurn(
            CONTEXT, List.of(result("c1", "open"), result("c2", "send"), result("c3", "open")));

    assertThat(changes).containsExactly(Map.entry("files", Map.of("count", 2)));
    assertThat(mail.stateQuestions)
        .singleElement()
        .satisfies(
            results -> assertThat(results).extracting(ToolCallResult::id).containsExactly("c2"));
  }

  @Test
  void theOwnerOfAResultIsTheGatewayOfItsToolDefinition() {
    final var changes =
        registry.updatedStatesAfterTurn(
            CONTEXT,
            List.of(
                // a tool of the process, a tool that the agent does not know and a result without a
                // name belong to no gateway
                result("c1", "getWeather"),
                result("c2", "unknown"),
                ToolCallResult.builder().id("c3").content("done").build()));

    assertThat(changes).isEmpty();
    assertThat(files.stateQuestions).isEmpty();
    assertThat(mail.stateQuestions).isEmpty();
  }

  @Test
  void aHandlerWithoutAnOverrideChangesNothing() {
    final var plain =
        new GatewayToolHandlerRegistryImpl(List.of(new TurnHookGatewayToolHandler("files")));

    assertThat(plain.updatedStatesAfterTurn(CONTEXT, List.of(result("c1", "open")))).isEmpty();
  }
}
