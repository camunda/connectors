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

import static io.camunda.connector.e2e.agenticai.aiagent.ToolArgumentValidationFixtures.assertSchemaRejection;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.e2e.agenticai.McpTestServerConfiguration;
import io.camunda.connector.e2e.agenticai.McpTestServerConfiguration.McpTestServers;
import io.camunda.connector.e2e.agenticai.aiagent.common.AgentMcpIntegrationTestSupport;
import io.camunda.connector.e2e.agenticai.aiagent.common.AgentMcpStdioWarmUp;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.ToolCall;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.Turn;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsRecordedConversation;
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
 * The agent checks the arguments of a call of an MCP tool against the input schema of the tool
 * before it sends the call to the MCP server. Every call that is sent activates the MCP client
 * gateway element once.
 */
@SlowTest
@TestPropertySource(properties = {"camunda.connector.agenticai.mcp.client.enabled=true"})
@Import({McpTestServerConfiguration.class, AgentMcpStdioWarmUp.class})
public class AgentSubProcessMcpToolArgumentValidationTests extends BaseAgentSubProcessTest {

  private static final String ADD_TOOL = "MCP_A_HTTP_MCP_Client___add";
  private static final String USER_PROMPT = "Add 5 and 3.";
  private static final String WRONG_CALL_TEXT = "I will add the numbers.";
  private static final String CORRECTED_CALL_TEXT = "I will add the numbers as integers.";
  private static final String FINAL_TEXT = "5 and 3 is 8.";

  @Value("classpath:agentic-ai-ahsp-connectors-mcp.bpmn")
  protected Resource testProcessWithMcp;

  @Autowired private McpTestServers mcpTestServers;

  private AgentMcpIntegrationTestSupport mcpSupport;

  @BeforeEach
  void setUpMcpSupport() {
    mcpSupport = new AgentMcpIntegrationTestSupport(mcpTestServers, objectMapper);
  }

  @Override
  protected BpmnModelInstance customizeModel(BpmnModelInstance model) {
    return mcpSupport.configureRemoteClientUrls(model);
  }

  /**
   * A string for an integer parameter of an MCP tool is rejected and never sent to the MCP server.
   * The corrected call is sent once.
   */
  @Test
  void rejectsAWrongArgumentTypeOfAnMcpToolBeforeTheCallIsSentToTheServer() throws Exception {
    OpenAiCompletionsChatModelStubs.stubConversation(
        Turn.toolCalls(
            WRONG_CALL_TEXT,
            10,
            20,
            ToolCall.of("add-wrong", ADD_TOOL, "{\"a\": \"5\", \"b\": 3}")),
        Turn.toolCalls(
            CORRECTED_CALL_TEXT,
            10,
            20,
            ToolCall.of("add-corrected", ADD_TOOL, "{\"a\": 5, \"b\": 3}")),
        Turn.text(FINAL_TEXT, 10, 20));
    enqueueUserFeedback(userSatisfiedFeedback());

    final var zeebeTest =
        awaitProcessCompletion(
            createProcessInstance(testProcessWithMcp, e -> e, Map.of("userPrompt", USER_PROMPT)));

    final var recorded = OpenAiCompletionsRecordedConversation.recorded();
    final var messages = recorded.lastRequest().messages();
    assertSchemaRejection(messages.get(3), "add-wrong", ADD_TOOL, "a", "integer");

    // tool discovery activates the gateway once, and the corrected call once more
    mcpSupport.assertGatewayCompletions(
        zeebeTest.getProcessInstanceEvent(), Map.of("A_HTTP_MCP_Client", 1));

    assertThat(recorded.modelCallCount()).isEqualTo(3);
    assertConversationMessages(
        recorded.lastRequest(),
        ExpectedMessage.system(expectedSystemPrompt()),
        ExpectedMessage.user(USER_PROMPT),
        ExpectedMessage.assistantWithToolCalls(WRONG_CALL_TEXT, ADD_TOOL),
        ExpectedMessage.toolCallResult("add-wrong", null),
        ExpectedMessage.assistantWithToolCalls(CORRECTED_CALL_TEXT, ADD_TOOL),
        ExpectedMessage.toolCallResult("add-corrected", "8"));
  }
}
