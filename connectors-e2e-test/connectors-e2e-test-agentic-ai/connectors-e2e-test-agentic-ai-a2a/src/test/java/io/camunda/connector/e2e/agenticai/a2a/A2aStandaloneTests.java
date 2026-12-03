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

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static io.camunda.connector.e2e.agenticai.TestUtil.postWithDelay;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import io.camunda.connector.agenticai.a2a.client.common.A2aWebhookCallbackSettings;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aAgentCard;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aClientResponse;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTask;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTaskStatus;
import io.camunda.connector.e2e.ZeebeTest;
import io.camunda.connector.e2e.agenticai.BaseAgenticAiTest;
import io.camunda.connector.e2e.agenticai.TestUtil;
import io.camunda.connector.e2e.inbound.InboundConnectorTestConfiguration;
import io.camunda.connector.e2e.inbound.InboundConnectorTestConfiguration.InboundConnectorTestHelper;
import io.camunda.connector.runtime.inbound.importer.ImportSchedulers;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.process.test.api.CamundaAssert;
import io.camunda.zeebe.model.bpmn.Bpmn;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import io.camunda.zeebe.model.bpmn.instance.IntermediateCatchEvent;
import io.camunda.zeebe.model.bpmn.instance.Process;
import io.camunda.zeebe.model.bpmn.instance.zeebe.ZeebeProperties;
import io.camunda.zeebe.model.bpmn.instance.zeebe.ZeebeProperty;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.Resource;
import org.springframework.test.context.TestPropertySource;

@SlowTest
@TestPropertySource(
    properties = {
      "camunda.connector.polling.enabled=true",
      "camunda.connector.webhook.enabled=true",
      "camunda.connector.polling.interval=500",
      "camunda.connector.agenticai.a2a.client.webhook.secret=" + A2aStandaloneTests.WEBHOOK_SECRET
    })
@Import(InboundConnectorTestConfiguration.class)
@WireMockTest
public class A2aStandaloneTests extends BaseAgenticAiTest {

  static final String WEBHOOK_SECRET = "e2e-webhook-secret";
  private static final String WEBHOOK_ELEMENT_ID = "Wait_For_Completion_Webhook";
  private static final String POLLING_ELEMENT_ID = "Wait_For_Completion_Polling";

  @Autowired private InboundConnectorTestHelper inboundConnectorTestHelper;
  @Autowired private ImportSchedulers importSchedulers;

  @Value("classpath:a2a-connectors-standalone.bpmn")
  protected Resource testProcess;

  @LocalServerPort private int port;

  private WireMockRuntimeInfo wireMock;
  private String webhookUrl;

  @BeforeEach
  void setUp(WireMockRuntimeInfo wireMock) {
    this.wireMock = wireMock;
    WireMock.reset();
    webhookUrl = "http://localhost:%s/inbound/test-webhook-id".formatted(port);
    setUpWireMockStubs();

    // clear process definition caches & reset executables from previous tests
    inboundConnectorTestHelper.setUpTest();
  }

  @Test
  void executeStandaloneA2aConnectorsPolling() throws IOException {
    BpmnModelInstance bpmnModel = Bpmn.readModelFromStream(testProcess.getInputStream());
    ZeebeTest zeebeTest =
        createProcessInstance(
            bpmnModel,
            Map.of("responseRetrievalMode", "polling", "a2aServerUrl", wireMock.getHttpBaseUrl()));

    awaitInboundConnectorReady(zeebeTest, POLLING_ELEMENT_ID);

    awaitProcessCompletion(zeebeTest);

    CamundaAssert.assertThat(zeebeTest.getProcessInstanceEvent())
        .hasVariableSatisfies(
            "travelAgentFetchCardResponse",
            A2aClientResponse.class,
            A2aStandaloneTests::assertAgentCard)
        .hasVariableSatisfies(
            "travelAgentPollingResponse", A2aTask.class, A2aStandaloneTests::assertTask);
  }

