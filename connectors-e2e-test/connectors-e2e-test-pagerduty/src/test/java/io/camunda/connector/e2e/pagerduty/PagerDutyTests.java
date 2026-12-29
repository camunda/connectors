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
import io.camunda.connector.api.annotation.OutboundConnector;
import io.camunda.connector.e2e.BpmnFile;
import io.camunda.connector.e2e.ElementTemplate;
import io.camunda.connector.e2e.ZeebeTest;
import io.camunda.connector.e2e.app.TestConnectorRuntimeApplication;
import io.camunda.connector.pagerduty.PagerDutyFunction;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.process.test.api.CamundaSpringProcessTest;
import io.camunda.zeebe.model.bpmn.Bpmn;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import io.camunda.zeebe.model.bpmn.instance.zeebe.ZeebeTaskDefinition;
import java.io.File;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/**
 * Applies the real PagerDuty element template to service tasks and runs them against a WireMock
 * stand-in for the PagerDuty API.
 *
 * <p>The connector's hosts are fixed per region, so the tests run it under a test task type that
 * sends every call to WireMock, see {@link WireMockPagerDutyFunction}. Everything else, the input
 * mappings included, comes from the template.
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
@Import(PagerDutyTests.WireMockConnectorConfiguration.class)
@SlowTest
class PagerDutyTests {

  private static final String ELEMENT_TEMPLATE_PATH =
      "../../connectors/pagerduty/element-templates/pagerduty-outbound-connector.json";
  private static final String TASK_TYPE = "io.camunda:pagerduty:1";
  static final String TEST_TASK_TYPE = "io.camunda:pagerduty-wiremock:1";
  private static final String FROM = "oncall-bot@example.com";
  private static final String INCIDENT_ID = "Q2LMA8KXL3DEQ5";
  private static final String SERVICE_ID = "PWIXJZS";

  @RegisterExtension
  static WireMockExtension wm =
      WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

  @TempDir File tempDir;

  @Autowired CamundaClient camundaClient;

  /** The PagerDuty connector under a test task type, sending every call to WireMock. */
  @OutboundConnector(
      name = "PagerDuty (WireMock)",
      inputVariables = {"pagerDutyCredential", "pagerDutyAuthentication", "operation"},
      type = TEST_TASK_TYPE)
  static class WireMockPagerDutyFunction extends PagerDutyFunction {
    WireMockPagerDutyFunction() {
      super(region -> wm.baseUrl());
    }
  }

  @TestConfiguration
  static class WireMockConnectorConfiguration {
    @Bean
    WireMockPagerDutyFunction wireMockPagerDutyFunction() {
      return new WireMockPagerDutyFunction();
    }
  }

  @Test
  void createIncidentOpensAnIncidentWithTheIncidentKey() {
    wm.stubFor(
        pagerDuty(post(urlPathEqualTo("/incidents")), "inline-key")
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
            .property("operation.createIncidentFromEmail", FROM)
            .property("operation.createIncidentServiceId", SERVICE_ID)
            .property("operation.createIncidentTitle", "=\"Order \" + orderId + \" failed\"")
            .property("operation.createIncidentUrgency", "high")
            .property("operation.createIncidentKey", "=\"order-\" + orderId")
            .property("resultExpression", "={incidentId: incident.id}")
            .writeTo(new File(tempDir, "create.json"));

    // Process variables named like the credential and the empty fields must not be sent.
    var test =
        run(
            apply(singleTask("createIncident"), createIncident, "createIncident"),
            Map.of(
                "orderId",
                "4711",
                "details",
                "leaked details",
                "assigneeIds",
                List.of("PLEAKED"),
                "pagerDutyCredential",
                Map.of("apiKey", "unrelated-key", "region", "EU")));

    assertThat(test.getProcessInstanceEvent()).hasVariable("incidentId", INCIDENT_ID);
  }

  @Test
  void listIncidentsFindsOpenIncidentsThatUpdateIncidentAcknowledges() {
    wm.stubFor(
        pagerDuty(get(urlPathEqualTo("/incidents")), "credential-key")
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
        pagerDuty(put(urlPathEqualTo("/incidents/" + INCIDENT_ID)), "credential-key")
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
            .property("operation.listIncidentsStatuses", "=[\"triggered\", \"acknowledged\"]")
            .property("operation.listIncidentsServiceIds", "=[serviceId]")
            .property("operation.listIncidentsDateRange", "all")
            .property("resultExpression", "={incidentId: incidents[1].id}")
            .writeTo(new File(tempDir, "list.json"));
    File update =
        credentialTemplate("updateIncident")
            .property("operation.updateIncidentId", "=incidentId")
            .property("operation.updateIncidentFromEmail", FROM)
            .property("operation.updateIncidentStatus", "acknowledged")
            .property("resultExpression", "={updatedIncidentStatus: incident.status}")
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

    // Process variables named like the inline authentication, the empty filters and the fields
    // must not be sent or fail the request.
    var test =
        run(
            model,
            Map.of(
                "serviceId",
                SERVICE_ID,
                "authentication",
                "not an authentication object",
                "pagerDutyAuthentication",
                "not an authentication object",
                "teamIds",
                List.of("PLEAKED"),
                "limit",
                "99",
                "resolution",
                "leaked"));

    assertThat(test.getProcessInstanceEvent())
        .hasVariable("incidentId", INCIDENT_ID)
        .hasVariable("updatedIncidentStatus", "acknowledged");
  }

  @Test
  void noteStatusUpdateAndResponderRequestLogTheProcessOnTheIncident() {
    wm.stubFor(
        pagerDuty(post(urlPathEqualTo("/incidents/" + INCIDENT_ID + "/notes")), "credential-key")
            .withHeader("From", equalTo(FROM))
            .withRequestBody(equalToJson("{\"note\": {\"content\": \"Rollback started\"}}"))
            .willReturn(okJson("{\"note\": {\"id\": \"PWL7QXS\"}}")));
    wm.stubFor(
        pagerDuty(
                post(urlPathEqualTo("/incidents/" + INCIDENT_ID + "/status_updates")),
                "credential-key")
            .withHeader("From", equalTo(FROM))
            .withRequestBody(equalToJson("{\"message\": \"Rollback in progress\"}"))
            .willReturn(okJson("{\"status_update\": {\"id\": \"PFCVPS0\"}}")));
    wm.stubFor(
        pagerDuty(
                post(urlPathEqualTo("/incidents/" + INCIDENT_ID + "/responder_requests")),
                "credential-key")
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
        credentialTemplate("addIncidentNote")
            .property("operation.addIncidentNoteId", INCIDENT_ID)
            .property("operation.addIncidentNoteFromEmail", FROM)
            .property("operation.addIncidentNoteContent", "Rollback started")
            .writeTo(new File(tempDir, "note.json"));
    File statusUpdate =
        credentialTemplate("postStatusUpdate")
            .property("operation.postStatusUpdateIncidentId", INCIDENT_ID)
            .property("operation.postStatusUpdateFromEmail", FROM)
            .property("operation.postStatusUpdateMessage", "Rollback in progress")
            .writeTo(new File(tempDir, "status.json"));
    File responders =
        credentialTemplate("requestResponders")
            .property("operation.requestRespondersIncidentId", INCIDENT_ID)
            .property("operation.requestRespondersRequesterId", "PL1JMK5")
            .property("operation.requestRespondersMessage", "Join the bridge")
            .property("operation.requestRespondersUserIds", "=[\"PJ25ZYX\"]")
            .property("operation.requestRespondersEscalationPolicyIds", "=[\"PT20YPA\"]")
            .property("resultExpression", "={requested: responder_request.message}")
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
        pagerDuty(get(urlPathEqualTo("/incidents/" + INCIDENT_ID)), "inline-key")
            .willReturn(
                okJson(
                    "{\"incident\": {\"id\": \"%s\", \"status\": \"resolved\"}}"
                        .formatted(INCIDENT_ID))));
    wm.stubFor(
        pagerDuty(get(urlPathEqualTo("/oncalls")), "inline-key")
            .withQueryParam("schedule_ids[]", havingExactly("PI7DH85"))
            .withQueryParam("earliest", equalTo("true"))
            .withQueryParam("since", equalTo("2026-12-01T09:00:00+01:00"))
            .willReturn(
                okJson(
                    """
                    {"oncalls": [{"user": {"id": "PXPGF42", "summary": "Ada"}}], "more": false}
                    """)));

    File getIncident =
        template("getIncident")
            .property("operation.getIncidentId", INCIDENT_ID)
            .property("resultExpression", "={status: incident.status}")
            .writeTo(new File(tempDir, "get.json"));
    File onCalls =
        template("listOnCalls")
            .property("operation.listOnCallsScheduleIds", "=[\"PI7DH85\"]")
            .property("operation.listOnCallsSince", "2026-12-01T09:00:00+01:00")
            .property("operation.listOnCallsEarliest", "true")
            .property("resultExpression", "={onCall: oncalls[1].user.summary}")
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
            .property("operation.getIncidentId", INCIDENT_ID)
            .property("retryCount", "0")
            .writeTo(new File(tempDir, "unauthorized.json"));

    ZeebeTest.with(camundaClient)
        .deploy(apply(singleTask("getIncident"), getIncident, "getIncident"))
        .createInstance()
        .waitForActiveIncidents();

    // The incident must come from PagerDuty's 401, not from validation or a wrong path.
    wm.verify(
        getRequestedFor(urlPathEqualTo("/incidents/" + INCIDENT_ID))
            .withHeader("Authorization", equalTo("Token token=inline-key")));
  }

  /** Matches what every PagerDuty call must send: the API key and the Accept header. */
  private static MappingBuilder pagerDuty(MappingBuilder request, String apiKey) {
    return request
        .withHeader("Authorization", equalTo("Token token=" + apiKey))
        .withHeader("Accept", equalTo("application/vnd.pagerduty+json;version=2"));
  }

  /** Authenticates with the API key entered on the task. */
  private ElementTemplate template(String operation) {
    return ElementTemplate.from(ELEMENT_TEMPLATE_PATH)
        .property("operation.type", operation)
        .property("pagerDutyAuthentication.apiKey", "inline-key");
  }

  /** Authenticates with a reusable credential, which holds only the key. */
  private ElementTemplate credentialTemplate(String operation) {
    return ElementTemplate.from(ELEMENT_TEMPLATE_PATH)
        .property("operation.type", operation)
        .property("pagerDutyCredential", "={apiKey: \"credential-key\", region: \"EU\"}");
  }

  private static BpmnModelInstance singleTask(String taskId) {
    return Bpmn.createProcess().executable().startEvent().serviceTask(taskId).endEvent().done();
  }

  /** Applies the template, then moves the task to the test task type that calls WireMock. */
  private BpmnModelInstance apply(BpmnModelInstance model, File template, String taskId) {
    BpmnModelInstance applied =
        new BpmnFile(model)
            .writeToFile(new File(tempDir, taskId + ".bpmn"))
            .apply(template, taskId, new File(tempDir, taskId + "-applied.bpmn"));
    for (ZeebeTaskDefinition definition :
        applied.getModelElementsByType(ZeebeTaskDefinition.class)) {
      if (TASK_TYPE.equals(definition.getType())) {
        definition.setType(TEST_TASK_TYPE);
      }
    }
    assertThat(applied.getModelElementsByType(ZeebeTaskDefinition.class))
        .extracting(ZeebeTaskDefinition::getType)
        .containsOnly(TEST_TASK_TYPE);
    return applied;
  }

  private ZeebeTest run(BpmnModelInstance model, Map<String, Object> variables) {
    return ZeebeTest.with(camundaClient)
        .deploy(model)
        .createInstance(variables)
        .waitForProcessCompletion();
  }
}
