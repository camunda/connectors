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

import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.ToolCall;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.Turn;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import io.camunda.zeebe.model.bpmn.instance.AdHocSubProcess;
import io.camunda.zeebe.model.bpmn.instance.ScriptTask;

/**
 * Building blocks shared by the invalid tool arguments e2e tests of both agent flavors: the {@code
 * Tag_Items} tool that is added to the process and the scripted model turns, a call whose arguments
 * break off, the corrected call and the final answer.
 */
public final class InvalidToolArgumentsFixtures {

  public static final String TAG_TOOL = "Tag_Items";
  public static final String TAG_TOOL_RESULT = "Tagged the items.";
  public static final String USER_PROMPT = "Tag the items with a and b.";
  public static final String INVALID_ARGUMENTS = "{\"tags\": [\"a\"";
  public static final String INVALID_CALL_ID = "call_tag_invalid";
  public static final String INVALID_CALL_TEXT =
      "I will tag the items, but my arguments break off.";
  public static final String CORRECTED_CALL_ID = "call_tag_corrected";
  public static final String CORRECTED_CALL_TEXT = "I will tag the items with a list of tags.";
  public static final String FINAL_TEXT = "I tagged the items.";

  private InvalidToolArgumentsFixtures() {}

  /**
   * Adds the {@code Tag_Items} tool to the ad-hoc sub-process. The tool takes the array parameter
   * {@code tags} and answers with {@link #TAG_TOOL_RESULT}.
   */
  public static BpmnModelInstance withTagTool(BpmnModelInstance model, String adHocSubProcessId) {
    final var tool = model.newInstance(ScriptTask.class, TAG_TOOL);
    tool.setName("Tag items");
    tool.builder()
        .zeebeInput(
            "=fromAi(toolCall.tags, \"The tags to add\", \"array\", {items: {type: \"string\"}})",
            "tags")
        .zeebeExpression("=\"%s\"".formatted(TAG_TOOL_RESULT))
        .zeebeResultVariable("toolCallResult")
        .documentation("Adds tags to the items");
    final AdHocSubProcess adHocSubProcess = model.getModelElementById(adHocSubProcessId);
    adHocSubProcess.addChildElement(tool);
    return model;
  }

  /** Scripts the model: the call with the broken arguments, the corrected call, the final text. */
  public static void stubInvalidThenCorrectedConversation() {
    OpenAiCompletionsChatModelStubs.stubConversation(
        Turn.toolCalls(
            INVALID_CALL_TEXT, 10, 20, ToolCall.of(INVALID_CALL_ID, TAG_TOOL, INVALID_ARGUMENTS)),
        Turn.toolCalls(
            CORRECTED_CALL_TEXT,
            10,
            20,
            ToolCall.of(CORRECTED_CALL_ID, TAG_TOOL, "{\"tags\": [\"a\", \"b\"]}")),
        Turn.text(FINAL_TEXT, 10, 20));
  }
}