  @Test
  void executeStandaloneA2aConnectorsWebhook() throws Exception {
    BpmnModelInstance bpmnModel = getBpmnModelWithNewId("A2A_Standalone_Webhook");
    ZeebeTest zeebeTest =
        createProcessInstance(
            bpmnModel,
            Map.of(
                "responseRetrievalMode",
                "webhook",
                "a2aServerUrl",
                wireMock.getHttpBaseUrl(),
                "webhookUrl",
                webhookUrl));

    awaitInboundConnectorReady(zeebeTest, WEBHOOK_ELEMENT_ID);

    // Post working state - should NOT activate webhook
    postWithDelay(
        webhookUrl,
        extractTaskFromJsonRpc(testFileContent("travel-agent-response-working.json").get()),
        withDerivedHeaders(Map.of()),
        100);

    // Post completed state - should activate webhook
    postWithDelay(
        webhookUrl,
        extractTaskFromJsonRpc(testFileContent("travel-agent-response-completed.json").get()),
        withDerivedHeaders(Map.of()),
        300);

    awaitProcessCompletion(zeebeTest);

    assertVariablesWithWebhook(zeebeTest);
  }

  @Test
  void executeStandaloneA2aConnectorsWebhookWithToken() throws Exception {
    var token = "test-token-123";
    BpmnModelInstance bpmnModel = getBpmnModelWithNewId("A2A_Standalone_Token");

    ZeebeTest zeebeTest =
        createProcessInstance(
            bpmnModel,
            Map.of(
                "responseRetrievalMode",
                "webhook",
                "a2aServerUrl",
                wireMock.getHttpBaseUrl(),
                "webhookUrl",
                webhookUrl,
                "token",
                token));

    awaitInboundConnectorReady(zeebeTest, WEBHOOK_ELEMENT_ID);

    // Post working state - should NOT activate webhook
    postWithDelay(
        webhookUrl,
        extractTaskFromJsonRpc(testFileContent("travel-agent-response-working.json").get()),
        withDerivedHeaders(Map.of("X-A2A-Notification-Token", token)),
        100);

    // Post completed state with invalid token - should NOT activate webhook
    postWithDelay(
        webhookUrl,
        extractTaskFromJsonRpc(
            testFileContent("travel-agent-response-completed.json")
                .get()
                .replaceAll("ctx-001", "ctx-002")),
        withDerivedHeaders(Map.of("X-A2A-Notification-Token", "invalid-token")),
        300);

    // Post completed state - should activate webhook
    postWithDelay(
        webhookUrl,
        extractTaskFromJsonRpc(testFileContent("travel-agent-response-completed.json").get()),
        withDerivedHeaders(Map.of("X-A2A-Notification-Token", token)),
        500);

    awaitProcessCompletion(zeebeTest);

    assertVariablesWithWebhook(zeebeTest);

    WireMock.verify(
        postRequestedFor(urlPathEqualTo("/travel-agent"))
            .withRequestBody(WireMock.containing("SendMessage"))
            .withRequestBody(WireMock.containing(token)));
  }

  @Test
  void executeStandaloneA2aConnectorsWebhookWithBasicAuthentication() throws Exception {
    var authHeaders = Map.of("Authorization", "Basic dXNlcjE6cGFzczEyMw==");

    BpmnModelInstance bpmnModel = getBpmnModelWithNewId("A2A_Standalone_BasicAuth");
    configureBasicAuth(bpmnModel);

    ZeebeTest zeebeTest =
        createProcessInstance(
            bpmnModel,
            Map.of(
                "responseRetrievalMode",
                "webhook",
                "a2aServerUrl",
                wireMock.getHttpBaseUrl(),
                "webhookUrl",
                webhookUrl));

    awaitInboundConnectorReady(zeebeTest, WEBHOOK_ELEMENT_ID);

    // Post working state - should NOT activate webhook
    postWithDelay(
        webhookUrl,
        extractTaskFromJsonRpc(testFileContent("travel-agent-response-working.json").get()),
        withDerivedHeaders(authHeaders),
        100);

    // Post completed state with invalid credentials - should NOT activate webhook
    postWithDelay(
        webhookUrl,
        extractTaskFromJsonRpc(
            testFileContent("travel-agent-response-completed.json")
                .get()
                .replaceAll("ctx-001", "ctx-002")),
        withDerivedHeaders(Map.of("Authorization", "Basic dXNlcjI6cGFzczMyMQo=")),
        300);

    // Post completed state - should activate webhook
    postWithDelay(
        webhookUrl,
        extractTaskFromJsonRpc(testFileContent("travel-agent-response-completed.json").get()),
        withDerivedHeaders(authHeaders),
        500);

    awaitProcessCompletion(zeebeTest);

    assertVariablesWithWebhook(zeebeTest);
  }

