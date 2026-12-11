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

/**
 * Building blocks of the invalid tool arguments e2e tests of both agent flavors: the call whose
 * arguments break off, followed by the corrected call and the final answer of {@link
 * ToolArgumentValidationFixtures}, which also adds the {@code Tag_Items} tool to the process.
 */
public final class InvalidToolArgumentsFixtures {

  public static final String INVALID_ARGUMENTS = "{\"tags\": [\"a\"";
  public static final String INVALID_CALL_ID = "call_tag_invalid";
  public static final String INVALID_CALL_TEXT =
      "I will tag the items, but my arguments break off.";

  private InvalidToolArgumentsFixtures() {}

  /** Scripts the model: the call with the broken arguments, the corrected call, the final text. */
  public static void stubInvalidThenCorrectedConversation() {
    OpenAiCompletionsChatModelStubs.stubConversation(
        Turn.toolCalls(
            INVALID_CALL_TEXT,
            10,
            20,
            ToolCall.of(
                INVALID_CALL_ID, ToolArgumentValidationFixtures.TAG_TOOL, INVALID_ARGUMENTS)),
        ToolArgumentValidationFixtures.correctedTagCallTurn(),
        ToolArgumentValidationFixtures.finalTurn());
  }
}
