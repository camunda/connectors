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

import static io.camunda.connector.e2e.agenticai.aiagent.InvalidToolArgumentsFixtures.FAIL_FAST;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.BROKEN_SCHEMA_TOOL;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.CORRECTED_CALL_ID;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.CORRECTED_CALL_TEXT;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.TAG_TOOL;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.TAG_TOOL_RESULT;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.USER_PROMPT;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.correctedTagCallTurn;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.finalTurn;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.withBrokenSchemaTool;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.withTagTool;
import static io.camunda.connector.e2e.agenticai.aiagent.fixtures.AgentTestFixtures.AI_AGENT_ELEMENT_ID;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.ToolCall;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.Turn;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsRecordedConversation;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.process.test.api.CamundaAssert;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A tool whose input schema does not compile does not stop the agent: the tool is left out of the
 * model request, a call of it is rejected, and the agent keeps working with its other tools. The
 * process is the default one with the usable {@code Tag_Items} tool and the {@code Check_Code}
 * tool, whose schema does not compile.
 */
@SlowTest
public class AgentSubProcessBrokenToolSchemaTests extends BaseAgentSubProcessTest {

  private static final String BROKEN_CALL_ID = "call_check_code";
  private static final String BROKEN_CALL_TEXT = "I will check the code.";

  /** A sentence that tells the model not to call or use the tool again. */
  private static final Pattern DO_NOT_RETRY =
      Pattern.compile("(?i)\\b(do not|don't|never)\\b[^.]*\\b(call|use)\\b[^.]*\\bagain\\b");

  @Override
  protected BpmnModelInstance customizeModel(BpmnModelInstance model) {
    withTagTool(model, AI_AGENT_ELEMENT_ID);
    return withBrokenSchemaTool(model, AI_AGENT_ELEMENT_ID);
  }

  @BeforeEach
  void setUp() {
    enqueueUserFeedback(userSatisfiedFeedback());
  }

  /**
   * The model request offers the usable tool and leaves out the broken one. The model calls the
   * usable tool and then answers, and the process completes without an incident.
   */
  @Test
  void leavesTheBrokenToolOutOfTheRequestAndRunsTheUsableTool() throws Exception {
    OpenAiCompletionsChatModelStubs.stubConversation(correctedTagCallTurn(), finalTurn());

    final var zeebeTest =
        awaitProcessCompletion(createProcessInstance(FAIL_FAST, Map.of("userPrompt", USER_PROMPT)));

    final var recorded = OpenAiCompletionsRecordedConversation.recorded();
    assertThat(recorded.modelCallCount()).isEqualTo(2);
    assertThat(recorded.requests())
        .allSatisfy(request ->
            assertThat(request.toolNames()).contains(TAG_TOOL).doesNotContain(BROKEN_SCHEMA_TOOL));

    assertConversationMessages(
        recorded.lastRequest(),
        ExpectedMessage.system(expectedSystemPrompt()),
        ExpectedMessage.user(USER_PROMPT),
        ExpectedMessage.assistantWithToolCalls(CORRECTED_CALL_TEXT, TAG_TOOL),
        ExpectedMessage.toolCallResult(CORRECTED_CALL_ID, TAG_TOOL_RESULT));

    CamundaAssert.assertThat(zeebeTest.getProcessInstanceEvent())
        .hasNoActiveIncidents()
        .hasCompletedElement(TAG_TOOL, 1)
        .hasNotActivatedElements(BROKEN_SCHEMA_TOOL);
    assertThat(userFeedbackJobWorkerCounter.get()).isEqualTo(1);
  }

  /**
   * A call of the broken tool is rejected with a result that tells the model not to call it again.
   * The broken tool element is not activated, and the agent keeps working with the usable tool.
   */
  @Test
  void rejectsACallOfTheBrokenToolAndKeepsWorkingWithTheUsableTool() throws Exception {
    OpenAiCompletionsChatModelStubs.stubConversation(
        Turn.toolCalls(
            BROKEN_CALL_TEXT,
            10,
            20,
            ToolCall.of(BROKEN_CALL_ID, BROKEN_SCHEMA_TOOL, "{\"code\": \"abc\"}")),
        correctedTagCallTurn(),
        finalTurn());

    final var zeebeTest =
        awaitProcessCompletion(createProcessInstance(FAIL_FAST, Map.of("userPrompt", USER_PROMPT)));

    final var recorded = OpenAiCompletionsRecordedConversation.recorded();
    assertThat(recorded.modelCallCount()).isEqualTo(3);
    assertThat(recorded.requests())
        .allSatisfy(request ->
            assertThat(request.toolNames()).contains(TAG_TOOL).doesNotContain(BROKEN_SCHEMA_TOOL));

    final var rejection = recorded.lastRequest().messages().get(3);
    assertThat(rejection.role()).isEqualTo("tool");
    assertThat(rejection.toolCallId()).isEqualTo(BROKEN_CALL_ID);
    assertThat(rejection.textContent())
        .as("result of the call %s", BROKEN_CALL_ID)
        .contains("'%s'".formatted(BROKEN_SCHEMA_TOOL))
        .containsPattern(DO_NOT_RETRY)
        .doesNotContain("match its schema")
        .doesNotContain("does not exist");

    assertConversationMessages(
        recorded.lastRequest(),
        ExpectedMessage.system(expectedSystemPrompt()),
        ExpectedMessage.user(USER_PROMPT),
        ExpectedMessage.assistantWithToolCalls(BROKEN_CALL_TEXT, BROKEN_SCHEMA_TOOL),
        ExpectedMessage.toolCallResult(BROKEN_CALL_ID, null),
        ExpectedMessage.assistantWithToolCalls(CORRECTED_CALL_TEXT, TAG_TOOL),
        ExpectedMessage.toolCallResult(CORRECTED_CALL_ID, TAG_TOOL_RESULT));

    CamundaAssert.assertThat(zeebeTest.getProcessInstanceEvent())
        .hasNoActiveIncidents()
        .hasCompletedElement(TAG_TOOL, 1)
        .hasNotActivatedElements(BROKEN_SCHEMA_TOOL);
    assertThat(userFeedbackJobWorkerCounter.get()).isEqualTo(1);
  }
}
