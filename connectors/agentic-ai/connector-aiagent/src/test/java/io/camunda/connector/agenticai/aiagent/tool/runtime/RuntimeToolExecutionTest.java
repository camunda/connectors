/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.tool.runtime;

import static io.camunda.connector.agenticai.aiagent.model.message.content.TextContent.textContent;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolKind;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RuntimeToolExecutionTest {

  private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-10-05T10:00:00Z");
  private static final ToolCall CALL =
      new ToolCall("call-1", "acme_lookup", Map.of()).withKind(ToolKind.RUNTIME);

  @Test
  void anErrorOutcomeGivesAFlaggedResultAndASuccessAnUnflaggedOne() {
    final var error =
        new RuntimeToolExecution(CALL, RuntimeToolResult.error("no"), NOW, NOW).toolCallResult();
    final var success =
        new RuntimeToolExecution(CALL, RuntimeToolResult.success("yes"), NOW, NOW).toolCallResult();

    assertThat(error)
        .isEqualTo(
            ToolCallResultContent.builder()
                .id("call-1")
                .name("acme_lookup")
                .content(List.of(textContent("no")))
                .completedAt(NOW)
                .build()
                .asToolCallError());
    assertThat(error.isToolCallError()).isTrue();
    assertThat(success)
        .isEqualTo(
            ToolCallResultContent.builder()
                .id("call-1")
                .name("acme_lookup")
                .content(List.of(textContent("yes")))
                .completedAt(NOW)
                .build());
  }
}
