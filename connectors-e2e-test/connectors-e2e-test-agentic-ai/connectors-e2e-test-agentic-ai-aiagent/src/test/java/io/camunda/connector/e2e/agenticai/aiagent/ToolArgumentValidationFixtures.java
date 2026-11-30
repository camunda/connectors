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
package io.camunda.connector.e2e.agenticai.aiagent;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.ToolCall;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.Turn;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsRecordedConversation.RecordedMessage;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import io.camunda.zeebe.model.bpmn.instance.AdHocSubProcess;
import io.camunda.zeebe.model.bpmn.instance.ScriptTask;

/**
 * Building blocks shared by the tool argument validation e2e tests of both agent flavors: the tools
 * that are added to the process, the scripted model turns and the assertion on a rejection.
 */
public final class ToolArgumentValidationFixtures {

  public static final String TAG_TOOL = "Tag_Items";
  public static final String TAG_TOOL_RESULT = "Tagged the items.";
  public static final String BROKEN_SCHEMA_TOOL = "Check_Code";
  public static final String USER_PROMPT = "Tag the items with a and b.";
  public static final String WRONG_CALL_TEXT = "I will tag the items.";
  public static final String CORRECTED_CALL_TEXT = "I will tag the items with a list of tags.";
  public static final String WRONG_CALL_ID = "call_tag_wrong";
  public static final String CORRECTED_CALL_ID = "call_tag_corrected";
  public static final String FINAL_TEXT = "I tagged the items.";

  private ToolArgumentValidationFixtures() {}

  /**
   * Adds the {@code Tag_Items} tool to the ad-hoc sub-process. It takes the required array {@code
   * tags} and the optional string {@code note}. Its result does not depend on the arguments.
   */
  public static BpmnModelInstance withTagTool(BpmnModelInstance model, String adHocSubProcessId) {
    final var tool = model.newInstance(ScriptTask.class, TAG_TOOL);
    tool.setName("Tag items");
    tool.builder()
        .zeebeInput(
            "=fromAi(toolCall.tags, \"The tags to add\", \"array\", {items: {type: \"string\"}})",
            "tags")
        .zeebeInput(
            "=fromAi(value: toolCall.note, description: \"An optional note\", type: \"string\","
                + " options: {required: false})",
            "note")
        .zeebeExpression("=\"%s\"".formatted(TAG_TOOL_RESULT))
        .zeebeResultVariable("toolCallResult")
        .documentation("Adds tags to the items");
    return addTo(model, adHocSubProcessId, tool);
  }

  /**
   * Adds the {@code Check_Code} tool to the ad-hoc sub-process. The {@code pattern} of its {@code
   * code} parameter is not a valid regular expression, so its input schema does not compile.
   */
  public static BpmnModelInstance withBrokenSchemaTool(
      BpmnModelInstance model, String adHocSubProcessId) {
    final var tool = model.newInstance(ScriptTask.class, BROKEN_SCHEMA_TOOL);
    tool.setName("Check code");
    tool.builder()
        .zeebeInput(
            "=fromAi(toolCall.code, \"The code to check\", \"string\", {pattern: \"([\"})", "code")
        .zeebeExpression("=\"checked\"")
        .zeebeResultVariable("toolCallResult")
        .documentation("Checks a code");
    return addTo(model, adHocSubProcessId, tool);
  }

  /** A call of {@code Tag_Items} with a string for the array {@code tags}. */
  public static Turn wrongTagCallTurn() {
    return Turn.toolCalls(
        WRONG_CALL_TEXT, 10, 20, ToolCall.of(WRONG_CALL_ID, TAG_TOOL, "{\"tags\": \"a, b\"}"));
  }

  /** The corrected call of {@code Tag_Items}, with an array for {@code tags}. */
  public static Turn correctedTagCallTurn() {
    return Turn.toolCalls(
        CORRECTED_CALL_TEXT,
        10,
        20,
        ToolCall.of(CORRECTED_CALL_ID, TAG_TOOL, "{\"tags\": [\"a\", \"b\"]}"));
  }

  public static Turn finalTurn() {
    return Turn.text(FINAL_TEXT, 10, 20);
  }

  /**
   * Asserts that the message is the rejection of a call because of its arguments. The full text is
   * an assumption until a real model reads it, so only its stable parts are asserted: the tool, the
   * path of the argument and the expected type.
   */
  public static void assertSchemaRejection(
      RecordedMessage message, String toolCallId, String toolName, String path, String type) {
    assertThat(message.role()).isEqualTo("tool");
    assertThat(message.toolCallId()).isEqualTo(toolCallId);
    assertThat(message.textContent())
        .as("result of the call %s", toolCallId)
        .contains("'%s'".formatted(toolName))
        .contains(path)
        .contains(type);
  }

  private static BpmnModelInstance addTo(
      BpmnModelInstance model, String adHocSubProcessId, ScriptTask tool) {
    final AdHocSubProcess adHocSubProcess = model.getModelElementById(adHocSubProcessId);
    adHocSubProcess.addChildElement(tool);
    return model;
  }
}
