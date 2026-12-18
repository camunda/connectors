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

import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowAssertions.assertNoDocumentInternalsInLlmRequests;
import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures.COMPLEX_TOOL;
import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures.COMPLEX_TOOL_ARGUMENTS;
import static io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures.COMPLEX_TOOL_CALL_ID;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolCallResultDocumentAssertions.assertDocumentContentBlockJson;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolCallResultDocumentAssertions.parseDocumentHandle;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.e2e.ZeebeTest;
import io.camunda.connector.e2e.agenticai.CamundaDocumentTestConfiguration;
import io.camunda.connector.e2e.agenticai.aiagent.fixtures.DocumentSetup;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.ToolCall;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.Turn;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsRecordedConversation;
import io.camunda.connector.e2e.agenticai.assertj.AgentSubProcessResponseAssert;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.process.test.api.CamundaAssert;
import io.camunda.process.test.api.CamundaProcessTestContext;
import io.camunda.process.test.api.assertions.JobSelectors;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;

/**
 * An agent instance continues when the content of a document that it sent to the model is no longer
 * in the document store. The documents live in the document store of the cluster, so that deleting
 * a document answers 404 for its content as it does for an expired document.
 */
@SlowTest
@ActiveProfiles(CamundaDocumentTestConfiguration.CLUSTER_DOCUMENT_STORE_PROFILE)
public class AgentSubProcessUnavailableDocumentsTests extends BaseAgentSubProcessTest {

  private static final String UNAVAILABLE_SENTENCE =
      "The content of this document is no longer available.";

  @Autowired private CamundaProcessTestContext processTestContext;

  /**
   * The user prompt document goes to the model with its content in the first call. It is deleted
   * from the store while the process tool runs, and the call after it sends the handle with the
   * sentence that the content is no longer available. The job completes and no incident is raised.
   */
  @Test
  void continuesWhenThePromptDocumentIsDeletedFromTheStoreBetweenTwoModelCalls() throws Exception {
    final var filename = "test.txt";
    final var initialUserPrompt = "Summarize the following document";
    final var responseText = "I can no longer read the document, but here is what I remember.";

    OpenAiCompletionsChatModelStubs.stubConversation(
        Turn.toolCalls(
            "I will run the complex tool.",
            10,
            20,
            ToolCall.of(COMPLEX_TOOL_CALL_ID, COMPLEX_TOOL, COMPLEX_TOOL_ARGUMENTS)),
        Turn.text(responseText, 10, 20));
    enqueueUserFeedback(userSatisfiedFeedback());

    final var zeebeTest =
        createProcessInstance(
            DocumentSetup.USER_PROMPT_CONTENT,
            Map.of(
                "userPrompt",
                initialUserPrompt,
                "downloadUrls",
                List.of(wireMock.getHttpBaseUrl() + "/" + filename)));
    final var processInstance = zeebeTest.getProcessInstanceEvent();

    // the process tool has no job worker: the agent waits for it after the first model call
    CamundaAssert.assertThat(processInstance).hasActiveElements(COMPLEX_TOOL);
    final var firstRequest = OpenAiCompletionsRecordedConversation.recorded().requests().get(0);
    final var promptParts = firstRequest.messages().get(1).contentParts();
    assertThat(promptParts).as("prompt text + handle + content").hasSize(3);
    final var handlePart = promptParts.get(1);
    assertThat(handlePart.path("type").asText()).isEqualTo("text");
    // the store of the cluster knows the size, unlike the in-memory store
    assertThat(parseDocumentHandle(handlePart.path("text").asText()).id().value())
        .matches("doc_[0-9a-f]{12}");
    assertDocumentContentBlockJson(promptParts.get(2), filename);

    deleteDownloadedDocument(zeebeTest);
    processTestContext.completeJob(
        JobSelectors.byElementId(COMPLEX_TOOL)
            .and(JobSelectors.byProcessInstanceKey(processInstance.getProcessInstanceKey())),
        Map.of("toolCallResult", "complex tool done"));
    awaitProcessCompletion(zeebeTest);

    final var recorded = OpenAiCompletionsRecordedConversation.recorded();
    assertThat(recorded.modelCallCount()).isEqualTo(2);
    final var secondMessages = recorded.requests().get(1).messages();
    assertThat(secondMessages)
        .extracting(m -> m.role())
        .containsExactly("system", "user", "assistant", "tool");
    final var parts = secondMessages.get(1).contentParts();
    assertThat(parts).as("prompt text + handle + sentence").hasSize(3);
    assertThat(parts.get(0)).isEqualTo(promptParts.get(0));
    assertThat(parts.get(1)).isEqualTo(handlePart);
    assertThat(parts.get(2).path("type").asText()).isEqualTo("text");
    assertThat(parts.get(2).path("text").asText()).isEqualTo(UNAVAILABLE_SENTENCE);
    assertNoDocumentInternalsInLlmRequests(recorded.providerNeutralRequests());

    assertAgentResponse(
        zeebeTest,
        agentResponse -> {
          AgentSubProcessResponseAssert.assertThat(agentResponse)
              .isReady()
              .hasResponseText(responseText);
          final var documents = objectMapper.valueToTree(agentResponse.context().documents());
          assertThat(documents).hasSize(1);
          assertThat(documents.get(0).path("unavailable").asBoolean())
              .as("the persisted agent document is marked")
              .isTrue();
        });
    assertThat(
            camundaClient
                .newIncidentSearchRequest()
                .filter(
                    filter -> filter.processInstanceKey(processInstance.getProcessInstanceKey()))
                .send()
                .join()
                .items())
        .isEmpty();
  }

  /** Deletes the document that the process downloaded from the store that holds it. */
  private void deleteDownloadedDocument(ZeebeTest zeebeTest) {
    final var reference = new AtomicReference<Map<?, ?>>();
    CamundaAssert.assertThat(zeebeTest.getProcessInstanceEvent())
        .hasVariableSatisfies(
            "downloadedFiles",
            List.class,
            files -> {
              assertThat(files).hasSize(1);
              reference.set((Map<?, ?>) files.get(0));
            });
    camundaClient
        .newDeleteDocumentCommand(String.valueOf(reference.get().get("documentId")))
        .storeId(String.valueOf(reference.get().get("storeId")))
        .send()
        .join();
  }
}
