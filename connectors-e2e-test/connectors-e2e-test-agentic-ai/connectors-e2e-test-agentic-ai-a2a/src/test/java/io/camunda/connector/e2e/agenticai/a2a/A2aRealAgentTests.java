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
package io.camunda.connector.e2e.agenticai.a2a;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aClientResponse;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTask;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTaskStatus;
import io.camunda.connector.e2e.BpmnFile;
import io.camunda.connector.e2e.ElementTemplate;
import io.camunda.connector.e2e.agenticai.BaseAgenticAiTest;
import io.camunda.connector.e2e.agenticai.TestUtil;
import io.camunda.connector.e2e.inbound.InboundConnectorTestConfiguration;
import io.camunda.connector.e2e.inbound.InboundConnectorTestConfiguration.InboundConnectorTestHelper;
import io.camunda.connector.runtime.inbound.importer.ImportSchedulers;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.process.test.api.CamundaAssert;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import java.io.File;
import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.TestPropertySource;

/**
 * Process-level end-to-end test against real third-party A2A agents, the ITK agents of the A2A
 * reference SDKs. It applies the generated element templates to a BPMN process, deploys it to a
 * test cluster, and lets the connector runtime call the agent.
 *
 * <p>The test does nothing unless the system property {@code a2a.agent.url} is set. Set {@code
 * a2a.agent.authUrl} to an agent that requires {@code Authorization: Bearer itk-valid-token}. The
 * agent must run on the same host as the test, because the agent pushes to a localhost webhook.
 */
@SlowTest
@EnabledIfSystemProperty(named = "a2a.agent.url", matches = ".+")
@TestPropertySource(
    properties = {
      "camunda.connector.polling.enabled=true",
      "camunda.connector.webhook.enabled=true",
      "camunda.connector.polling.interval=500",
      // the test agents serve gRPC in plain text, and their cards list gRPC first
      "camunda.connector.agenticai.a2a.client.transport.grpc.use-tls=false"
    })
@Import(InboundConnectorTestConfiguration.class)
public class A2aRealAgentTests extends BaseAgenticAiTest {

  private static final String TEMPLATES =
      "../../../connectors/agentic-ai/connector-a2a/element-templates/";
  private static final String OUTBOUND_TEMPLATE =
      TEMPLATES + "agenticai-a2a-client-outbound-connector.json";
  private static final String WEBHOOK_TEMPLATE =
      TEMPLATES + "agenticai-a2a-client-webhook-inbound-connector-intermediate.json";

  // public test token of the A2A test kit, not a secret
  private static final String VALID_TOKEN = "itk-valid-token";
  private static final String PUSH_USER = "user1";
  private static final String PUSH_PASSWORD = "pass123";
  private static final String PUSH_CREDENTIALS = "dXNlcjE6cGFzczEyMw==";

  private final String agentUrl = System.getProperty("a2a.agent.url");
  private final String authAgentUrl = System.getProperty("a2a.agent.authUrl");
  private final String rejectAgentUrl = System.getProperty("a2a.agent.rejectUrl");

  @Autowired private InboundConnectorTestHelper inboundConnectorTestHelper;
  @Autowired private ImportSchedulers importSchedulers;

  @LocalServerPort private int port;

  @BeforeEach
  void setUp() {
    inboundConnectorTestHelper.setUpTest();
  }

  @Test
  @EnabledIfSystemProperty(named = "a2a.agent.authUrl", matches = ".+")
  void callsSecuredAgentWithBearerToken() throws IOException {
    final var model = blockingProcess(authAgentUrl, VALID_TOKEN, "tck-complete-task hello");

    final var zeebeTest = awaitProcessCompletion(createProcessInstance(model, Map.of()));

    CamundaAssert.assertThat(zeebeTest.getProcessInstanceEvent())
        .hasVariableSatisfies(
            "agentResponse",
            A2aClientResponse.class,
            response ->
                assertThat(response.result())
                    .isInstanceOfSatisfying(
                        A2aTask.class,
                        task -> {
                          assertThat(task.status().state())
                              .isEqualTo(A2aTaskStatus.TaskState.COMPLETED);
                          assertThat(task.id()).isNotBlank();
                        }));
  }

