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

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.havingExactly;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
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
import java.io.File;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Applies the real PagerDuty element template to service tasks and runs them against a WireMock
 * stand-in for the PagerDuty API.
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
class PagerDutyTests {

  private static final String ELEMENT_TEMPLATE_PATH =
      "../../connectors/pagerduty/element-templates/pagerduty-connector.json";
  private static final String API_KEY = "Token token=inline-key";
  private static final String CREDENTIAL_KEY = "Token token=credential-key";
  private static final String FROM = "oncall-bot@example.com";
  private static final String INCIDENT_ID = "Q2LMA8KXL3DEQ5";
  private static final String SERVICE_ID = "PWIXJZS";

  @RegisterExtension
  static WireMockExtension wm =
      WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

  @TempDir File tempDir;

  @Autowired CamundaClient camundaClient;

  @Test
  void createIncidentOpensAnIncidentWithTheIncidentKey() {
    wm.stubFor(
        pagerDuty(post(urlPathEqualTo("/incidents")), API_KEY)
            .withHeader("From", equalTo(FROM))
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "incident": {
                        "type": "incident",
                        "title": "Order 4711 failed",
                        "service": {"id": "%s", "type": "service_reference"},
                        "urgency": "high",
                        "incident_key": "order-4711"
                      }
                    }\
                    """
                        .formatted(SERVICE_ID)))
            .willReturn(
                okJson(
                    "{\"incident\": {\"id\": \"%s\", \"status\": \"triggered\"}}"
                        .formatted(INCIDENT_ID))));

    File createIncident =
        template("createIncident")
            .property("createIncident_fromEmail", FROM)
            .property("createIncident_serviceId", SERVICE_ID)
            .property("createIncident_title", "=\"Order \" + orderId + \" failed\"")
            .property("createIncident_urgency", "high")
            .property("createIncident_incidentKey", "=\"order-\" + orderId")
            .property("resultExpression", "={incidentId: response.body.incident.id}")
            .writeTo(new File(tempDir, "create.json"));

    // Process variables named like the credential inputs, relativeUrl and the empty fields must not
    // be sent.
    var test =
        run(
            apply(singleTask("createIncident"), createIncident, "createIncident"),
            Map.of(
                "orderId",
                "4711",
                "relativeUrl",
                "no-leading-slash",
                "details",
                "leaked details",
                "assigneeIds",
                List.of("PLEAKED"),
                "serviceAuthenticationConfiguration",
                Map.of(
                    "authentication",
                    Map.of(
                        "type",
                        "apiKey",
                        "apiKeyLocation",
                        "headers",
                        "name",
                        "Authorization",
                        "value",
                        "Token token=unrelated")),
                "authenticationConfiguration",
                Map.of(
                    "url",
                    "https://example.com",
                    "authentication",
                    Map.of("type", "bearer", "token", "unrelated-token"))));

    assertThat(test.getProcessInstanceEvent()).hasVariable("incidentId", INCIDENT_ID);
  }

  @Test
  void listIncidentsFindsOpenIncidentsThatUpdateIncidentAcknowledges() {
    wm.stubFor(
        pagerDuty(get(urlPathEqualTo("/incidents")), CREDENTIAL_KEY)
            // Repeated once per value.
            .withQueryParam("statuses[]", havingExactly("triggered", "acknowledged"))
            .withQueryParam("service_ids[]", havingExactly(SERVICE_ID))
            .withQueryParam("date_range", equalTo("all"))
            .withQueryParam("team_ids[]", absent())
            .withQueryParam("limit", absent())
            .willReturn(
                okJson(
                    """
                    {"incidents": [{"id": "%s", "status": "triggered"}], "more": false}
                    """
                        .formatted(INCIDENT_ID))));
    wm.stubFor(
        pagerDuty(put(urlPathEqualTo("/incidents/" + INCIDENT_ID)), CREDENTIAL_KEY)
            .withHeader("From", equalTo(FROM))
            .withRequestBody(
                equalToJson(
                    """
                    {"incident": {"type": "incident_reference", "status": "acknowledged"}}
                    """))
            .willReturn(
                okJson(
                    "{\"incident\": {\"id\": \"%s\", \"status\": \"acknowledged\"}}"
                        .formatted(INCIDENT_ID))));

    File list =
        credentialTemplate("listIncidents")
            .property("listIncidents_statuses", "=[\"triggered\", \"acknowledged\"]")
            .property("listIncidents_serviceIds", "=[serviceId]")
            .property("listIncidents_dateRange", "all")
            .property("resultExpression", "={incidentId: response.body.incidents[1].id}")
            .writeTo(new File(tempDir, "list.json"));
    File update =
        credentialTemplate("updateIncident")
            .property("updateIncident_path_id", "=incidentId")
            .property("updateIncident_fromEmail", FROM)
            .property("updateIncident_status", "acknowledged")
            .property("resultExpression", "={updatedIncidentStatus: response.body.incident.status}")
            .writeTo(new File(tempDir, "update.json"));

    BpmnModelInstance model =
        Bpmn.createProcess()
            .executable()
            .startEvent()
            .serviceTask("list")
            .serviceTask("update")
            .endEvent()
            .done();
    model = apply(model, list, "list");
    model = apply(model, update, "update");

    // Process variables named like the empty filters and fields, the URL and the inline
    // authentication must not be sent or fail the request.
    var test =
        run(
            model,
            Map.of(
                "serviceId",
                SERVICE_ID,
                "authentication",
                "not an authentication object",
                "teamIds",
                List.of("PLEAKED"),
                "limit",
                "99",
                "url",
                "https://example.com",
                "resolution",
                "leaked"));

    assertThat(test.getProcessInstanceEvent())
        .hasVariable("incidentId", INCIDENT_ID)
        .hasVariable("updatedIncidentStatus", "acknowledged");
  }

  @Test
  void noteStatusUpdateAndResponderRequestLogTheProcessOnTheIncident() {
    wm.stubFor(
        pagerDuty(post(urlPathEqualTo("/incidents/" + INCIDENT_ID + "/notes")), CREDENTIAL_KEY)
            .withHeader("From", equalTo(FROM))
            .withRequestBody(equalToJson("{\"note\": {\"content\": \"Rollback started\"}}"))
            .willReturn(okJson("{\"note\": {\"id\": \"PWL7QXS\"}}")));
    wm.stubFor(
        pagerDuty(
                post(urlPathEqualTo("/incidents/" + INCIDENT_ID + "/status_updates")),
                CREDENTIAL_KEY)
            .withHeader("From", equalTo(FROM))
            .withRequestBody(equalToJson("{\"message\": \"Rollback in progress\"}"))
            .willReturn(okJson("{\"status_update\": {\"id\": \"PFCVPS0\"}}")));
    wm.stubFor(
        pagerDuty(
                post(urlPathEqualTo("/incidents/" + INCIDENT_ID + "/responder_requests")),
                CREDENTIAL_KEY)
            .withHeader("From", absent())
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "requester_id": "PL1JMK5",
                      "message": "Join the bridge",
                      "responder_request_targets": [
                        {"responder_request_target": {"id": "PJ25ZYX", "type": "user_reference"}},
                        {"responder_request_target": {"id": "PT20YPA", "type": "escalation_policy_reference"}}
                      ]
                    }\
                    """))
            .willReturn(okJson("{\"responder_request\": {\"message\": \"Join the bridge\"}}")));

    File note =
        credentialTemplate("createIncidentNote")
            .property("createIncidentNote_path_id", INCIDENT_ID)
            .property("createIncidentNote_fromEmail", FROM)
            .property("createIncidentNote_note", "Rollback started")
            .writeTo(new File(tempDir, "note.json"));
    File statusUpdate =
        credentialTemplate("createIncidentStatusUpdate")
            .property("createIncidentStatusUpdate_path_id", INCIDENT_ID)
            .property("createIncidentStatusUpdate_fromEmail", FROM)
            .property("createIncidentStatusUpdate_message", "Rollback in progress")
            .writeTo(new File(tempDir, "status.json"));
    File responders =
        credentialTemplate("createIncidentResponderRequest")
            .property("createIncidentResponderRequest_path_id", INCIDENT_ID)
            .property("createIncidentResponderRequest_requesterId", "PL1JMK5")
            .property("createIncidentResponderRequest_message", "Join the bridge")
            .property("createIncidentResponderRequest_responderUserIds", "=[\"PJ25ZYX\"]")
            .property(
                "createIncidentResponderRequest_responderEscalationPolicyIds", "=[\"PT20YPA\"]")
            .property("resultExpression", "={requested: response.body.responder_request.message}")
            .writeTo(new File(tempDir, "responders.json"));

    BpmnModelInstance model =
        Bpmn.createProcess()
            .executable()
            .startEvent()
            .serviceTask("note")
            .serviceTask("statusUpdate")
            .serviceTask("responders")
            .endEvent()
            .done();
    model = apply(model, note, "note");
    model = apply(model, statusUpdate, "statusUpdate");
    model = apply(model, responders, "responders");

    // Process variables named like the empty email fields must not be sent.
    var test = run(model, Map.of("subject", "leaked", "htmlMessage", "leaked"));

    assertThat(test.getProcessInstanceEvent()).hasVariable("requested", "Join the bridge");
  }

  @Test
  void getIncidentAndListOnCallsRead() {
    wm.stubFor(
        pagerDuty(get(urlPathEqualTo("/incidents/" + INCIDENT_ID)), API_KEY)
            .willReturn(
                okJson(
                    "{\"incident\": {\"id\": \"%s\", \"status\": \"resolved\"}}"
                        .formatted(INCIDENT_ID))));
    wm.stubFor(
        pagerDuty(get(urlPathEqualTo("/oncalls")), API_KEY)
            .withQueryParam("schedule_ids[]", havingExactly("PI7DH85"))
            .withQueryParam("earliest", equalTo("true"))
            // The REST connector encodes the + in Since.
            .withQueryParam("since", equalTo("2026-12-01T09:00:00+01:00"))
            .willReturn(
                okJson(
                    """
                    {"oncalls": [{"user": {"id": "PXPGF42", "summary": "Ada"}}], "more": false}
                    """)));

    File getIncident =
        template("getIncident")
            .property("getIncident_path_id", INCIDENT_ID)
            .property("resultExpression", "={status: response.body.incident.status}")
            .writeTo(new File(tempDir, "get.json"));
    File onCalls =
        template("listOnCalls")
            .property("listOnCalls_scheduleIds", "=[\"PI7DH85\"]")
            .property("listOnCalls_since", "2026-12-01T09:00:00+01:00")
            .property("listOnCalls_earliest", "true")
            .property("resultExpression", "={onCall: response.body.oncalls[1].user.summary}")
            .writeTo(new File(tempDir, "oncalls.json"));

    BpmnModelInstance model =
        Bpmn.createProcess()
            .executable()
            .startEvent()
            .serviceTask("getIncident")
            .serviceTask("onCalls")
            .endEvent()
            .done();
    model = apply(model, getIncident, "getIncident");
    model = apply(model, onCalls, "onCalls");

    var test = run(model, Map.of());

    assertThat(test.getProcessInstanceEvent())
        .hasVariable("status", "resolved")
        .hasVariable("onCall", "Ada");
    var getRequest =
        wm.getAllServeEvents().stream()
            .map(e -> e.getRequest())
            .filter(r -> r.getUrl().startsWith("/incidents/"))
            .findFirst()
            .orElseThrow();
    assertThat(getRequest.getQueryParams()).isEmpty();
  }

  @Test
  void aRejectedApiKeyRaisesAnIncident() {
    wm.stubFor(
        get(urlPathEqualTo("/incidents/" + INCIDENT_ID))
            .willReturn(
                aResponse()
                    .withStatus(401)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"error\": {\"message\": \"Unauthorized\", \"code\": 2006}}")));

    File getIncident =
        template("getIncident")
            .property("getIncident_path_id", INCIDENT_ID)
            .writeTo(new File(tempDir, "unauthorized.json"));

    ZeebeTest.with(camundaClient)
        .deploy(apply(singleTask("getIncident"), getIncident, "getIncident"))
        .createInstance()
        .waitForActiveIncidents();

    // The incident must come from PagerDuty's 401, not from validation or a wrong path.
    wm.verify(
        getRequestedFor(urlPathEqualTo("/incidents/" + INCIDENT_ID))
            .withHeader("Authorization", equalTo(API_KEY)));
  }

  /** Matches what every PagerDuty call must send: the API key and the required headers. */
  private static MappingBuilder pagerDuty(MappingBuilder request, String apiKey) {
    return request
        .withHeader("Authorization", equalTo(apiKey))
        .withHeader("Accept", equalTo("application/vnd.pagerduty+json;version=2"))
        .withHeader("Content-Type", equalTo("application/json"));
  }

  /** Points the hidden base URL at WireMock and authenticates with the inline API key. */
  private ElementTemplate template(String operationId) {
    return ElementTemplate.from(ELEMENT_TEMPLATE_PATH)
        .property("operationId", operationId)
        .property("baseUrl", wm.baseUrl())
        .property("authentication.value", API_KEY);
  }

  /** Authenticates with a reusable credential, which points at WireMock as its region. */
  private ElementTemplate credentialTemplate(String operationId) {
    return ElementTemplate.from(ELEMENT_TEMPLATE_PATH)
        .property("operationId", operationId)
        .property(
            "serviceAuthenticationConfiguration",
            ("={baseUrl: \"%s\", authentication: {type: \"apiKey\", apiKeyLocation: \"headers\","
                    + " name: \"Authorization\", value: \"%s\"}}")
                .formatted(wm.baseUrl(), CREDENTIAL_KEY));
  }

  private static BpmnModelInstance singleTask(String taskId) {
    return Bpmn.createProcess().executable().startEvent().serviceTask(taskId).endEvent().done();
  }

  private BpmnModelInstance apply(BpmnModelInstance model, File template, String taskId) {
    return new BpmnFile(model)
        .writeToFile(new File(tempDir, taskId + ".bpmn"))
        .apply(template, taskId, new File(tempDir, taskId + "-applied.bpmn"));
  }

  private ZeebeTest run(BpmnModelInstance model, Map<String, Object> variables) {
    return ZeebeTest.with(camundaClient)
        .deploy(model)
        .createInstance(variables)
        .waitForProcessCompletion();
  }
}
