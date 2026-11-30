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

import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures.DOWNLOADED_FILE;
import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures.UPLOAD_CALL_ID;
import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures.UPLOAD_TOOL;
import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures.assertUploaded;
import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures.downloadTurn;
import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures.handle;
import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures.servedFile;
import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures.stubUploadEndpoint;
import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures.uploadUrl;
import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures.withUploadTool;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.BROKEN_SCHEMA_TOOL;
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
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.withBrokenSchemaTool;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.withTagTool;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.wrongTagCallTurn;
import static io.camunda.connector.e2e.agenticai.aiagent.fixtures.AgentTestFixtures.AI_AGENT_ELEMENT_ID;
import static io.camunda.connector.e2e.agenticai.aiagent.wiremock.DocumentIdPlaceholderTransformer.documentId;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.e2e.ElementTemplate;
import io.camunda.connector.e2e.agenticai.aiagent.fixtures.DocumentSetup;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.ToolCall;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.Turn;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsRecordedConversation;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.process.test.api.CamundaAssert;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;

/**
 * The agent checks the arguments of each tool call against the input schema of the tool before it
 * activates the tool element. The process is the default one with the {@code Tag_Items} and the
 * {@code Upload_A_File} tools added.
 */
@SlowTest
public class AgentSubProcessToolArgumentValidationTests extends BaseAgentSubProcessTest {

  /** Fails the job into an incident on the first attempt. */
  private static final Function<ElementTemplate, ElementTemplate> FAIL_FAST =
      template -> template.property("retryCount", "1").property("retryBackoff", "PT1S");

  private boolean withBrokenSchemaTool;

  @Override
  protected BpmnModelInstance customizeModel(BpmnModelInstance model) {
    withTagTool(model, AI_AGENT_ELEMENT_ID);
    withUploadTool(model, AI_AGENT_ELEMENT_ID);
    return withBrokenSchemaTool ? withBrokenSchemaTool(model, AI_AGENT_ELEMENT_ID) : model;
  }

  @BeforeEach
  void setUp() {
    withBrokenSchemaTool = false;
    enqueueUserFeedback(userSatisfiedFeedback());
  }

  /**
   * A string for an array parameter is rejected: the model reads the rejection as the result of the
   * call, and the tool element is not activated. The corrected call activates it once.
   */
  @Test
  void rejectsAStringForAnArrayParameterAndActivatesTheCorrectedCallOnce() throws Exception {
    OpenAiCompletionsChatModelStubs.stubConversation(
        wrongTagCallTurn(), correctedTagCallTurn(), finalTurn());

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

  /** {@code null} for an optional parameter counts as absent: the call is not rejected. */
  @Test
  void acceptsNullForAnOptionalParameter() throws Exception {
    final var callText = "I will tag the items without a note.";
    OpenAiCompletionsChatModelStubs.stubConversation(
        Turn.toolCalls(
            callText,
            10,
            20,
            ToolCall.of(CORRECTED_CALL_ID, TAG_TOOL, "{\"tags\": [\"a\"], \"note\": null}")),
        finalTurn());

    final var zeebeTest =
        awaitProcessCompletion(createProcessInstance(Map.of("userPrompt", USER_PROMPT)));

    final var recorded = OpenAiCompletionsRecordedConversation.recorded();
    assertThat(recorded.modelCallCount()).isEqualTo(2);
    assertConversationMessages(
        recorded.lastRequest(),
        ExpectedMessage.system(expectedSystemPrompt()),
        ExpectedMessage.user(USER_PROMPT),
        ExpectedMessage.assistantWithToolCalls(callText, TAG_TOOL),
        ExpectedMessage.toolCallResult(CORRECTED_CALL_ID, TAG_TOOL_RESULT));
    CamundaAssert.assertThat(zeebeTest.getProcessInstanceEvent())
        .hasNoActiveIncidents()
        .hasCompletedElement(TAG_TOOL, 1);
  }

  /**
   * A document handle sent as a string that holds the JSON object of the handle passes the check,
   * and the tool receives the document.
   */
  @Test
  void acceptsADocumentHandleSentAsAJsonString() throws Exception {
    stubUploadEndpoint();
    final var handleAsString = objectMapper.writeValueAsString(handle(documentId(0)));
    OpenAiCompletionsChatModelStubs.stubConversation(
        downloadTurn(wireMock.getHttpBaseUrl()),
        Turn.toolCalls(
            "I will upload the document.",
            10,
            20,
            ToolCall.of(
                UPLOAD_CALL_ID, UPLOAD_TOOL, "{\"document\": %s}".formatted(handleAsString))),
        finalTurn());

    final var zeebeTest =
        awaitProcessCompletion(
            createProcessInstance(
                DocumentSetup.REFERENCES_ON,
                Map.of(
                    "userPrompt",
                    "Download the file and upload it.",
                    "uploadUrl",
                    uploadUrl(wireMock.getHttpBaseUrl()))));

    final var recorded = OpenAiCompletionsRecordedConversation.recorded();
    assertThat(recorded.modelCallCount()).isEqualTo(3);
    final var uploadResult = recorded.lastRequest().messages().getLast();
    assertThat(uploadResult.toolCallId()).isEqualTo(UPLOAD_CALL_ID);
    JSONAssert.assertEquals("{\"status\":200}", uploadResult.content(), JSONCompareMode.STRICT);
    assertUploaded(servedFile(DOWNLOADED_FILE));
    CamundaAssert.assertThat(zeebeTest.getProcessInstanceEvent())
        .hasNoActiveIncidents()
        .hasCompletedElement(UPLOAD_TOOL, 1);
  }

  /**
   * A tool whose input schema does not compile fails the job with {@code
   * TOOL_INPUT_SCHEMA_INVALID}, which names the tool, before the model is called.
   */
  @Test
  void failsTheJobBeforeTheModelCallWhenTheInputSchemaOfAToolDoesNotCompile() throws Exception {
    withBrokenSchemaTool = true;
    OpenAiCompletionsChatModelStubs.stubConversation(finalTurn());

    final var zeebeTest =
        awaitActiveIncidents(createProcessInstance(FAIL_FAST, Map.of("userPrompt", USER_PROMPT)));

    assertIncident(
        zeebeTest,
        incident -> {
          assertThat(incident.getElementId()).isEqualTo(AI_AGENT_ELEMENT_ID);
          assertThat(incident.getErrorMessage())
              .contains("TOOL_INPUT_SCHEMA_INVALID")
              .contains(BROKEN_SCHEMA_TOOL);
        });
    assertThat(OpenAiCompletionsRecordedConversation.recorded().modelCallCount()).isZero();
  }
}