  @Test
  void executeStandaloneA2aConnectorsWebhookWithHmacVerification() throws Exception {
    BpmnModelInstance bpmnModel = getBpmnModelWithNewId("A2A_Standalone_HMAC");
    configureHmacValidation(bpmnModel);

    ZeebeTest zeebeTest =
        createProcessInstance(
            bpmnModel,
            Map.of(
                "responseRetrievalMode",
                "webhook",
                "a2aServerUrl",
                wireMock.getHttpBaseUrl(),
                "webhookUrl",
                webhookUrl));

    awaitInboundConnectorReady(zeebeTest, WEBHOOK_ELEMENT_ID);

    // Post working state - should NOT activate webhook
    postWithDelay(
        webhookUrl,
        extractTaskFromJsonRpc(testFileContent("travel-agent-response-working.json").get()),
        withDerivedHeaders(
            Map.of(
                "X-HMAC-Signature",
                "4582851d52fbfb5d2f278006576b8a7a89d78609ceea1f5d1c00c3dbaff1e91d")),
        100);

    // Post completed state with invalid HMAC signature - should NOT activate webhook
    postWithDelay(
        webhookUrl,
        extractTaskFromJsonRpc(
            testFileContent("travel-agent-response-completed.json")
                .get()
                .replaceAll("ctx-001", "ctx-002")),
        withDerivedHeaders(
            Map.of(
                "X-HMAC-Signature",
                "4582851d52fbfb5d2f278006576b8a7a89d78609ceea1f5d1c00c3dbaff1e91d")),
        300);

    // Post completed state - should activate webhook
    postWithDelay(
        webhookUrl,
        extractTaskFromJsonRpc(testFileContent("travel-agent-response-completed.json").get()),
        withDerivedHeaders(
            Map.of(
                "X-HMAC-Signature",
                "a1225d90e8fabeab78c187110d21b716a48771fa15e973a43890010779a64e98")),
        500);

    awaitProcessCompletion(zeebeTest);

    assertVariablesWithWebhook(zeebeTest);
  }

  /**
   * The runtime derives the callback token and credentials from the webhook secret and the Webhook
   * ID, and the webhook accepts only these credentials. A header in {@code explicit} replaces the
   * derived one.
   */
  private static Map<String, String> withDerivedHeaders(Map<String, String> explicit) {
    final var credentials =
        new A2aWebhookCallbackSettings(null, WEBHOOK_SECRET).credentialsFor("test-webhook-id");
    final var headers = new java.util.HashMap<String, String>();
    headers.put("Authorization", "Basic " + credentials.basicCredentials());
    headers.put("X-A2A-Notification-Token", credentials.token());
    headers.putAll(explicit);
    return headers;
  }

  private void awaitInboundConnectorReady(ZeebeTest zeebeTest, String elementId) {
    TestUtil.awaitInboundConnectorReady(
        zeebeTest, elementId, importSchedulers, inboundConnectorTestHelper);
  }

  private BpmnModelInstance getBpmnModelWithNewId(String newProcessId) throws IOException {
    BpmnModelInstance bpmnModel = Bpmn.readModelFromStream(testProcess.getInputStream());
    Process process = bpmnModel.getModelElementsByType(Process.class).iterator().next();
    // So that the connector runtime replaces the already registered A2A webhook with a new one
    // for this process.
    process.setId(newProcessId);
    return bpmnModel;
  }

  private static void assertVariablesWithWebhook(ZeebeTest zeebeTest) {
    CamundaAssert.assertThat(zeebeTest.getProcessInstanceEvent())
        .hasVariableSatisfies(
            "travelAgentFetchCardResponse",
            A2aClientResponse.class,
            A2aStandaloneTests::assertAgentCard)
        .hasVariableSatisfies(
            "travelAgentWebhookResponse", A2aTask.class, A2aStandaloneTests::assertTask);
  }

  private static void assertTask(A2aTask task) {
    assertThat(task.status().state()).isEqualTo(A2aTaskStatus.TaskState.COMPLETED);
    assertThat(task.id()).isEqualTo("task-001");
    assertThat(task.contextId()).isEqualTo("ctx-001");
    assertThat(task.artifacts()).isNotEmpty();
    assertThat(task.history()).hasSize(3);
  }

  private static void assertAgentCard(A2aClientResponse response) {
    Assertions.assertThat(response.pollingData()).isNotNull();
    Assertions.assertThat(response.pollingData().id()).isNotBlank();

    Assertions.assertThat(response.result().kind()).isEqualTo("agentCard");
    Assertions.assertThat(response.result()).isInstanceOf(A2aAgentCard.class);
    var a2aAgentCard = (A2aAgentCard) response.result();
    assertThat(a2aAgentCard.skills()).isNotEmpty();
  }

