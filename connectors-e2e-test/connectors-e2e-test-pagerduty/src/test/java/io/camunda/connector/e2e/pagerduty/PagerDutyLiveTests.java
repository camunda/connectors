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
package io.camunda.connector.e2e.pagerduty;

import static io.camunda.process.test.api.CamundaAssert.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.client.CamundaClient;
import io.camunda.connector.e2e.BpmnFile;
import io.camunda.connector.e2e.ElementTemplate;
import io.camunda.connector.e2e.ZeebeTest;
import io.camunda.connector.e2e.app.TestConnectorRuntimeApplication;
import io.camunda.process.test.api.CamundaSpringProcessTest;
import io.camunda.zeebe.model.bpmn.Bpmn;
import java.io.File;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Runs the real PagerDuty element template against the live PagerDuty API. Skipped unless {@code
 * PAGERDUTY_API_KEY} is set: it opens a low-urgency incident on {@code PAGERDUTY_SERVICE_ID}, works
 * it through every operation and resolves it.
 *
 * <p>Environment: {@code PAGERDUTY_API_KEY} (the key only, without {@code Token token=}), {@code
 * PAGERDUTY_FROM} (email of a user on the account), {@code PAGERDUTY_REGION} ({@code us} or {@code
 * eu}), {@code PAGERDUTY_SERVICE_ID} and {@code PAGERDUTY_RESPONDER_POLICY_ID}.
 *
 * <p>The responder request pages everyone on {@code PAGERDUTY_RESPONDER_POLICY_ID} with their
 * high-urgency notification rules, whatever the incident's urgency. Use a sandbox escalation policy
 * that pages only you.
 */
