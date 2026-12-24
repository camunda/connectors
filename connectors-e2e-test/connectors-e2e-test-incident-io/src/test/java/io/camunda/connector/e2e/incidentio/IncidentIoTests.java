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
package io.camunda.connector.e2e.incidentio;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.havingExactly;
import static com.github.tomakehurst.wiremock.client.WireMock.jsonResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static io.camunda.process.test.api.CamundaAssert.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.camunda.client.CamundaClient;
import io.camunda.connector.e2e.BpmnFile;
import io.camunda.connector.e2e.ElementTemplate;
import io.camunda.connector.e2e.ZeebeTest;
import io.camunda.connector.e2e.app.TestConnectorRuntimeApplication;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.process.test.api.CamundaSpringProcessTest;
import io.camunda.zeebe.model.bpmn.Bpmn;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import io.camunda.zeebe.model.bpmn.builder.AbstractFlowNodeBuilder;
import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Applies the real incident.io element template to service tasks and runs them against a WireMock
 * stand-in for the incident.io API.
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
@SlowTest
class IncidentIoTests {

  private static final String ELEMENT_TEMPLATE_PATH =
      "../../connectors/incident-io/element-templates/incident-io-connector.json";
  private static final String API_KEY = "inline-api-key";
  private static final String INCIDENT_ID = "01FDAG4SAP5TYPT98WGR2N7W91";
  private static final String SEVERITY_ID = "01FH5TZRWMNAFB0DZ23FD1TV96";
  private static final String STATUS_ID = "01G0J1EXE7AXZ2C93K61WBPYEH";
  private static final String USER_ID = "01FCNDV6P870EA6S7TK1DSYDG0";

  @RegisterExtension
  static WireMockExtension wm =
      WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

  @TempDir File tempDir;

  @Autowired CamundaClient camundaClient;