  private static void configureBasicAuth(BpmnModelInstance bpmnModel) {
    IntermediateCatchEvent webhookCatchEvent = bpmnModel.getModelElementById(WEBHOOK_ELEMENT_ID);
    ZeebeProperties properties = webhookCatchEvent.getSingleExtensionElement(ZeebeProperties.class);
    properties.getProperties().stream()
        .filter(property -> "inbound.auth.type".equals(property.getName()))
        .findFirst()
        .get()
        .setValue("BASIC");
    ZeebeProperty username = bpmnModel.newInstance(ZeebeProperty.class);
    username.setName("inbound.auth.username");
    username.setValue("user1");
    ZeebeProperty password = bpmnModel.newInstance(ZeebeProperty.class);
    password.setName("inbound.auth.password");
    password.setValue("pass123");
    properties.addChildElement(username);
    properties.addChildElement(password);
  }

  private static void configureHmacValidation(BpmnModelInstance bpmnModel) {
    IntermediateCatchEvent webhookCatchEvent = bpmnModel.getModelElementById(WEBHOOK_ELEMENT_ID);
    ZeebeProperties properties = webhookCatchEvent.getSingleExtensionElement(ZeebeProperties.class);
    properties.getProperties().stream()
        .filter(property -> "inbound.shouldValidateHmac".equals(property.getName()))
        .findFirst()
        .get()
        .setValue("enabled");
    ZeebeProperty hmacSecret = bpmnModel.newInstance(ZeebeProperty.class);
    hmacSecret.setName("inbound.hmacSecret");
    hmacSecret.setValue("my-secret-key");
    properties.addChildElement(hmacSecret);
    ZeebeProperty hmacHeader = bpmnModel.newInstance(ZeebeProperty.class);
    hmacHeader.setName("inbound.hmacHeader");
    hmacHeader.setValue("X-HMAC-Signature");
    properties.addChildElement(hmacHeader);
    ZeebeProperty hmacAlgorithm = bpmnModel.newInstance(ZeebeProperty.class);
    hmacAlgorithm.setName("inbound.hmacAlgorithm");
    hmacAlgorithm.setValue("sha_256");
    properties.addChildElement(hmacAlgorithm);
  }

  private void setUpWireMockStubs() {
    stubFor(
        get(urlPathEqualTo("/.well-known/agent-card.json"))
            .willReturn(
                aResponse()
                    .withBody(
                        testFileContent("travel-agent-card.json")
                            .get()
                            .formatted(wireMock.getHttpBaseUrl()))));

    stubFor(
        post(urlPathEqualTo("/travel-agent"))
            .withRequestBody(WireMock.containing("SendMessage"))
            .willReturn(
                aResponse()
                    .withBody(testFileContent("travel-agent-response-submitted.json").get())));

    // The sender reads the task until the response timeout ends, and then the polling connector
    // reads it. The task stays working for the first reads, so that the timeout fallback runs.
    final var states = List.of(STARTED, "working-2", "working-3", "working-4", "complete-task");
    for (int i = 0; i < states.size() - 1; i++) {
      stubFor(
          post(urlPathEqualTo("/travel-agent"))
              .inScenario("polling")
              .whenScenarioStateIs(states.get(i))
              .withRequestBody(WireMock.containing("GetTask"))
              .willReturn(
                  aResponse().withBody(getTaskResponse("travel-agent-response-working.json")))
              .willSetStateTo(states.get(i + 1)));
    }

    stubFor(
        post(urlPathEqualTo("/travel-agent"))
            .inScenario("polling")
            .whenScenarioStateIs("complete-task")
            .withRequestBody(WireMock.containing("GetTask"))
            .willReturn(
                aResponse().withBody(getTaskResponse("travel-agent-response-completed.json"))));
  }

  // GetTask returns the bare Task as JSON-RPC result, SendMessage wraps it in a "task" field
  private String getTaskResponse(String fixture) {
    try {
      var root =
          (com.fasterxml.jackson.databind.node.ObjectNode)
              objectMapper.readTree(testFileContent(fixture).get());
      root.set("result", root.get("result").get("task"));
      return objectMapper.writeValueAsString(root);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private String extractTaskFromJsonRpc(String jsonRpcResponse) throws Exception {
    var root = objectMapper.readTree(jsonRpcResponse);
    return objectMapper.writeValueAsString(root.get("result"));
  }
}
