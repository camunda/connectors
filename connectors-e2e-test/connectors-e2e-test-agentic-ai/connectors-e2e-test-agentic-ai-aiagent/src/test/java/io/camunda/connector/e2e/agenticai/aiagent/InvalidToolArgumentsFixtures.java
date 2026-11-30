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

import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.TAG_TOOL;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.e2e.ElementTemplate;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.ToolCall;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.Turn;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsRecordedConversation.RecordedChatRequest;
import java.util.function.Function;

/**
 * Building blocks shared by the e2e tests of both agent flavors for a tool call whose arguments are
 * not valid JSON.
 */
public final class InvalidToolArgumentsFixtures {

  public static final String INVALID_CALL_ID = "call_tag_invalid";
  public static final String INVALID_CALL_TEXT =
      "I will tag the items, but my arguments break off.";

  /**
   * Fails the job into an incident on the first attempt. Without it, a retry would read the next
   * scripted model turn and hide the failure.
   */
  public static final Function<ElementTemplate, ElementTemplate> FAIL_FAST =
      template -> template.property("retryCount", "1").property("retryBackoff", "PT1S");

  private InvalidToolArgumentsFixtures() {}

  /** A call of {@code Tag_Items} with arguments that are not valid JSON. */
  public static Turn invalidTagCallTurn(String invalidArguments) {
    return Turn.toolCalls(
        INVALID_CALL_TEXT, 10, 20, ToolCall.of(INVALID_CALL_ID, TAG_TOOL, invalidArguments));
  }

  /**
   * Asserts that the request replays the invalid call with its raw arguments, followed by its
   * rejection as the result of the call. The full rejection text is an assumption until a real
   * model reads it, so only its stable parts are asserted.
   */
  public static void assertInvalidJsonRejection(
      RecordedChatRequest request, String invalidArguments) {
    final var call = request.messages().get(2);
    assertThat(call.toolCalls()).hasSize(1);
    assertThat(call.toolCalls().getFirst().id()).isEqualTo(INVALID_CALL_ID);
    assertThat(call.toolCalls().getFirst().argumentsJson())
        .as("replayed arguments of the call %s", INVALID_CALL_ID)
        .isEqualTo(invalidArguments);

    final var rejection = request.messages().get(3);
    assertThat(rejection.role()).isEqualTo("tool");
    assertThat(rejection.toolCallId()).isEqualTo(INVALID_CALL_ID);
    assertThat(rejection.textContent())
        .as("result of the call %s", INVALID_CALL_ID)
        .contains("not valid JSON")
        .contains(invalidArguments)
        .contains("did not run");
  }
}
