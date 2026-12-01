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
package io.camunda.connector.e2e.agenticai.realllm;

import static io.camunda.connector.e2e.agenticai.aiagent.fixtures.AgentTestFixtures.AGENT_RESPONSE_VARIABLE;
import static io.camunda.connector.e2e.agenticai.aiagent.fixtures.AgentTestFixtures.AI_AGENT_SUB_PROCESS_V2_ELEMENT_TEMPLATE_PATH;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.camunda.client.api.response.ProcessInstanceEvent;
import io.camunda.connector.e2e.agenticai.assertj.AgentSubProcessResponseAssert;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import io.camunda.process.test.api.CamundaAssert;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Replays a tool call whose raw arguments are not valid JSON, as the agent stores it after it
 * rejects such a call, to the providers that send the raw text back in the request. The stored
 * history is edited after the first tool call, so the test does not depend on a model that sends
 * broken arguments.
 */
@EnabledIfEnvironmentVariable(named = "RUN_NATIVE_LLM_E2E", matches = "true")
@Tag(RealProviderCapabilityTags.CORE)
class RealProviderInvalidToolArgumentsReplayE2ETestIT extends RealProviderApiSmokeSupport {

  private static final String RAW_ARGUMENTS = "{\"topic\": \"code na";

  private final ObjectMapper objectMapper = ConnectorsObjectMapperSupplier.getCopy();

  static Stream<ProviderConfig> replayProviders() {
    return providers().filter(p -> p.supports(Capability.INVALID_TOOL_ARGUMENTS_REPLAY));
  }

  @ParameterizedTest(name = "{0}", allowZeroInvocations = true)
  @MethodSource("replayProviders")
  void theProviderAcceptsTheReplayOfInvalidRawArguments(ProviderConfig provider) {
    final var namespace = provider.properties().get("provider.type");
    var model =
        buildModel(
            provider,
            AI_AGENT_SUB_PROCESS_V2_ELEMENT_TEMPLATE_PATH,
            BPMN_RESOURCE,
            template ->
                template.property(
                    "data.userPrompt.prompt",
                    "=if (is defined(followUpInput)) then followUpInput else userPrompt"));
    var instance =
        startAgent(
            model,
            PROCESS_ID,
            DEFAULT_SYSTEM_PROMPT,
            Map.of("userPrompt", "What is the internal project code name? Use your lookup tool."));
    readAgentResponseAtUserFeedback(instance);

    final var agent = agentVariable(instance);
    markStoredToolCallAsInvalid(agent, namespace);
    camundaClient
        .newSetVariablesCommand(instance.getProcessInstanceKey())
        .variables(Map.of(AGENT_RESPONSE_VARIABLE, objectMapper.convertValue(agent, Map.class)))
        .send()
        .join();

    completeUserFeedback(
        instance,
        Map.of(
            "userSatisfied",
            false,
            "followUpInput",
            "What is the clearance level of the project? Answer from the earlier tool result in this"
                + " conversation. Do not call a tool."));
    completeUserFeedback(instance, Map.of("userSatisfied", true));

    assertAgentResponse(
        instance,
        response ->
            AgentSubProcessResponseAssert.assertThat(response)
                .isReady()
                .hasResponseTextSatisfying(
                    text -> assertThat(normalizeDashes(text)).contains(NONCE_CLEARANCE)));
    assertThat(storedToolCall(agentVariable(instance)).at("/metadata/" + namespace))
        .isEqualTo(objectMapper.createObjectNode().put("invalidArguments", RAW_ARGUMENTS));
  }

  private ObjectNode agentVariable(ProcessInstanceEvent instance) {
    final var agent = new AtomicReference<ObjectNode>();
    CamundaAssert.assertThat(instance)
        .hasVariableSatisfies(
            AGENT_RESPONSE_VARIABLE,
            Map.class,
            map -> agent.set(objectMapper.convertValue(map, new TypeReference<ObjectNode>() {})));
    return agent.get();
  }

  private void markStoredToolCallAsInvalid(ObjectNode agent, String namespace) {
    final var toolCall = (ObjectNode) storedToolCall(agent);
    toolCall.set("arguments", objectMapper.createObjectNode());
    toolCall.set(
        "metadata",
        objectMapper
            .createObjectNode()
            .set(
                namespace, objectMapper.createObjectNode().put("invalidArguments", RAW_ARGUMENTS)));
  }

  private static JsonNode storedToolCall(ObjectNode agent) {
    for (final var message : agent.path("context").path("conversation").path("messages")) {
      if (message.path("toolCalls").size() > 0) {
        return message.path("toolCalls").get(0);
      }
    }
    throw new AssertionError("no stored tool call in " + agent);
  }
}
