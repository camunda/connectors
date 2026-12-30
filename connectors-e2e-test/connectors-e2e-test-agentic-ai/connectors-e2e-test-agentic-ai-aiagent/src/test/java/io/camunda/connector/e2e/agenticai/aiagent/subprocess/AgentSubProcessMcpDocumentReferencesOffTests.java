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

import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static io.camunda.connector.e2e.agenticai.BpmnUtil.updateInputMappings;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolCallResultDocumentAssertions.EXTRACTED_DOCUMENTS_PREAMBLE;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolCallResultDocumentAssertions.assertDocumentContentBlockJson;
import static io.camunda.connector.e2e.agenticai.aiagent.ToolCallResultDocumentAssertions.firstDocumentReference;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.camunda.connector.agenticai.aiagent.document.DocumentReferenceXmlTag.CamundaDocumentReferenceXmlTag;
import io.camunda.connector.agenticai.aiagent.model.AgentFeatures;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.document.DocumentReference.CamundaDocumentReference;
import io.camunda.connector.document.jackson.DocumentReferenceModel;
import io.camunda.connector.e2e.ZeebeTest;
import io.camunda.connector.e2e.agenticai.McpTestServerConfiguration;
import io.camunda.connector.e2e.agenticai.McpTestServerConfiguration.McpTestServers;
import io.camunda.connector.e2e.agenticai.aiagent.DocumentFlowFixtures;
import io.camunda.connector.e2e.agenticai.aiagent.common.AgentMcpIntegrationTestSupport;
import io.camunda.connector.e2e.agenticai.aiagent.common.AgentMcpStdioWarmUp;
import io.camunda.connector.e2e.agenticai.aiagent.fixtures.DocumentSetup;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.ToolCall;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.Turn;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsRecordedConversation;
import io.camunda.connector.e2e.agenticai.assertj.AgentSubProcessResponseAssert;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.Resource;
import org.springframework.test.context.TestPropertySource;

/**
 * An AI Agent Sub-process with document references off sends the documents of an MCP tool result to
 * the model as a tag followed by the content, when the MCP client stored them as documents (an
 * image) or when the server named a Camunda document in object content. A document of another kind
 * in object content stays reference JSON in the result: no tag, no content, no download.
 */
@SlowTest
@TestPropertySource(properties = {"camunda.connector.agenticai.mcp.client.enabled=true"})
@Import({McpTestServerConfiguration.class, AgentMcpStdioWarmUp.class})
public class AgentSubProcessMcpDocumentReferencesOffTests extends BaseAgentSubProcessTest {

  private static final String ECHO_STRUCTURED_TOOL = "MCP_A_MCP_Client___echoStructured";
  private static final String IMAGE_TOOL = "MCP_A_MCP_Client___image";

  @Value("classpath:agentic-ai-ahsp-connectors-mcp.bpmn")
  protected Resource testProcessWithMcp;

  @Autowired private McpTestServers mcpTestServers;
  @Autowired private DocumentFactory documentFactory;

  private AgentMcpIntegrationTestSupport mcpSupport;

  @BeforeEach
  void setUpMcpSupport() {
    mcpSupport = new AgentMcpIntegrationTestSupport(mcpTestServers, objectMapper);
  }

  @Override
  protected BpmnModelInstance customizeModel(BpmnModelInstance model) {
    final var customized = mcpSupport.configureRemoteClientUrls(model);
    // the tool echoStructured is not part of the tools the other MCP tests offer
    updateInputMappings(
        customized,
        "A_MCP_Client",
        Map.of(
            "data.connectorMode.toolModeFilters.tools.included",
            "=[\"echoMeta\", \"image\", \"echo\", \"echoStructured\"]"));
    return customized;
  }

  @Test
  void sendsAnMcpImageAsATagFollowedByTheContent() throws Exception {
    final var finalText = "Here is the image I retrieved from MCP.";
    OpenAiCompletionsChatModelStubs.stubConversation(
        Turn.toolCalls(
            "I will call the MCP tool to get an image.",
            10,
            20,
            ToolCall.of("img111", IMAGE_TOOL, "{}")),
        Turn.text(finalText, 100, 200));
    enqueueUserFeedback(userSatisfiedFeedback());

    final var zeebeTest =
        awaitProcessCompletion(createProcessInstance("Get me an image from MCP!"));

    final var recorded = OpenAiCompletionsRecordedConversation.recorded();
    assertThat(recorded.modelCallCount()).isEqualTo(2);
    final var messages = recorded.lastRequest().messages();
    assertThat(messages).hasSize(5);
    assertThat(messages.get(3).role()).isEqualTo("tool");
    assertThat(messages.get(3).toolCallId()).isEqualTo("img111");

    final var reference = firstDocumentReference(messages.get(3).content(), "camunda");
    final var parts = messages.get(4).contentParts();
    assertThat(messages.get(4).role()).isEqualTo("user");
    assertThat(parts).hasSize(3);
    assertThat(parts.get(0).path("text").asText()).isEqualTo(EXTRACTED_DOCUMENTS_PREAMBLE);
    assertThat(parts.get(1).path("text").asText())
        .isEqualTo(
            new CamundaDocumentReferenceXmlTag(
                    "img111",
                    IMAGE_TOOL,
                    reference.path("documentId").asText(),
                    reference.path("storeId").asText(),
                    "image/png",
                    reference.path("metadata").path("fileName").asText(null))
                .toXml());
    assertThat(parts.get(2).path("type").asText()).isEqualTo("image_url");
    assertThat(parts.get(2).path("image_url").path("url").asText())
        .isEqualTo(
            "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR4nGP4z8DwHwAFAAH/iZk9HQAAAABJRU5ErkJggg==");

    assertDone(zeebeTest, finalText);
  }