@SpringBootTest(
    classes = {TestConnectorRuntimeApplication.class},
    properties = {
      "spring.main.allow-bean-definition-overriding=true",
      "camunda.connector.webhook.enabled=false",
      "camunda.connector.polling.enabled=false"
    },
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@CamundaSpringProcessTest
@EnabledIfEnvironmentVariable(named = "PAGERDUTY_API_KEY", matches = ".+")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PagerDutyLiveTests {

  private static final String ELEMENT_TEMPLATE_PATH =
      "../../connectors/pagerduty/element-templates/pagerduty-connector.json";
  private static final String API_KEY = "Token token=" + System.getenv("PAGERDUTY_API_KEY");
  private static final String FROM = System.getenv("PAGERDUTY_FROM");
  private static final String REGION = System.getenv().getOrDefault("PAGERDUTY_REGION", "us");
  private static final String SERVICE_ID = System.getenv("PAGERDUTY_SERVICE_ID");
  private static final String RESPONDER_POLICY_ID = System.getenv("PAGERDUTY_RESPONDER_POLICY_ID");
  private static final String BASE_URL =
      "eu".equals(REGION) ? "https://api.eu.pagerduty.com" : "https://api.pagerduty.com";
  private static final String INCIDENT_KEY = "camunda-live-" + System.currentTimeMillis();
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final HttpClient HTTP = HttpClient.newHttpClient();

  private static String incidentId;
  private static String userId;
  private static String serviceEscalationPolicyId;

  @Autowired CamundaClient camundaClient;

  @BeforeAll
  static void discoverAccount() throws Exception {
    userId =
        pagerDuty("GET", "/users?query=" + URLEncoder.encode(FROM, StandardCharsets.UTF_8), null)
            .at("/users/0/id")
            .asText();
    serviceEscalationPolicyId =
        pagerDuty("GET", "/services/" + SERVICE_ID, null)
            .at("/service/escalation_policy/id")
            .asText();
    assertThat(userId).as("user with email PAGERDUTY_FROM").isNotBlank();
    assertThat(RESPONDER_POLICY_ID).as("PAGERDUTY_RESPONDER_POLICY_ID").isNotBlank();
  }

  @AfterAll
  static void resolveTheIncident() throws Exception {
    // A test can fail after PagerDuty opened the incident but before its ID was read, so find the
    // open incidents by the test's unique incident key too.
    Set<String> open = new HashSet<>();
    if (incidentId != null
        && !"resolved"
            .equals(
                pagerDuty("GET", "/incidents/" + incidentId, null)
                    .at("/incident/status")
                    .asText())) {
      open.add(incidentId);
    }
    for (JsonNode incident :
        pagerDuty(
                "GET",
                "/incidents?date_range=all&statuses%5B%5D=triggered&statuses%5B%5D=acknowledged"
                    + "&service_ids%5B%5D="
                    + SERVICE_ID
                    + "&incident_key="
                    + URLEncoder.encode(INCIDENT_KEY, StandardCharsets.UTF_8),
                null)
            .at("/incidents")) {
      open.add(incident.path("id").asText());
    }
    for (String id : open) {
      pagerDuty(
          "PUT",
          "/incidents/" + id,
          "{\"incident\": {\"type\": \"incident_reference\", \"status\": \"resolved\"}}");
    }
  }

  @Test
  @Order(1)
  void createIncident() {
    var test =
        run(
            "createIncident",
            inline("createIncident")
                .property("createIncident_fromEmail", FROM)
                .property("createIncident_serviceId", SERVICE_ID)
                .property("createIncident_title", "Camunda connector live test")
                .property("createIncident_urgency", "low")
                .property("createIncident_details", "Opened by PagerDutyLiveTests.")
                .property("createIncident_incidentKey", INCIDENT_KEY)
                .property(
                    "resultExpression",
                    "={incidentId: response.body.incident.id,"
                        + " status: response.body.incident.status,"
                        + " incidentKey: response.body.incident.incident_key}"),
            Map.of());

    AtomicReference<String> id = new AtomicReference<>();
    assertThat(test.getProcessInstanceEvent())
        .hasVariable("status", "triggered")
        .hasVariable("incidentKey", INCIDENT_KEY)
        .hasVariableSatisfies("incidentId", String.class, id::set);
    incidentId = id.get();
  }

  @Test
  @Order(2)
  void aSecondIncidentWithTheSameKeyIsRejected() {
    File template =
        inline("createIncident")
            .property("createIncident_fromEmail", FROM)
            .property("createIncident_serviceId", SERVICE_ID)
            .property("createIncident_title", "Camunda connector live test duplicate")
            .property("createIncident_urgency", "low")
            .property("createIncident_incidentKey", INCIDENT_KEY)
            .writeTo(tempFile("duplicate.json"));

    ZeebeTest.with(camundaClient)
        .deploy(apply(template, "duplicate"))
        .createInstance()
        .waitForActiveIncidents();
  }

  @Test
  @Order(3)
  void getIncidentWithTheCredential() {
    var test =
        run(
            "getIncident",
            credential("getIncident")
                .property("getIncident_path_id", incidentId)
                .property(
                    "resultExpression",
                    "={status: response.body.incident.status,"
                        + " urgency: response.body.incident.urgency}"),
            Map.of());

    assertThat(test.getProcessInstanceEvent())
        .hasVariable("status", "triggered")
        .hasVariable("urgency", "low");
  }

  @Test
  @Order(4)
  void listIncidentsFindsItByStatusServiceAndKey() {
    var test =
        run(
            "listIncidents",
            inline("listIncidents")
                .property("listIncidents_statuses", "=[\"triggered\", \"acknowledged\"]")
                .property("listIncidents_serviceIds", "=[serviceId]")
                .property("listIncidents_incidentKey", INCIDENT_KEY)
                .property("listIncidents_dateRange", "all")
                .property("listIncidents_limit", "10")
                .property("resultExpression", "={ids: response.body.incidents.id}"),
            Map.of("serviceId", SERVICE_ID));

    assertThat(test.getProcessInstanceEvent()).hasVariable("ids", List.of(incidentId));
  }

  @Test
  @Order(5)
  void updateIncidentAcknowledges() {
    var test =
        run(
            "acknowledge",
            inline("updateIncident")
                .property("updateIncident_path_id", incidentId)
                .property("updateIncident_fromEmail", FROM)
                .property("updateIncident_status", "acknowledged")
                .property(
                    "resultExpression", "={updatedIncidentStatus: response.body.incident.status}"),
            Map.of());

    assertThat(test.getProcessInstanceEvent()).hasVariable("updatedIncidentStatus", "acknowledged");
  }

  @Test
  @Order(6)
  void addIncidentNote() {
    var test =
        run(
            "note",
            credential("createIncidentNote")
                .property("createIncidentNote_path_id", incidentId)
                .property("createIncidentNote_fromEmail", FROM)
                .property("createIncidentNote_note", "Step 6 of the Camunda live test")
                .property("resultExpression", "={content: response.body.note.content}"),
            Map.of());

    assertThat(test.getProcessInstanceEvent())
        .hasVariable("content", "Step 6 of the Camunda live test");
  }

  @Test
  @Order(7)
  void postStatusUpdate() {
    var test =
        run(
            "statusUpdate",
            inline("createIncidentStatusUpdate")
                .property("createIncidentStatusUpdate_path_id", incidentId)
                .property("createIncidentStatusUpdate_fromEmail", FROM)
                .property("createIncidentStatusUpdate_message", "Camunda live test in progress")
                .property("resultExpression", "={message: response.body.status_update.message}"),
            Map.of());

    assertThat(test.getProcessInstanceEvent())
        .hasVariable("message", "Camunda live test in progress");
  }

  @Test
  @Order(8)
  void requestResponders() {
    var test =
        run(
            "responders",
            inline("createIncidentResponderRequest")
                .property("createIncidentResponderRequest_path_id", incidentId)
                .property("createIncidentResponderRequest_requesterId", userId)
                .property("createIncidentResponderRequest_message", "Camunda live test")
                .property(
                    "createIncidentResponderRequest_responderEscalationPolicyIds",
                    "=[\"" + RESPONDER_POLICY_ID + "\"]")
                .property(
                    "resultExpression",
                    "={targets: response.body.responder_request.responder_request_targets}"),
            Map.of());

    assertThat(test.getProcessInstanceEvent()).hasVariableNames("targets");
  }

  @Test
  @Order(9)
  void listOnCallsFindsWhoIsOnCallForTheServicesPolicy() {
    var test =
        run(
            "onCalls",
            inline("listOnCalls")
                .property(
                    "listOnCalls_escalationPolicyIds", "=[\"" + serviceEscalationPolicyId + "\"]")
                .property("listOnCalls_earliest", "true")
                .property("resultExpression", "={onCallUserIds: response.body.oncalls.user.id}"),
            Map.of());

    // Not "userIds": that is an input of the task, so Zeebe would keep the result in the task's
    // local scope and drop it when the task completes.
    assertThat(test.getProcessInstanceEvent())
        .hasVariableSatisfies(
            "onCallUserIds",
            List.class,
            ids -> assertThat(ids).isNotEmpty().allMatch(i -> i != null));
  }

  @Test
  @Order(10)
  void updateIncidentResolves() {
    var test =
        run(
            "resolve",
            credential("updateIncident")
                .property("updateIncident_path_id", incidentId)
                .property("updateIncident_fromEmail", FROM)
                .property("updateIncident_status", "resolved")
                .property("updateIncident_resolution", "Resolved by the Camunda live test")
                .property(
                    "resultExpression", "={updatedIncidentStatus: response.body.incident.status}"),
            Map.of());

    assertThat(test.getProcessInstanceEvent()).hasVariable("updatedIncidentStatus", "resolved");
  }

  private ElementTemplate inline(String operationId) {
    return ElementTemplate.from(ELEMENT_TEMPLATE_PATH)
        .property("operationId", operationId)
        .property("region", REGION)
        .property("authentication.value", API_KEY);
  }

  private ElementTemplate credential(String operationId) {
    return ElementTemplate.from(ELEMENT_TEMPLATE_PATH)
        .property("operationId", operationId)
        .property(
            "serviceAuthenticationConfiguration",
            ("={baseUrl: \"%s\", authentication: {type: \"apiKey\", apiKeyLocation: \"headers\","
                    + " name: \"Authorization\", value: \"%s\"}}")
                .formatted(BASE_URL, API_KEY));
  }

  private ZeebeTest run(String taskId, ElementTemplate template, Map<String, Object> variables) {
    File file = template.writeTo(tempFile(taskId + ".json"));
    return ZeebeTest.with(camundaClient)
        .deploy(apply(file, taskId))
        .createInstance(variables)
        .waitForProcessCompletion();
  }

  private io.camunda.zeebe.model.bpmn.BpmnModelInstance apply(File template, String taskId) {
    var model =
        Bpmn.createProcess(taskId + "Process")
            .executable()
            .startEvent()
            .serviceTask(taskId)
            .endEvent()
            .done();
    return new BpmnFile(model)
        .writeToFile(tempFile(taskId + ".bpmn"))
        .apply(template, taskId, tempFile(taskId + "-applied.bpmn"));
  }

  private static File tempFile(String name) {
    try {
      return Files.createTempDirectory("pagerduty-live").resolve(name).toFile();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static JsonNode pagerDuty(String method, String path, String body) throws Exception {
    var request =
        HttpRequest.newBuilder(URI.create(BASE_URL + path))
            .header("Authorization", API_KEY)
            .header("Accept", "application/vnd.pagerduty+json;version=2")
            .header("Content-Type", "application/json")
            .header("From", FROM)
            .method(
                method,
                body == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body))
            .build();
    HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    if (response.statusCode() >= 300) {
      throw new IllegalStateException(method + " " + path + ": " + response.body());
    }
    return MAPPER.readTree(response.body());
  }
}