  @Test
  @EnabledIfSystemProperty(named = "a2a.agent.rejectUrl", matches = ".+")
  void rejectedTokenLeavesAnIncidentThatNamesTheAuthentication() throws IOException {
    final var model = blockingProcess(rejectAgentUrl, "itk-wrong-token", "tck-complete-task hello");

    final var zeebeTest = awaitActiveIncidents(createProcessInstance(model, Map.of()));

    assertIncident(
        zeebeTest,
        incident -> assertThat(incident.getErrorMessage()).containsIgnoringCase("authentication"));
  }

  @Test
  void receivesTheResultOfALongRunningTaskByPushNotification() throws IOException {
    final var context = "real-agent-push";
    final var webhookUrl = "http://localhost:%s/inbound/%s".formatted(port, context);
    final var model = pushProcess(agentUrl, webhookUrl, context, "tck-long-running hello");

    final var zeebeTest = createProcessInstance(model, Map.of());
    TestUtil.awaitInboundConnectorReady(
        zeebeTest, "Wait_For_Push", importSchedulers, inboundConnectorTestHelper);
    awaitProcessCompletion(zeebeTest);

    CamundaAssert.assertThat(zeebeTest.getProcessInstanceEvent())
        .hasVariableSatisfies(
            "pushResponse",
            A2aTask.class,
            task -> {
              assertThat(task.status().state()).isEqualTo(A2aTaskStatus.TaskState.COMPLETED);
              // the last status update of the agent carries no artifacts, so the connector
              // loads the task to hand them to the process
              assertThat(task.artifacts()).isNotEmpty();
            });
  }

  private BpmnModelInstance blockingProcess(String url, String token, String text)
      throws IOException {
    final var source = new ClassPathResource("a2a-real-agent-blocking.bpmn").getFile();
    final var template =
        outbound(url, token, text)
            .property(
                "data.connectorMode.operation.settings.responseRetrievalMode.type", "blocking")
            .property("resultVariable", "agentResponse")
            .property("retryCount", "1")
            .writeTo(new File(tempDir, "outbound.json"));
    return new BpmnFile(source).apply(template, "Ask_Agent", new File(tempDir, "blocking.bpmn"));
  }

  private BpmnModelInstance pushProcess(String url, String webhookUrl, String context, String text)
      throws IOException {
    final var source = new ClassPathResource("a2a-real-agent-push.bpmn").getFile();
    final var outboundTemplate =
        outbound(url, null, text)
            .property("data.connectorMode.operation.settings.responseRetrievalMode.type", "webhook")
            .property(
                "data.connectorMode.operation.settings.responseRetrievalMode.webhookId",
                "push-hook")
            .property(
                "data.connectorMode.operation.settings.responseRetrievalMode.webhookUrl",
                webhookUrl)
            .property(
                "data.connectorMode.operation.settings.responseRetrievalMode.authenticationSchemes",
                "=[\"Basic\"]")
            .property(
                "data.connectorMode.operation.settings.responseRetrievalMode.credentials",
                PUSH_CREDENTIALS)
            .property("resultVariable", "agentResponse")
            .writeTo(new File(tempDir, "outbound.json"));
    new BpmnFile(source).apply(outboundTemplate, "Ask_Agent", new File(tempDir, "step1.bpmn"));

    final var webhookTemplate =
        ElementTemplate.from(WEBHOOK_TEMPLATE)
            .property("inbound.context", context)
            .property("internal_clientResponse", "=agentResponse")
            .property("inbound.connection.url", url)
            .property("inbound.auth.type", "BASIC")
            .property("inbound.auth.username", PUSH_USER)
            .property("inbound.auth.password", PUSH_PASSWORD)
            .property("resultExpression", "={pushResponse: request.body}")
            .writeTo(new File(tempDir, "webhook.json"));
    return new BpmnFile(new File(tempDir, "step1.bpmn"))
        .apply(webhookTemplate, "Wait_For_Push", new File(tempDir, "push.bpmn"));
  }

  private static ElementTemplate outbound(String url, String token, String text) {
    final var template =
        ElementTemplate.from(OUTBOUND_TEMPLATE)
            .property("data.connection.url", url)
            .property("data.connectorMode.type", "standalone")
            .property("data.connectorMode.operation.type", "sendMessage")
            .property("data.connectorMode.operation.params.text", text);
    if (token == null) {
      return template;
    }
    return template
        .property("data.connection.authentication.type", "bearer")
        .property("data.connection.authentication.token", token);
  }
}