  @Test
  void sendsACamundaDocumentInMcpObjectContentAsATagFollowedByTheContent() throws Exception {
    final var finalText = "I read the document of the MCP result.";
    final var document = textDocument();
    final var arguments = echoStructuredArguments(Map.of("attachment", document));
    OpenAiCompletionsChatModelStubs.stubConversation(
        Turn.toolCalls(
            "I will call the MCP tool that echoes structured content.",
            10,
            20,
            ToolCall.of("echo111", ECHO_STRUCTURED_TOOL, arguments)),
        Turn.text(finalText, 100, 200));
    enqueueUserFeedback(userSatisfiedFeedback());

    final var zeebeTest =
        awaitProcessCompletion(createProcessInstance("Echo a document through MCP!"));

    final var recorded = OpenAiCompletionsRecordedConversation.recorded();
    assertThat(recorded.modelCallCount()).isEqualTo(2);
    final var messages = recorded.lastRequest().messages();
    assertThat(messages).hasSize(5);
    assertThat(messages.get(3).role()).isEqualTo("tool");
    assertThat(messages.get(3).toolCallId()).isEqualTo("echo111");

    // tool result: the document stays its Camunda document reference
    final var reference = firstDocumentReference(messages.get(3).content(), "camunda");
    assertThat(reference.path("documentId").asText()).isEqualTo(documentId(document));

    // synthetic user message: preamble, the tag, the content
    final var parts = messages.get(4).contentParts();
    assertThat(messages.get(4).role()).isEqualTo("user");
    assertThat(parts).hasSize(3);
    assertThat(parts.get(0).path("text").asText()).isEqualTo(EXTRACTED_DOCUMENTS_PREAMBLE);
    assertThat(parts.get(1).path("text").asText())
        .isEqualTo(
            new CamundaDocumentReferenceXmlTag(
                    "echo111",
                    ECHO_STRUCTURED_TOOL,
                    documentId(document),
                    storeId(document),
                    "text/plain",
                    "test.txt")
                .toXml());
    assertDocumentContentBlockJson(parts.get(2), "test.txt");

    assertDone(zeebeTest, finalText);
  }

  @Test
  void keepsAnExternalReferenceInMcpObjectContentAsJson() throws Exception {
    final var finalText = "I saw the reference in the MCP result.";
    final var url = wireMock.getHttpBaseUrl() + "/test.pdf";
    final var arguments =
        echoStructuredArguments(
            Map.of(
                "attachment",
                Map.of(
                    DocumentReferenceModel.DISCRIMINATOR_KEY,
                    "external",
                    "url",
                    url,
                    "name",
                    "Quarterly Report")));
    OpenAiCompletionsChatModelStubs.stubConversation(
        Turn.toolCalls(
            "I will call the MCP tool that echoes structured content.",
            10,
            20,
            ToolCall.of("echo222", ECHO_STRUCTURED_TOOL, arguments)),
        Turn.text(finalText, 100, 200));
    enqueueUserFeedback(userSatisfiedFeedback());

    final var zeebeTest =
        awaitProcessCompletion(createProcessInstance("Echo an external reference through MCP!"));

    final var recorded = OpenAiCompletionsRecordedConversation.recorded();
    assertThat(recorded.modelCallCount()).isEqualTo(2);
    final var messages = recorded.lastRequest().messages();
    // no synthetic user message with a tag and the content
    assertThat(messages).hasSize(4);
    assertThat(messages.get(3).role()).isEqualTo("tool");
    assertThat(messages.get(3).toolCallId()).isEqualTo("echo222");
    assertThat(messages.get(3).content()).doesNotContain("<doc");

    // tool result: the external reference as it is
    final var reference = firstDocumentReference(messages.get(3).content(), "external");
    assertThat(reference.path("url").asText()).isEqualTo(url);
    assertThat(reference.path("name").asText()).isEqualTo("Quarterly Report");

    // the agent did not download it
    verify(0, getRequestedFor(urlPathEqualTo("/test.pdf")));

    assertDone(zeebeTest, finalText);
  }

  private ZeebeTest createProcessInstance(String userPrompt) throws Exception {
    return createProcessInstance(
        testProcessWithMcp, DocumentSetup.REFERENCES_OFF, Map.of("userPrompt", userPrompt));
  }

  private void assertDone(ZeebeTest zeebeTest, String finalText) throws Exception {
    assertAgentResponse(
        zeebeTest,
        agentResponse ->
            AgentSubProcessResponseAssert.assertThat(agentResponse)
                .isReady()
                .hasResponseText(finalText)
                .hasFeatures(AgentFeatures.RUNTIME_TOOLS)
                .hasNoAgentDocuments());
    mcpSupport.assertGatewayCompletions(
        zeebeTest.getProcessInstanceEvent(), Map.of("A_MCP_Client", 1));
  }

  /** A Camunda document with the text of the test file {@code test.txt}. */
  private Document textDocument() {
    return documentFactory.create(
        DocumentCreationRequest.from(DocumentFlowFixtures.servedFile("test.txt"))
            .contentType("text/plain")
            .fileName("test.txt")
            .build());
  }

  /**
   * The arguments of the tool call: the JSON object is the string argument {@code json}. A string
   * keeps the document reference out of the conversion of the tool arguments.
   */
  private String echoStructuredArguments(Map<String, Object> object)
      throws JsonProcessingException {
    return objectMapper.writeValueAsString(Map.of("json", objectMapper.writeValueAsString(object)));
  }

  private static String documentId(Document document) {
    return ((CamundaDocumentReference) document.reference()).getDocumentId();
  }

  private static String storeId(Document document) {
    return ((CamundaDocumentReference) document.reference()).getStoreId();
  }
}
