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

import static io.camunda.connector.e2e.agenticai.aiagent.InvalidToolArgumentsFixtures.INVALID_ARGUMENTS;
import static io.camunda.connector.e2e.agenticai.aiagent.InvalidToolArgumentsFixtures.INVALID_CALL_ID;
import static io.camunda.connector.e2e.agenticai.aiagent.InvalidToolArgumentsFixtures.INVALID_CALL_TEXT;
import static io.camunda.connector.e2e.agenticai.aiagent.InvalidToolArgumentsFixtures.stubInvalidThenCorrectedConversation;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.CORRECTED_CALL_ID;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.CORRECTED_CALL_TEXT;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.TAG_TOOL;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.TAG_TOOL_RESULT;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.USER_PROMPT;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.withTagTool;
import static io.camunda.connector.e2e.agenticai.aiagent.fixtures.AgentTestFixtures.AI_AGENT_ELEMENT_ID;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsRecordedConversation;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.process.test.api.CamundaAssert;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A tool call whose arguments are not a JSON object is rejected before the tool element is
 * activated. The process is the default one with the {@code Tag_Items} tool added.
 */
@SlowTest
public class AgentSubProcessInvalidToolArgumentsTests extends BaseAgentSubProcessTest {

  @Override
  protected BpmnModelInstance customizeModel(BpmnModelInstance model) {
    return withTagTool(model, AI_AGENT_ELEMENT_ID);
  }

  /**
   * The model reads the rejection as the result of the call, the tool element is not activated for
   * it, and the request replays the call with empty arguments. The corrected call activates the
   * tool element once. One retry at most, so a failed job becomes an incident instead of reading
   * the next scripted model turn.
   */
  @Test
  void rejectsArgumentsThatAreNotValidJsonAndActivatesTheCorrectedCallOnce() throws Exception {
    stubInvalidThenCorrectedConversation();
    enqueueUserFeedback(userSatisfiedFeedback());

    final var zeebeTest =
        awaitProcessCompletion(
            createProcessInstance(
                template -> template.property("retryCount", "1").property("retryBackoff", "PT1S"),
                Map.of("userPrompt", USER_PROMPT)));

    CamundaAssert.assertThat(zeebeTest.getProcessInstanceEvent())
        .hasNoActiveIncidents()
        .hasCompletedElement(TAG_TOOL, 1);

    final var recorded = OpenAiCompletionsRecordedConversation.recorded();
    assertThat(recorded.modelCallCount()).isEqualTo(3);
    final var lastRequest = recorded.lastRequest();
    assertConversationMessages(
        lastRequest,
        ExpectedMessage.system(expectedSystemPrompt()),
        ExpectedMessage.user(USER_PROMPT),
        ExpectedMessage.assistantWithToolCalls(INVALID_CALL_TEXT, TAG_TOOL),
        ExpectedMessage.toolCallResult(INVALID_CALL_ID, null),
        ExpectedMessage.assistantWithToolCalls(CORRECTED_CALL_TEXT, TAG_TOOL),
        ExpectedMessage.toolCallResult(CORRECTED_CALL_ID, TAG_TOOL_RESULT));

    final var invalidCall = lastRequest.messages().get(2).toolCalls().getFirst();
    assertThat(invalidCall.id()).isEqualTo(INVALID_CALL_ID);
    assertThat(invalidCall.argumentsJson()).isEqualTo("{}");
    assertThat(lastRequest.messages().get(3).textContent())
        .startsWith(
            "The arguments of this call were not a JSON object and were discarded. The tool did not"
                + " run. You sent: "
                + INVALID_ARGUMENTS
                + " (parser: ")
        .endsWith("). Call the tool again with the complete JSON object of its arguments.");
    assertThat(userFeedbackJobWorkerCounter.get()).isEqualTo(1);
  }
}