  @Test
  void createIncidentLooksUpTheSeverityAndSendsOnlyTheFieldsThatAreSet() {
    wm.stubFor(
        incidentIo(get(urlEqualTo("/v1/severities")), API_KEY)
            .willReturn(
                okJson(
                    """
                    {"severities": [{"id": "other", "name": "Minor"}, {"id": "%s", "name": "Major"}]}
                    """
                        .formatted(SEVERITY_ID))));
    wm.stubFor(
        incidentIo(post(urlEqualTo("/v2/incidents")), API_KEY)
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "idempotency_key": "incident-4711",
                      "name": "Checkout is failing",
                      "severity_id": "%s",
                      "visibility": "public",
                      "mode": "test",
                      "custom_field_entries": [
                        {"custom_field_id": "cf-1", "values": [{"value_numeric": "4711"}]}
                      ]
                    }
                    """
                        .formatted(SEVERITY_ID)))
            .willReturn(
                okJson(
                    "{\"incident\": {\"id\": \"%s\", \"reference\": \"INC-123\"}}"
                        .formatted(INCIDENT_ID))));

    Map<String, ElementTemplate> tasks = new LinkedHashMap<>();
    tasks.put(
        "severities",
        template("list-severities")
            .property(
                "resultExpression",
                "={severity: response.body.severities[name = \"Major\"][1].id}"));
    tasks.put(
        "create",
        template("create-incident")
            .property("create-incident_idempotencyKey", "=\"incident-\" + string(orderId)")
            .property("create-incident_name", "Checkout is failing")
            .property("create-incident_severityId", "=severity")
            .property("create-incident_mode", "test")
            .property(
                "create-incident_customFieldEntries",
                "=[{custom_field_id: \"cf-1\", values: [{value_numeric: string(orderId)}]}]")
            .property("resultExpression", "={incidentId: response.body.incident.id}"));

    // Process variables named like the credential inputs and like empty fields must not be sent.
    var unrelated = Map.of("authentication", Map.of("type", "bearer", "token", "unrelated"));
    var test =
        run(
            tasks,
            Map.of(
                "orderId",
                4711,
                "summary",
                "leaked",
                "incidentStatusId",
                "leaked",
                "value",
                "leaked",
                "serviceAuthenticationConfiguration",
                unrelated,
                "authenticationConfiguration",
                unrelated));

    assertThat(test.getProcessInstanceEvent()).hasVariable("incidentId", INCIDENT_ID);
  }

  @Test
  void listIncidentsRepeatsTheFiltersInTheQueryStringAndGetIncidentTakesANumber() {
    wm.stubFor(
        incidentIo(get(urlPathEqualTo("/v2/incidents")), API_KEY)
            .withQueryParam("status_category[one_of]", havingExactly("triage", "live"))
            .withQueryParam("severity[one_of]", havingExactly("a b&c+d"))
            .withQueryParam("created_at[gte]", havingExactly("2026-01-01"))
            .withQueryParam("page_size", havingExactly("250"))
            .willReturn(
                okJson(
                    """
                    {"incidents": [{"id": "%s", "reference": "INC-123"}],
                     "pagination_meta": {"page_size": 250, "total_record_count": 1}}
                    """
                        .formatted(INCIDENT_ID))));
    wm.stubFor(
        incidentIo(get(urlEqualTo("/v2/incidents/123")), API_KEY)
            .willReturn(okJson("{\"incident\": {\"severity\": {\"name\": \"Major\"}}}")));

    Map<String, ElementTemplate> tasks = new LinkedHashMap<>();
    tasks.put(
        "list",
        template("list-incidents")
            .property("list-incidents_statusCategories", "=[\"triage\", \"live\"]")
            .property("list-incidents_severityIds", "=[\"a b&c+d\"]")
            .property("list-incidents_createdFrom", "=date(\"2026-01-01\")")
            .property("list-incidents_pageSize", "250")
            .property("resultExpression", "={ids: response.body.incidents.id}"));
    tasks.put(
        "get",
        template("get-incident")
            .property("get-incident_path_id", "=incidentNumber")
            .property("resultExpression", "={severity: response.body.incident.severity.name}"));

    var test =
        run(
            tasks,
            Map.of("incidentNumber", 123, "after", "leaked", "statusIds", List.of("leaked")));

    assertThat(test.getProcessInstanceEvent())
        .hasVariable("ids", List.of(INCIDENT_ID))
        .hasVariable("severity", "Major");
    // The brackets arrive encoded once, and the empty filters are not sent.
    assertThat(
            wm.getAllServeEvents().stream()
                .map(event -> event.getRequest().getUrl())
                .filter(url -> url.startsWith("/v2/incidents?")))
        .singleElement()
        .satisfies(url ->
            assertThat(url)
                .contains("status_category%5Bone_of%5D=triage")
                .doesNotContain("%25")
                .doesNotContain("leaked"));
  }

  @Test
  void updateIncidentAndPostUpdateWithTheReusableCredential() {
    wm.stubFor(
        incidentIo(get(urlEqualTo("/v1/incident_statuses")), "credential-key")
            .willReturn(
                okJson(
                    "{\"incident_statuses\": [{\"id\": \"%s\", \"name\": \"Fixing\"}]}"
                        .formatted(STATUS_ID))));
    wm.stubFor(
        incidentIo(
                post(urlEqualTo("/v2/incidents/" + INCIDENT_ID + "/actions/edit")),
                "credential-key")
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "incident": {"severity_id": "%s"},
                      "notify_incident_channel": false
                    }
                    """
                        .formatted(SEVERITY_ID)))
            .willReturn(okJson("{\"incident\": {\"id\": \"%s\"}}".formatted(INCIDENT_ID))));
    wm.stubFor(
        incidentIo(post(urlEqualTo("/v2/incident_updates")), "credential-key")
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "incident_id": "%s",
                      "idempotency_key": "4711",
                      "message": "Fix is on the way",
                      "to_incident_status_id": "%s"
                    }
                    """
                        .formatted(INCIDENT_ID, STATUS_ID)))
            .willReturn(jsonResponse("{\"incident_update\": {\"id\": \"update-1\"}}", 201)));

    Map<String, ElementTemplate> tasks = new LinkedHashMap<>();
    tasks.put(
        "statuses",
        credentialTemplate("list-incident-statuses")
            .property(
                "resultExpression",
                "={status: response.body.incident_statuses[name = \"Fixing\"][1].id}"));
    tasks.put(
        "update",
        credentialTemplate("update-incident")
            .property("update-incident_path_id", "=incident")
            .property("update-incident_severityId", SEVERITY_ID)
            .property("update-incident_notifyIncidentChannel", "false"));
    tasks.put(
        "post",
        credentialTemplate("post-incident-update")
            .property("post-incident-update_incidentId", "=incident")
            .property("post-incident-update_idempotencyKey", "=orderId")
            .property("post-incident-update_message", "Fix is on the way")
            .property("post-incident-update_toIncidentStatusId", "=status")
            .property("resultExpression", "={updateId: response.body.incident_update.id}"));

    // Update incident sends only the fields that are set, not process variables of the same name.
    var test =
        run(
            tasks,
            Map.of(
                "incident", INCIDENT_ID, "orderId", 4711, "name", "leaked", "toSeverityId", "x"));

    assertThat(test.getProcessInstanceEvent()).hasVariable("updateId", "update-1");
  }

  @Test
  void findUsersThenPageThemAndCheckTheEscalation() {
    wm.stubFor(
        incidentIo(get(urlPathEqualTo("/v2/users")), API_KEY)
            .withQueryParam("email", havingExactly("ada+oncall@example.com"))
            .willReturn(okJson("{\"users\": [{\"id\": \"%s\"}]}".formatted(USER_ID))));
    wm.stubFor(
        incidentIo(post(urlEqualTo("/v3/escalations")), API_KEY)
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "idempotency_key": "page-4711",
                      "title": "Checkout is failing",
                      "user_ids": ["%s"]
                    }
                    """
                        .formatted(USER_ID)))
            .willReturn(jsonResponse("{\"escalation\": {\"id\": \"esc-1\"}}", 201)));
    wm.stubFor(
        incidentIo(get(urlEqualTo("/v3/escalations/esc-1")), API_KEY)
            .willReturn(okJson("{\"escalation\": {\"id\": \"esc-1\", \"status\": \"acked\"}}")));

    Map<String, ElementTemplate> tasks = new LinkedHashMap<>();
    tasks.put(
        "find",
        template("find-users")
            .property("find-users_email", "=responder")
            .property("resultExpression", "={foundUsers: response.body.users.id}"));
    tasks.put(
        "escalate",
        template("create-escalation")
            .property("create-escalation_idempotencyKey", "=\"page-4711\"")
            .property("create-escalation_title", "Checkout is failing")
            .property("create-escalation_escalationTarget", "users")
            .property("create-escalation_userIds", "=foundUsers")
            .property("resultExpression", "={escalation: response.body.escalation.id}"));
    tasks.put(
        "check",
        template("get-escalation")
            .property("get-escalation_path_id", "=escalation")
            .property("resultExpression", "={status: response.body.escalation.status}"));

    // The hidden escalation path field must not read the process variable of its name.
    var test =
        run(tasks, Map.of("responder", "ada+oncall@example.com", "escalationPathId", "leaked"));

    assertThat(test.getProcessInstanceEvent()).hasVariable("status", "acked");
  }

  @Test
  void attachResourcesAndCreateAFollowUp() {
    wm.stubFor(
        incidentIo(post(urlEqualTo("/v1/incident_attachments")), API_KEY)
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "incident_id": "%s",
                      "resource": {
                        "resource_type": "arbitrary_url",
                        "url": "https://example.com/orders/4711",
                        "title": "Order 4711"
                      }
                    }
                    """
                        .formatted(INCIDENT_ID)))
            .willReturn(jsonResponse("{\"incident_attachment\": {\"id\": \"link-1\"}}", 201)));
    wm.stubFor(
        incidentIo(post(urlEqualTo("/v1/incident_attachments")), API_KEY)
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "incident_id": "%s",
                      "resource": {"resource_type": "jira_issue", "external_id": "10042"}
                    }
                    """
                        .formatted(INCIDENT_ID)))
            .willReturn(jsonResponse("{\"incident_attachment\": {\"id\": \"jira-1\"}}", 201)));
    wm.stubFor(
        incidentIo(post(urlEqualTo("/v3/follow_ups")), API_KEY)
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "incident_id": "%s",
                      "title": "Add an alert",
                      "assignee_id": "%s"
                    }
                    """
                        .formatted(INCIDENT_ID, USER_ID)))
            .willReturn(jsonResponse("{\"follow_up\": {\"id\": \"follow-up-1\"}}", 201)));

    Map<String, ElementTemplate> tasks = new LinkedHashMap<>();
    tasks.put(
        "attachLink",
        template("attach-resource")
            .property("attach-resource_incidentId", INCIDENT_ID)
            .property("attach-resource_resourceUrl", "https://example.com/orders/4711")
            .property("attach-resource_title", "Order 4711")
            .property("resultExpression", "={linkId: response.body.incident_attachment.id}"));
    tasks.put(
        "attachIssue",
        template("attach-resource")
            .property("attach-resource_incidentId", INCIDENT_ID)
            .property("attach-resource_resourceType", "jira_issue")
            .property("attach-resource_referenceType", "external_id")
            .property("attach-resource_externalId", "10042")
            .property("resultExpression", "={issueId: response.body.incident_attachment.id}"));
    tasks.put(
        "followUp",
        template("create-follow-up")
            .property("create-follow-up_incidentId", INCIDENT_ID)
            .property("create-follow-up_title", "Add an alert")
            .property("create-follow-up_assigneeId", USER_ID)
            .property("resultExpression", "={followUpId: response.body.follow_up.id}"));

    var test = run(tasks, Map.of("resourceUrl", "leaked", "title", "leaked", "emoji", "leaked"));

    assertThat(test.getProcessInstanceEvent())
        .hasVariable("linkId", "link-1")
        .hasVariable("issueId", "jira-1")
        .hasVariable("followUpId", "follow-up-1");
  }

  @Test
  void aFailedFollowUpRaisesAnIncidentWithoutARetry() {
    wm.stubFor(
        incidentIo(post(urlEqualTo("/v3/follow_ups")), API_KEY)
            .willReturn(
                aResponse()
                    .withStatus(422)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        """
                        {"type": "validation_error", "status": 422,
                         "errors": [{"code": "invalid", "message": "Incident not found"}]}
                        """)));

    Map<String, ElementTemplate> tasks =
        Map.of(
            "followUp",
            template("create-follow-up")
                .property("create-follow-up_incidentId", INCIDENT_ID)
                .property("create-follow-up_title", "Add an alert"));

    ZeebeTest.with(camundaClient).deploy(process(tasks)).createInstance().waitForActiveIncidents();

    wm.verify(1, postRequestedFor(urlEqualTo("/v3/follow_ups")));
  }

  @Test
  void findUsersWithoutAnAddressFailsInsteadOfListingAllUsers() {
    wm.stubFor(get(urlPathEqualTo("/v2/users")).willReturn(okJson("{\"users\": []}")));

    // The process variable does not exist, so the expression gives null.
    Map<String, ElementTemplate> tasks =
        Map.of(
            "find",
            template("find-users")
                .property("find-users_email", "=responder")
                .property("retryCount", "0"));

    ZeebeTest test =
        ZeebeTest.with(camundaClient)
            .deploy(process(tasks))
            .createInstance()
            .waitForActiveIncidents();

    long processInstanceKey = test.getProcessInstanceEvent().getProcessInstanceKey();
    assertThat(
            camundaClient
                .newIncidentSearchRequest()
                .filter(f -> f.processInstanceKey(processInstanceKey))
                .send()
                .join()
                .items())
        .singleElement()
        .satisfies(
            incident ->
                // The end of the message: the start quotes the expression, which has the text too.
                assertThat(incident.getErrorMessage())
                    .contains("': Find users needs an email address"));
    assertThat(wm.getAllServeEvents()).isEmpty();
  }

  /** Matches what every incident.io call must send: the API key as a bearer token. */
  private static MappingBuilder incidentIo(MappingBuilder request, String apiKey) {
    return request.withHeader("Authorization", equalTo("Bearer " + apiKey));
  }

  /** Points the hidden base URL at WireMock and authenticates with the inline API key. */
  private ElementTemplate template(String operationId) {
    return ElementTemplate.from(ELEMENT_TEMPLATE_PATH)
        .property("operationId", operationId)
        .property("baseUrl", wm.baseUrl())
        .property("authentication.token", API_KEY);
  }

  /** Points the hidden base URL at WireMock and authenticates with a reusable credential. */
  private ElementTemplate credentialTemplate(String operationId) {
    return ElementTemplate.from(ELEMENT_TEMPLATE_PATH)
        .property("operationId", operationId)
        .property("baseUrl", wm.baseUrl())
        .property(
            "serviceAuthenticationConfiguration",
            "={authentication: {type: \"bearer\", token: \"credential-key\"}}");
  }

  /** A process with one service task per entry, in order, each with its template applied. */
  private BpmnModelInstance process(Map<String, ElementTemplate> tasks) {
    AbstractFlowNodeBuilder<?, ?> builder = Bpmn.createProcess().executable().startEvent();
    for (String taskId : tasks.keySet()) {
      builder = builder.serviceTask(taskId);
    }
    BpmnModelInstance model = builder.endEvent().done();
    for (var task : tasks.entrySet()) {
      String taskId = task.getKey();
      File template = task.getValue().writeTo(new File(tempDir, taskId + ".json"));
      model =
          new BpmnFile(model)
              .writeToFile(new File(tempDir, taskId + ".bpmn"))
              .apply(template, taskId, new File(tempDir, taskId + "-applied.bpmn"));
    }
    return model;
  }

  private ZeebeTest run(Map<String, ElementTemplate> tasks, Map<String, Object> variables) {
    return ZeebeTest.with(camundaClient)
        .deploy(process(tasks))
        .createInstance(variables)
        .waitForProcessCompletion();
  }
}
