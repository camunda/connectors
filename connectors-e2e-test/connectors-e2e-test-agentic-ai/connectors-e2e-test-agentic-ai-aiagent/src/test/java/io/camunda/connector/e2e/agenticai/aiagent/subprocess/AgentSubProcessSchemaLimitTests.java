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

import static io.camunda.connector.e2e.agenticai.aiagent.fixtures.AgentTestFixtures.AI_AGENT_ELEMENT_ID;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.e2e.ElementTemplate;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsChatModelStubs.Turn;
import io.camunda.connector.e2e.agenticai.aiagent.wiremock.openai.OpenAiCompletionsRecordedConversation;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import io.camunda.zeebe.model.bpmn.instance.AdHocSubProcess;
import io.camunda.zeebe.model.bpmn.instance.ScriptTask;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A {@code fromAi} tool input schema that a new agent loads, or a response schema, that is nested
 * deeper than the configured limit fails the job before the model call. The schemas have 50 schema
 * levels: the response schema has a JSON depth of 101 and the tool input schema a JSON depth of
 * 103, both above the default limit of 64. Unit tests cover a depth of 2000 at each entry point
 * with a map.
 */
@SlowTest
public class AgentSubProcessSchemaLimitTests extends BaseAgentSubProcessTest {

  private static final String DEEP_TOOL = "Read_Deep_Record";
  private static final int SCHEMA_LEVELS = 50;

  /** Fails the job into an incident on the first attempt, so no retry reads a scripted turn. */
  private static final Function<ElementTemplate, ElementTemplate> FAIL_FAST =
      template -> template.property("retryCount", "1").property("retryBackoff", "PT1S");

  private boolean withDeepTool;

  @BeforeEach
  void setUp() {
    withDeepTool = false;
    enqueueUserFeedback(userSatisfiedFeedback());
  }

  @Override
  protected BpmnModelInstance customizeModel(BpmnModelInstance model) {
    return withDeepTool ? withDeepTool(model) : model;
  }

  @Test
  void failsWithTheToolInputSchemaErrorForATooDeepFromAiSchema() throws Exception {
    withDeepTool = true;
    OpenAiCompletionsChatModelStubs.stubConversation(Turn.text("I read the record.", 10, 20));

    final var zeebeTest =
        awaitActiveIncidents(
            createProcessInstance(FAIL_FAST, Map.of("userPrompt", "Read the record.")));

    assertIncident(
        zeebeTest,
        incident -> {
          assertThat(incident.getElementId()).isEqualTo(AI_AGENT_ELEMENT_ID);
          assertThat(incident.getErrorMessage())
              .contains("code=TOOL_INPUT_SCHEMA_INVALID")
              .contains(DEEP_TOOL)
              .contains("camunda.connector.agenticai.tools.schema.max-nesting-depth")
              .doesNotContain("StackOverflow");
        });
    assertThat(OpenAiCompletionsRecordedConversation.recorded().modelCallCount()).isZero();
  }

  @Test
  void failsWithTheResponseSchemaErrorForATooDeepResponseSchema() throws Exception {
    OpenAiCompletionsChatModelStubs.stubConversation(Turn.text("{\"answer\": \"done\"}", 10, 20));

    final var zeebeTest =
        awaitActiveIncidents(
            createProcessInstance(
                FAIL_FAST.andThen(template ->
                    template
                        .property("data.response.format.type", "json")
                        .property("data.response.format.schema", "=deepResponseSchema")),
                Map.of("userPrompt", "Answer as JSON.", "deepResponseSchema", deepSchema())));

    assertIncident(
        zeebeTest,
        incident -> {
          assertThat(incident.getElementId()).isEqualTo(AI_AGENT_ELEMENT_ID);
          assertThat(incident.getErrorMessage())
              .contains("code=RESPONSE_SCHEMA_INVALID")
              .contains("camunda.connector.agenticai.aiagent.response-schema.max-nesting-depth")
              .doesNotContain("StackOverflow");
        });
    assertThat(OpenAiCompletionsRecordedConversation.recorded().modelCallCount()).isZero();
  }

  /** Adds a tool whose only parameter has a literal FEEL schema of {@code SCHEMA_LEVELS} levels. */
  private static BpmnModelInstance withDeepTool(BpmnModelInstance model) {
    final var schema =
        "{type: \"object\", properties: {a: ".repeat(SCHEMA_LEVELS)
            + "{type: \"string\"}"
            + "}}".repeat(SCHEMA_LEVELS);
    final var tool = model.newInstance(ScriptTask.class, DEEP_TOOL);
    tool.setName("Read deep record");
    tool.builder()
        .zeebeInput(
            "=fromAi(toolCall.record, \"A nested record\", \"object\", %s)".formatted(schema),
            "record")
        .zeebeExpression("=\"read\"")
        .zeebeResultVariable("toolCallResult")
        .documentation("Reads a nested record");
    final AdHocSubProcess adHocSubProcess = model.getModelElementById(AI_AGENT_ELEMENT_ID);
    adHocSubProcess.addChildElement(tool);
    return model;
  }

  /** The schema of {@link #withDeepTool} as a map. */
  private static Map<String, Object> deepSchema() {
    Map<String, Object> schema = Map.of("type", "string");
    for (int i = 0; i < SCHEMA_LEVELS; i++) {
      schema = Map.of("type", "object", "properties", Map.of("a", schema));
    }
    return schema;
  }
}
