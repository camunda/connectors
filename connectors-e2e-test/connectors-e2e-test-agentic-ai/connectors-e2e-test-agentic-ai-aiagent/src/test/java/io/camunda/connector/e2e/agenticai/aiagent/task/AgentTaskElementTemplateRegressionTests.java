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

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.agenticai.aiagent.model.AgentFeatures;
import io.camunda.connector.agenticai.aiagent.model.AgentMetrics;
import io.camunda.connector.e2e.BpmnFile;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.ToolCall;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.Turn;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsRecordedConversation;
import io.camunda.connector.e2e.agenticai.assertj.AgentResponseAssert;
import io.camunda.connector.test.utils.annotation.SlowTest;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Verifies that AI Agent processes modeled against older element templates, or migrated from them,
 * work against the current connector code.
 *
 * <p>The BPMN fixtures under {@code src/test/resources/regression/} are recordings of previously
 * deployed processes or browser-engine migrations of those recordings. They must be deployed
 * <strong>exactly as recorded or migrated</strong> — do not reapply the current element template or
 * hand-edit their input mappings to match today's defaults. The original fixtures must remain
 * unchanged; the browser migration tests check the migrated fixtures against their source. The
 * migrated Task fixture includes the documented manual correction for its literal prompt.
 *
 * <p>For that reason these tests deploy the fixture model directly instead of going through {@link
 * io.camunda.connector.e2e.agenticai.aiagent.BaseAgentTest#createProcessInstance(
 * org.springframework.core.io.Resource, java.util.Map)}, which would first reapply the current
 * element template — including the {@code elementTemplateProperties()} overrides that exist for the
 * behavioral tests. Those overrides describe how we configure an agent <em>today</em>; forcing them
 * onto a legacy recording overwrites the very values under test. Everything the process needs at
 * runtime therefore has to come from the fixture itself plus the process variables passed in below.
 */
@SlowTest
public class AgentTaskElementTemplateRegressionTests extends BaseAgentTaskTest {

  @ParameterizedTest
  @CsvSource({
    "ai-agent-task-migrated-v1-to-v2.bpmn, false",
    "ai-agent-task-8.11.0.bpmn, true",
    "ai-agent-task-8.10.0.bpmn, false",
    "ai-agent-task-8.9.0.bpmn, false",
    "ai-agent-task-8.8.0.bpmn, false"
  })
  void executesAgentWithToolCallingAndUserFeedback(String processFile, boolean tracksDocuments)
      throws Exception {
    final var initialUserPrompt = "Explore some of your tools!";
    final var firstAiMessage =
        "The user asked me to call some of my tools. I will call the superflux calculation and the task with a text input schema as they look interesting to me.";
    final var secondAiMessage =
        "I played with the tools and learned that the data comes from the follow-up task and that a superflux calculation of 5 and 3 results in 24.";
    final var followUpPrompt = "So what is a superflux calculation anyway?";
    final var finalAiMessage =
        "A very complex calculation only the superflux calculation tool can do.";

    OpenAiCompletionsChatModelStubs.stubConversation(
        Turn.toolCalls(
            firstAiMessage,
            10,
            20,
            ToolCall.of("aaa111", "SuperfluxProduct", "{\"a\": 5, \"b\": 3}"),
            ToolCall.of(
                "bbb222",
                "Search_The_Web",
                "{\"searchQuery\": \"Where does this data come from?\"}")),
        Turn.text(secondAiMessage, 100, 200),
        Turn.text(finalAiMessage, 11, 22));

    enqueueUserFeedback(userFollowUpFeedback(followUpPrompt), userSatisfiedFeedback());

    final var processResource = resourceLoader.getResource("classpath:regression/" + processFile);
    final var zeebeTest =
        awaitProcessCompletion(
            createProcessInstance(
                new BpmnFile(processResource.getFile()).getBpmnModelInstance(),
                Map.of(
                    "userPrompt",
                    initialUserPrompt,
                    "providerEndpoint",
                    wireMock.getHttpBaseUrl() + "/v1")));

    final var recorded = OpenAiCompletionsRecordedConversation.recorded();
    assertThat(recorded.modelCallCount()).isEqualTo(3);

    assertConversationMessages(
        recorded.lastRequest(),
        ExpectedMessage.system(SYSTEM_PROMPT),
        ExpectedMessage.user(initialUserPrompt),
        ExpectedMessage.assistantWithToolCalls(
            firstAiMessage, "SuperfluxProduct", "Search_The_Web"),
        ExpectedMessage.toolCallResult("aaa111", "24"),
        ExpectedMessage.toolCallResult(
            "bbb222", "No results for 'Where does this data come from?'"),
        ExpectedMessage.assistant(secondAiMessage),
        ExpectedMessage.user(followUpPrompt));

    assertAgentResponse(
        zeebeTest,
        agentResponse -> {
          AgentResponseAssert.assertThat(agentResponse)
              .isReady()
              .hasNoToolCalls()
              .hasMetrics(new AgentMetrics(3, new AgentMetrics.TokenUsage(121, 242), 2))
              .hasResponseText(finalAiMessage)
              .hasNoResponseMessage()
              .hasNoResponseJson();
          assertThat(agentResponse.context().supports(AgentFeatures.DOCUMENTS))
              .isEqualTo(tracksDocuments);
        });

    assertThat(userFeedbackJobWorkerCounter.get()).isEqualTo(2);
  }
}
