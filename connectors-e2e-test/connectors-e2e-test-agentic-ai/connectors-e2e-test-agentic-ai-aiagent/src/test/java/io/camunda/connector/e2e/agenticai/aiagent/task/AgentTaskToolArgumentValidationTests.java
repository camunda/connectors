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
package io.camunda.connector.e2e.agenticai.aiagent.task;

import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.CORRECTED_CALL_ID;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.CORRECTED_CALL_TEXT;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.TAG_TOOL;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.TAG_TOOL_RESULT;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.USER_PROMPT;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.WRONG_CALL_ID;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.WRONG_CALL_TEXT;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.assertSchemaRejection;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.correctedTagCallTurn;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.finalTurn;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.withTagTool;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.wrongTagCallTurn;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsRecordedConversation;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.process.test.api.CamundaAssert;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The agent checks the arguments of each tool call against the input schema of the tool before it
 * hands the call to the ad-hoc sub-process. The process is the default one with the {@code
 * Tag_Items} tool added.
 */
@SlowTest
public class AgentTaskToolArgumentValidationTests extends BaseAgentTaskTest {

  private static final String AD_HOC_SUB_PROCESS_ID = "Agent_Tools";

  @Override
  protected BpmnModelInstance customizeModel(BpmnModelInstance model) {
    return withTagTool(model, AD_HOC_SUB_PROCESS_ID);
  }

  /**
   * A string for an array parameter is rejected: the model reads the rejection as the result of the
   * call, and the tool element is not activated. The corrected call activates it once.
   */
  @Test
  void rejectsAStringForAnArrayParameterAndActivatesTheCorrectedCallOnce() throws Exception {
    OpenAiCompletionsChatModelStubs.stubConversation(
        wrongTagCallTurn(), correctedTagCallTurn(), finalTurn());
    enqueueUserFeedback(userSatisfiedFeedback());

    final var zeebeTest =
        awaitProcessCompletion(createProcessInstance(Map.of("userPrompt", USER_PROMPT)));

    final var recorded = OpenAiCompletionsRecordedConversation.recorded();
    final var messages = recorded.lastRequest().messages();
    assertSchemaRejection(messages.get(3), WRONG_CALL_ID, TAG_TOOL, "tags", "array");

    CamundaAssert.assertThat(zeebeTest.getProcessInstanceEvent())
        .hasNoActiveIncidents()
        .hasCompletedElement(TAG_TOOL, 1);

    assertThat(recorded.modelCallCount()).isEqualTo(3);
    assertConversationMessages(
        recorded.lastRequest(),
        ExpectedMessage.system(expectedSystemPrompt()),
        ExpectedMessage.user(USER_PROMPT),
        ExpectedMessage.assistantWithToolCalls(WRONG_CALL_TEXT, TAG_TOOL),
        ExpectedMessage.toolCallResult(WRONG_CALL_ID, null),
        ExpectedMessage.assistantWithToolCalls(CORRECTED_CALL_TEXT, TAG_TOOL),
        ExpectedMessage.toolCallResult(CORRECTED_CALL_ID, TAG_TOOL_RESULT));
    assertThat(userFeedbackJobWorkerCounter.get()).isEqualTo(1);
  }
}
