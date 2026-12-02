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
package io.camunda.connector.e2e.agenticai.aiagent.task.provider.anthropic;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.BooleanNode;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.anthropic.AnthropicMessagesRecordedConversation;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.anthropic.StreamingAnthropicMessagesSseChatModelStubs;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.spi.ToolCallStub;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.spi.TurnStub;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.process.test.api.CamundaAssert;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;

/**
 * The native Anthropic provider sends {@code is_error: true} with the result of a rejected tool
 * call on the AI Agent Task. The rejection must survive the BPMN loop through the ad-hoc
 * sub-process while the process tool of the same turn runs. The rejected call names a tool that
 * does not exist.
 */
@SlowTest
class AgentTaskAnthropicToolErrorFlagTests extends BaseAnthropicTaskTest {

  private static final String PROCESS_TOOL = "SuperfluxProduct";
  private static final String PROCESS_TOOL_RESULT = "24";
  private static final String UNKNOWN_TOOL = "Delete_Items";
  private static final String USER_PROMPT = "Calculate the superflux product of 5 and 3.";
  private static final String MIXED_CALLS_TEXT = "I will calculate and delete the items.";
  private static final String REJECTED_CALL_ID = "call_delete";
  private static final String PROCESS_TOOL_CALL_ID = "call_superflux";
  private static final String FINAL_TEXT = "The superflux product of 5 and 3 is 24.";

  @Test
  void flagsTheResultOfARejectedCallAfterTheProcessToolOfTheSameTurnCompletes() throws Exception {
    StreamingAnthropicMessagesSseChatModelStubs.stubConversation(
        TurnStub.toolCalls(
            MIXED_CALLS_TEXT,
            10,
            20,
            new ToolCallStub(REJECTED_CALL_ID, UNKNOWN_TOOL, "{}"),
            new ToolCallStub(PROCESS_TOOL_CALL_ID, PROCESS_TOOL, "{\"a\": 5, \"b\": 3}")),
        TurnStub.text(FINAL_TEXT, 10, 20));
    enqueueUserFeedback(userSatisfiedFeedback());

    final var zeebeTest =
        awaitProcessCompletion(createProcessInstance(Map.of("userPrompt", USER_PROMPT)));

    CamundaAssert.assertThat(zeebeTest.getProcessInstanceEvent())
        .hasNoActiveIncidents()
        .hasCompletedElement(PROCESS_TOOL, 1);
    assertThat(userFeedbackJobWorkerCounter.get()).isEqualTo(1);

    final var requests = AnthropicMessagesRecordedConversation.recorded().requests();
    assertThat(requests).as("model calls").hasSize(2);

    final var toolResults = toolResultBlocks(requests.getLast().rawBody());
    assertThat(toolResults)
        .as("tool_result blocks of the last request")
        .extracting(block -> block.path("tool_use_id").asText())
        .containsExactlyInAnyOrder(REJECTED_CALL_ID, PROCESS_TOOL_CALL_ID);

    final var processToolResult = toolResult(toolResults, PROCESS_TOOL_CALL_ID);
    assertThat(text(processToolResult)).isEqualTo(PROCESS_TOOL_RESULT);
    assertThat(processToolResult.has("is_error"))
        .as("is_error of the process tool result %s", processToolResult)
        .isFalse();

    final var rejectedResult = toolResult(toolResults, REJECTED_CALL_ID);
    assertThat(text(rejectedResult))
        .as("rejection of the call %s", REJECTED_CALL_ID)
        .isEqualTo("The tool '%s' does not exist.".formatted(UNKNOWN_TOOL));
    assertThat(rejectedResult.get("is_error"))
        .as("is_error of the rejected call result %s", rejectedResult)
        .isEqualTo(BooleanNode.TRUE);
  }

  /** The tool_result blocks of the last user message of the request body. */
  private List<JsonNode> toolResultBlocks(String rawBody) throws Exception {
    final var messages = objectMapper.readTree(rawBody).path("messages");
    final var lastMessage = messages.get(messages.size() - 1);
    assertThat(lastMessage.path("role").asText()).isEqualTo("user");
    return StreamSupport.stream(lastMessage.path("content").spliterator(), false)
        .filter(block -> "tool_result".equals(block.path("type").asText()))
        .toList();
  }

  private static JsonNode toolResult(List<JsonNode> toolResults, String toolUseId) {
    return toolResults.stream()
        .filter(block -> toolUseId.equals(block.path("tool_use_id").asText()))
        .findFirst()
        .orElseThrow();
  }

  private static String text(JsonNode toolResult) {
    final var content = toolResult.path("content");
    if (content.isTextual()) {
      return content.asText();
    }
    return StreamSupport.stream(content.spliterator(), false)
        .map(block -> block.path("text").asText())
        .reduce("", String::concat);
  }
}
