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
package io.camunda.connector.e2e.agenticai.aiagent.langchain4j.outboundconnector;

import static io.camunda.connector.e2e.agenticai.aiagent.AiAgentTestFixtures.HAIKU_TEXT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.ChatResponseMetadata;
import dev.langchain4j.model.output.FinishReason;
import dev.langchain4j.model.output.TokenUsage;
import io.camunda.connector.agenticai.aiagent.model.AgentMetrics;
import io.camunda.connector.e2e.agenticai.McpV0TestServerConfiguration;
import io.camunda.connector.e2e.agenticai.McpV0TestServerConfiguration.McpV0TestServer;
import io.camunda.connector.e2e.agenticai.aiagent.langchain4j.common.AgentMcpV0IntegrationTestSupport;
import io.camunda.connector.e2e.agenticai.assertj.AgentResponseAssert;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.process.test.api.CamundaAssert;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.Resource;
import org.springframework.test.context.TestPropertySource;

/** Runs the AI agent connector with MCP gateways of element template version 0. */
@SlowTest
@TestPropertySource(properties = {"camunda.connector.agenticai.mcp.client.enabled=true"})
@Import(McpV0TestServerConfiguration.class)
public class L4JAiAgentConnectorMcpV0IntegrationTests extends BaseL4JAiAgentConnectorTest {

  private static final String SYSTEM_PROMPT =
      "You are a helpful AI assistant. Answer all the questions, but always be nice. Explain your thinking.";

  @Value("classpath:regression/agentic-ai-connectors-mcp-8.8.0.bpmn")
  protected Resource testProcessWithMcp;

  @Autowired private McpV0TestServer mcpV0TestServer;

  @Override
  protected List<ToolSpecification> expectedToolSpecifications() {
    return AgentMcpV0IntegrationTestSupport.EXPECTED_TOOL_SPECIFICATIONS;
  }

  @Override
  protected BpmnModelInstance modelWithModifications(File model, File elementTemplate) {
    return AgentMcpV0IntegrationTestSupport.configureRemoteClientUrls(
        super.modelWithModifications(model, elementTemplate), mcpV0TestServer.sseUrl());
  }

  @Test
  void executesMcpToolDiscovery() throws Exception {
    final var zeebeTest =
        testBasicExecutionWithoutFeedbackLoop(
            testProcessWithMcp,
            e -> e,
            HAIKU_TEXT,
            true,
            agentResponse ->
                AgentResponseAssert.assertThat(agentResponse)
                    .hasResponseMessageText(HAIKU_TEXT)
                    .hasResponseText(HAIKU_TEXT)
                    .hasNoResponseJson());

    CamundaAssert.assertThat(zeebeTest.getProcessInstanceEvent())
        .hasCompletedElementsInOrder("AI_Agent", "AI_Agent", "User_Feedback");

    for (final var gateway : AgentMcpV0IntegrationTestSupport.GATEWAYS) {
      CamundaAssert.assertThat(zeebeTest.getProcessInstanceEvent())
          .hasCompletedElementsInOrder("AI_Agent", gateway, "AI_Agent");
    }

    AgentMcpV0IntegrationTestSupport.assertGatewayCompletions(
        zeebeTest.getProcessInstanceEvent(), 1);
    verify(chatModel, times(1)).chat(any(ChatRequest.class));
  }

  @Test
  void handlesMcpToolCalls() throws IOException {
    final var initialUserPrompt = "Explore some of your MCP tools!";
    final var firstAiMessage =
        new AiMessage(
            "The user asked me to call some of my MCP tools. I will call some of them.",
            AgentMcpV0IntegrationTestSupport.toolExecutionRequests());
    final var secondAiMessage = new AiMessage("I called some of my MCP tools.");
    final var finalAiMessage = new AiMessage("No.");

    mockChatInteractions(
        ChatInteraction.of(chatResponse(FinishReason.TOOL_EXECUTION, 10, 20, firstAiMessage)),
        ChatInteraction.of(
            chatResponse(FinishReason.STOP, 100, 200, secondAiMessage),
            userFollowUpFeedback("Ok thanks, anything else?")),
        ChatInteraction.of(
            chatResponse(FinishReason.STOP, 11, 22, finalAiMessage), userSatisfiedFeedback()));

    final var zeebeTest =
        createProcessInstance(
                testProcessWithMcp,
                e -> e,
                Map.of("action", "executeAgent", "userPrompt", initialUserPrompt))
            .waitForProcessCompletion();

    final List<ChatMessage> expectedConversation = new ArrayList<>();
    expectedConversation.add(new SystemMessage(SYSTEM_PROMPT));
    expectedConversation.add(new UserMessage(initialUserPrompt));
    expectedConversation.add(firstAiMessage);
    expectedConversation.addAll(AgentMcpV0IntegrationTestSupport.toolExecutionResultMessages());
    expectedConversation.add(secondAiMessage);
    expectedConversation.add(new UserMessage("Ok thanks, anything else?"));
    expectedConversation.add(finalAiMessage);
    assertLastChatRequest(3, expectedConversation);

    assertAgentResponse(
        zeebeTest,
        agentResponse ->
            AgentResponseAssert.assertThat(agentResponse)
                .isReady()
                .hasNoToolCalls()
                .hasMetrics(new AgentMetrics(3, new AgentMetrics.TokenUsage(121, 242)))
                .hasResponseMessageText(finalAiMessage.text())
                .hasResponseText(finalAiMessage.text()));

    AgentMcpV0IntegrationTestSupport.assertGatewayCompletions(
        zeebeTest.getProcessInstanceEvent(), 2);
    assertThat(jobWorkerCounter.get()).isEqualTo(2);
    verify(chatModel, times(3)).chat(any(ChatRequest.class));
  }

  private static ChatResponse chatResponse(
      FinishReason finishReason, int inputTokens, int outputTokens, AiMessage aiMessage) {
    return ChatResponse.builder()
        .metadata(
            ChatResponseMetadata.builder()
                .finishReason(finishReason)
                .tokenUsage(new TokenUsage(inputTokens, outputTokens))
                .build())
        .aiMessage(aiMessage)
        .build();
  }
}
