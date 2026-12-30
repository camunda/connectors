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

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolCallResultDocumentAssertions.EXTRACTED_DOCUMENTS_PREAMBLE;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolCallResultDocumentAssertions.assertDocumentContentBlockJson;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolCallResultDocumentAssertions.firstDocumentReference;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.github.tomakehurst.wiremock.client.WireMock;
import io.camunda.connector.agenticai.aiagent.document.DocumentReferenceXmlTag.CamundaDocumentReferenceXmlTag;
import io.camunda.connector.agenticai.aiagent.model.AgentFeatures;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.document.DocumentReference.CamundaDocumentReference;
import io.camunda.connector.e2e.agenticai.TestUtil;
import io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures;
import io.camunda.connector.e2e.agenticai.aiagent.common.AgentA2aIntegrationTestSupport;
import io.camunda.connector.e2e.agenticai.aiagent.fixtures.DocumentSetup;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.ToolCall;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.Turn;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsRecordedConversation;
import io.camunda.connector.e2e.agenticai.assertj.AgentSubProcessResponseAssert;
import io.camunda.connector.e2e.inbound.InboundConnectorTestConfiguration;
import io.camunda.connector.e2e.inbound.InboundConnectorTestConfiguration.InboundConnectorTestHelper;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.Resource;
import org.springframework.test.context.TestPropertySource;

/**
 * An AI Agent Sub-process with document references off sends a Camunda document in a data part of
 * an A2A response to the model as a tag followed by the content.
 */
@SlowTest
@TestPropertySource(
    properties = {
      "camunda.connector.polling.enabled=true",
      "camunda.connector.webhook.enabled=true",
      "camunda.connector.polling.interval=500"
    })
@Import(InboundConnectorTestConfiguration.class)
public class AgentSubProcessA2aDocumentReferencesOffTests extends BaseAgentSubProcessTest {

  private static final String WEBHOOK_ELEMENT_ID = "Wait_For_Completion_Webhook";
  private static final String TRAVEL_AGENT_TOOL = "A2A_Travel_Agent";

  @Autowired private InboundConnectorTestHelper inboundConnectorTestHelper;
  @Autowired private DocumentFactory documentFactory;

  @Value("classpath:agentic-ai-ahsp-connectors-a2a.bpmn")
  protected Resource testProcessWithA2a;

  @Value(
      "file:../../../connectors/agentic-ai/aiagent-a2a-integration/src/main/resources/a2a/a2a-system-prompt.md")
  private Resource a2aSystemPromptResource;

  @LocalServerPort private int port;

  private AgentA2aIntegrationTestSupport testSupport;
  private String webhookUrl;
  private String webhookContext;

  @BeforeEach
  void setUp() {
    testSupport = new AgentA2aIntegrationTestSupport(a2aSystemPromptResource, objectMapper);
    testSupport.setUpWireMockStubs(wireMock, testFile -> testFileContent(testFile).get());
    webhookContext = "test-webhook-id-" + UUID.randomUUID();
    webhookUrl = "http://localhost:%s/inbound/%s".formatted(port, webhookContext);
    inboundConnectorTestHelper.setUpTest();
  }

  @Override
  protected BpmnModelInstance customizeModel(BpmnModelInstance model) {
    TestUtil.setWebhookContext(model, WEBHOOK_ELEMENT_ID, webhookContext);
    return model;
  }

  @Test
  void sendsACamundaDocumentInAnA2aDataPartAsATagFollowedByTheContent() throws Exception {
    final var finalText = "I read the document of the A2A response.";
    final var document =
        documentFactory.create(
            DocumentCreationRequest.from(DocumentFlowFixtures.servedFile("test.txt"))
                .contentType("text/plain")
                .fileName("test.txt")
                .build());
    stubTravelAgentResponseWithADataPart(document);

    OpenAiCompletionsChatModelStubs.stubConversation(
        Turn.toolCalls(
            "I will ask the travel agent.",
            10,
            20,
            ToolCall.of("a2a111", TRAVEL_AGENT_TOOL, "{\"text\":\"Send me the itinerary\"}")),
        Turn.text(finalText, 100, 200));
    enqueueUserFeedback(userSatisfiedFeedback());

    final var zeebeTest =
        awaitProcessCompletion(
            createProcessInstance(
                testProcessWithA2a,
                DocumentSetup.REFERENCES_OFF,
                Map.of(
                    "a2aServerUrl",
                    wireMock.getHttpBaseUrl(),
                    "webhookUrl",
                    webhookUrl,
                    "userPrompt",
                    "Ask the travel agent for the itinerary!")));

    final var recorded = OpenAiCompletionsRecordedConversation.recorded();
    assertThat(recorded.modelCallCount()).isEqualTo(2);
    final var messages = recorded.lastRequest().messages();
    assertThat(messages).hasSize(5);
    assertThat(messages.get(3).role()).isEqualTo("tool");
    assertThat(messages.get(3).toolCallId()).isEqualTo("a2a111");

    // tool result: the document stays its Camunda document reference
    final var reference = firstDocumentReference(messages.get(3).content(), "camunda");
    final var camundaReference = (CamundaDocumentReference) document.reference();
    assertThat(reference.path("documentId").asText()).isEqualTo(camundaReference.getDocumentId());

    // synthetic user message: preamble, the tag, the content
    final var parts = messages.get(4).contentParts();
    assertThat(messages.get(4).role()).isEqualTo("user");
    assertThat(parts).hasSize(3);
    assertThat(parts.get(0).path("text").asText()).isEqualTo(EXTRACTED_DOCUMENTS_PREAMBLE);
    assertThat(parts.get(1).path("text").asText())
        .isEqualTo(
            new CamundaDocumentReferenceXmlTag(
                    "a2a111",
                    TRAVEL_AGENT_TOOL,
                    camundaReference.getDocumentId(),
                    camundaReference.getStoreId(),
                    "text/plain",
                    "test.txt")
                .toXml());
    assertDocumentContentBlockJson(parts.get(2), "test.txt");

    assertAgentResponse(
        zeebeTest,
        agentResponse ->
            AgentSubProcessResponseAssert.assertThat(agentResponse)
                .isReady()
                .hasResponseText(finalText)
                .hasFeatures(AgentFeatures.RUNTIME_TOOLS)
                .hasNoAgentDocuments());
  }

  /**
   * The travel agent answers with a message whose only part is a data part that holds the document,
   * and replaces the stub of the text answer.
   */
  private void stubTravelAgentResponseWithADataPart(Document document)
      throws JsonProcessingException {
    final var response =
        Map.of(
            "jsonrpc",
            "2.0",
            "id",
            1,
            "result",
            Map.of(
                "role",
                "agent",
                "messageId",
                "msg-123",
                "contextId",
                "ctx-123",
                "parts",
                List.of(Map.of("kind", "data", "data", Map.of("attachment", document))),
                "kind",
                "message",
                "metadata",
                Map.of()));
    stubFor(
        post(urlPathEqualTo("/travel-agent"))
            .withRequestBody(WireMock.containing("message/send"))
            .willReturn(aResponse().withBody(objectMapper.writeValueAsString(response))));
  }
}
