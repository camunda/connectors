/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.pagerduty;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.api.error.ConnectorRetryException;
import io.camunda.connector.http.client.client.apache.CustomApacheHttpClient;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import io.camunda.connector.pagerduty.model.PagerDutyRegion;
import io.camunda.connector.runtime.test.outbound.OutboundConnectorContextBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Runs the connector against a WireMock stand-in for the PagerDuty API, through the real client.
 */
@WireMockTest
class PagerDutyFunctionTest {

  private static final String ACCEPT = "application/vnd.pagerduty+json;version=2";
  private static final String INLINE = "\"pagerDutyAuthentication\": {\"apiKey\": \"inline-key\"}";
  private static final String FROM = "oncall-bot@example.com";

  private final List<PagerDutyRegion> regions = new ArrayList<>();
  private PagerDutyFunction function;

  @BeforeEach
  void setUp(WireMockRuntimeInfo wm) {
    function =
        new PagerDutyFunction(
            new CustomApacheHttpClient(),
            ConnectorsObjectMapperSupplier.getCopy(),
            region -> {
              regions.add(region);
              return wm.getHttpBaseUrl();
            });
  }

  private Object run(String authentication, String operation) {
    var context =
        OutboundConnectorContextBuilder.create()
            .variables("{" + authentication + ", \"operation\": " + operation + "}")
            .secret("PAGERDUTY_KEY", "secret-key")
            .build();
    return function.execute(context);
  }

  @Test
  void createIncidentSendsTheNamedFieldsAndLeavesOutEmptyOnes() {
    stubFor(post("/incidents").willReturn(okJson("{\"incident\": {\"id\": \"Q2LMA8KXL3DEQ5\"}}")));

    Object result =
        run(
            INLINE,
            """
            {"type": "createIncident", "fromEmail": "%s", "serviceId": "PWIXJZS",
             "title": "Order 4711 failed", "urgency": "high", "details": "",
             "incidentKey": "order-4711", "priorityId": null, "assigneeIds": ["PXPGF42"]}
            """
                .formatted(FROM));

    assertThat(result).isEqualTo(Map.of("incident", Map.of("id", "Q2LMA8KXL3DEQ5")));
    verify(
        postRequestedFor(urlEqualTo("/incidents"))
            .withHeader("Authorization", equalTo("Token token=inline-key"))
            .withHeader("Accept", equalTo(ACCEPT))
            .withHeader("Content-Type", equalTo("application/json"))
            .withHeader("From", equalTo(FROM))
            .withRequestBody(
                equalToJson(
                    """
                    {"incident": {
                      "type": "incident",
                      "title": "Order 4711 failed",
                      "service": {"id": "PWIXJZS", "type": "service_reference"},
                      "urgency": "high",
                      "incident_key": "order-4711",
                      "assignments": [{"assignee": {"id": "PXPGF42", "type": "user_reference"}}]
                    }}
                    """)));
    assertThat(regions).containsExactly(PagerDutyRegion.US);
  }

  @Test
  void createIncidentLeavesOutTheServiceDefaultUrgency() {
    stubFor(post("/incidents").willReturn(okJson("{}")));

    run(
        INLINE,
        """
        {"type": "createIncident", "fromEmail": "%s", "serviceId": "PWIXJZS", "title": "Down",
         "urgency": "default", "details": "Logs attached"}
        """
            .formatted(FROM));

    verify(
        postRequestedFor(urlEqualTo("/incidents"))
            .withRequestBody(
                equalToJson(
                    """
                    {"incident": {
                      "type": "incident",
                      "title": "Down",
                      "service": {"id": "PWIXJZS", "type": "service_reference"},
                      "body": {"type": "incident_body", "details": "Logs attached"}
                    }}
                    """)));
  }

  @Test
  void getIncidentAcceptsAnIncidentNumberAndEncodesThePathSegment() {
    stubFor(get(urlPathEqualTo("/incidents/1234")).willReturn(okJson("{\"incident\": {}}")));
    stubFor(get(urlEqualTo("/incidents/a%2F%2E%2E%3Fx%23")).willReturn(okJson("{}")));

    run(INLINE, "{\"type\": \"getIncident\", \"incidentId\": 1234}");
    run(INLINE, "{\"type\": \"getIncident\", \"incidentId\": \"a/..?x#\"}");

    verify(
        getRequestedFor(urlEqualTo("/incidents/1234"))
            .withHeader("From", absent())
            .withHeader("Content-Type", absent()));
    verify(getRequestedFor(urlEqualTo("/incidents/a%2F%2E%2E%3Fx%23")));
  }

  @Test
  void listIncidentsRepeatsListFiltersAndSendsAllDates() {
    stubFor(get(urlPathEqualTo("/incidents")).willReturn(okJson("{\"incidents\": []}")));

    run(
        INLINE,
        """
        {"type": "listIncidents", "statuses": ["triggered", "acknowledged"],
         "serviceIds": ["PWIXJZS"], "teamIds": [], "incidentKey": "order 4711&x",
         "dateRange": "all", "since": "2026-12-01T09:00:00Z", "limit": "10", "offset": 20}
        """);

    verify(
        getRequestedFor(
            urlEqualTo(
                "/incidents?statuses%5B%5D=triggered&statuses%5B%5D=acknowledged"
                    + "&service_ids%5B%5D=PWIXJZS&incident_key=order%204711%26x"
                    + "&date_range=all&limit=10&offset=20")));
  }

  @Test
  void listIncidentsSendsTheDateRange() {
    stubFor(get(urlPathEqualTo("/incidents")).willReturn(okJson("{\"incidents\": []}")));

    run(
        INLINE,
        """
        {"type": "listIncidents", "dateRange": "range",
         "since": "2026-12-01T09:00:00+01:00", "until": "2026-12-02T09:00:00Z"}
        """);

    verify(
        getRequestedFor(
            urlEqualTo(
                "/incidents?since=2026-12-01T09%3A00%3A00%2B01%3A00"
                    + "&until=2026-12-02T09%3A00%3A00Z")));
  }

  @Test
  void listOnCallsSendsANullScheduleIdEmpty() {
    stubFor(get(urlPathEqualTo("/oncalls")).willReturn(okJson("{\"oncalls\": []}")));

    run(
        INLINE,
        """
        {"type": "listOnCalls", "scheduleIds": ["PI7DH85", null], "userIds": ["PXPGF42"],
         "earliest": true}
        """);
    run(INLINE, "{\"type\": \"listOnCalls\", \"earliest\": false}");

    verify(
        getRequestedFor(
            urlEqualTo(
                "/oncalls?schedule_ids%5B%5D=PI7DH85&schedule_ids%5B%5D="
                    + "&user_ids%5B%5D=PXPGF42&earliest=true")));
    verify(getRequestedFor(urlEqualTo("/oncalls")));
  }

  @Test
  void updateIncidentChangesOnlyWhatIsSet() {
    stubFor(put("/incidents/Q2LMA8KXL3DEQ5").willReturn(okJson("{\"incident\": {}}")));

    run(
        INLINE,
        """
        {"type": "updateIncident", "incidentId": "Q2LMA8KXL3DEQ5", "fromEmail": "%s",
         "status": "resolved", "resolution": "Rolled back", "escalationPolicyId": ""}
        """
            .formatted(FROM));
    run(
        INLINE,
        """
        {"type": "updateIncident", "incidentId": "Q2LMA8KXL3DEQ5", "fromEmail": "%s",
         "status": "unchanged", "escalationPolicyId": "PT20YPA"}
        """
            .formatted(FROM));

    verify(
        putRequestedFor(urlEqualTo("/incidents/Q2LMA8KXL3DEQ5"))
            .withHeader("From", equalTo(FROM))
            .withRequestBody(
                equalToJson(
                    """
                    {"incident": {"type": "incident_reference", "status": "resolved",
                                  "resolution": "Rolled back"}}
                    """)));
    verify(
        putRequestedFor(urlEqualTo("/incidents/Q2LMA8KXL3DEQ5"))
            .withRequestBody(
                equalToJson(
                    """
                    {"incident": {"type": "incident_reference", "escalation_policy":
                      {"id": "PT20YPA", "type": "escalation_policy_reference"}}}
                    """)));
  }

  @Test
  void noteStatusUpdateAndResponderRequestPostToTheIncident() {
    stubFor(post(urlPathEqualTo("/incidents/Q2/notes")).willReturn(okJson("{\"note\": {}}")));
    stubFor(post(urlPathEqualTo("/incidents/Q2/status_updates")).willReturn(okJson("{}")));
    stubFor(post(urlPathEqualTo("/incidents/Q2/responder_requests")).willReturn(okJson("{}")));

    run(
        INLINE,
        "{\"type\": \"addIncidentNote\", \"incidentId\": \"Q2\", \"fromEmail\": \"%s\", \"note\": \"Rollback started\"}"
            .formatted(FROM));
    run(
        INLINE,
        """
        {"type": "postStatusUpdate", "incidentId": "Q2", "fromEmail": "%s",
         "message": "Rollback in progress", "subject": " ", "htmlMessage": null}
        """
            .formatted(FROM));
    run(
        INLINE,
        """
        {"type": "requestResponders", "incidentId": "Q2", "requesterId": "PL1JMK5",
         "message": "Join the bridge", "userIds": ["PJ25ZYX"], "escalationPolicyIds": ["PT20YPA"]}
        """);

    verify(
        postRequestedFor(urlEqualTo("/incidents/Q2/notes"))
            .withHeader("From", equalTo(FROM))
            .withRequestBody(equalToJson("{\"note\": {\"content\": \"Rollback started\"}}")));
    verify(
        postRequestedFor(urlEqualTo("/incidents/Q2/status_updates"))
            .withHeader("From", equalTo(FROM))
            .withRequestBody(equalToJson("{\"message\": \"Rollback in progress\"}")));
    verify(
        postRequestedFor(urlEqualTo("/incidents/Q2/responder_requests"))
            .withHeader("From", absent())
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "requester_id": "PL1JMK5",
                      "message": "Join the bridge",
                      "responder_request_targets": [
                        {"responder_request_target": {"id": "PJ25ZYX", "type": "user_reference"}},
                        {"responder_request_target":
                          {"id": "PT20YPA", "type": "escalation_policy_reference"}}
                      ]
                    }
                    """)));
  }

  @Test
  void credentialWinsOverTheInlineKeyAndSetsTheRegion() {
    stubFor(get(urlPathEqualTo("/oncalls")).willReturn(okJson("{}")));

    run(
        "\"pagerDutyCredential\": {\"apiKey\": \"Token token=credential-key\", \"region\": \"EU\"},"
            + INLINE,
        "{\"type\": \"listOnCalls\"}");

    verify(
        getRequestedFor(urlEqualTo("/oncalls"))
            .withHeader("Authorization", equalTo("Token token=credential-key")));
    assertThat(regions).containsExactly(PagerDutyRegion.EU);
  }

  @Test
  void resolvesASecretInTheInlineKey() {
    stubFor(get(urlPathEqualTo("/oncalls")).willReturn(okJson("{}")));

    run(
        "\"pagerDutyAuthentication\": {\"apiKey\": \"{{secrets.PAGERDUTY_KEY}}\"}",
        "{\"type\": \"listOnCalls\"}");

    verify(
        getRequestedFor(urlEqualTo("/oncalls"))
            .withHeader("Authorization", equalTo("Token token=secret-key")));
  }

  @Test
  void failsWithPagerDutysMessageAndKeepsTheStatusAsErrorCode() {
    stubFor(
        post("/incidents")
            .willReturn(
                aResponse()
                    .withStatus(400)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        """
                        {"error": {"message": "Invalid Input Provided", "code": 2001,
                         "errors": ["Open incident with key 'order-4711' already exists."]}}
                        """)));

    assertThatThrownBy(() ->
            run(
                INLINE,
                """
                {"type": "createIncident", "fromEmail": "%s", "serviceId": "PWIXJZS",
                 "title": "Down", "incidentKey": "order-4711"}
                """
                    .formatted(FROM)))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e -> {
              assertThat(e.getErrorCode()).isEqualTo("400");
              assertThat(e.getMessage())
                  .isEqualTo(
                      "PagerDuty returned 400: Invalid Input Provided (Open incident with key"
                          + " 'order-4711' already exists.)");
              assertThat(e.getErrorVariables()).containsKey("response");
            });
  }

  @Test
  void doesNotRetryAWriteThatPagerDutyMayHaveApplied() {
    stubFor(
        post("/incidents/Q2/notes")
            .willReturn(
                okJson("{\"error\": {\"message\": \"Service Unavailable\"}}").withStatus(503)));
    stubFor(
        post("/incidents/Q2/status_updates")
            .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
    stubFor(post("/incidents").willReturn(aResponse().withStatus(503)));

    assertThatThrownBy(() ->
            run(
                INLINE,
                "{\"type\": \"addIncidentNote\", \"incidentId\": \"Q2\", \"fromEmail\":"
                    + " \"%s\", \"note\": \"Rollback started\"}".formatted(FROM)))
        .isInstanceOfSatisfying(
            ConnectorRetryException.class,
            e -> {
              assertThat(e.getRetries()).isZero();
              assertThat(e.getErrorCode()).isEqualTo("503");
              assertThat(e.getMessage()).contains("Service Unavailable").contains("Not retried");
              assertThat(e.getErrorVariables())
                  .extractingByKey("response")
                  .extracting("body")
                  .isEqualTo(Map.of("error", Map.of("message", "Service Unavailable")));
            });
    verify(1, postRequestedFor(urlEqualTo("/incidents/Q2/notes")));
    assertThatThrownBy(() ->
            run(
                INLINE,
                "{\"type\": \"postStatusUpdate\", \"incidentId\": \"Q2\", \"fromEmail\":"
                    + " \"%s\", \"message\": \"Rolling back\"}".formatted(FROM)))
        .isInstanceOfSatisfying(
            ConnectorRetryException.class, e -> assertThat(e.getRetries()).isZero());
    verify(1, postRequestedFor(urlEqualTo("/incidents/Q2/status_updates")));
    // With an incident key, PagerDuty rejects a duplicate, so the runtime may retry.
    assertThatThrownBy(() ->
            run(
                INLINE,
                ("{\"type\": \"createIncident\", \"fromEmail\": \"%s\", \"serviceId\":"
                        + " \"PWIXJZS\", \"title\": \"Down\", \"incidentKey\": \"order-4711\"}")
                    .formatted(FROM)))
        .isInstanceOf(ConnectorException.class)
        .isNotInstanceOf(ConnectorRetryException.class);
  }

  @Test
  void retriesAWriteThatPagerDutyRejected() {
    stubFor(post("/incidents/Q2/notes").willReturn(aResponse().withStatus(429)));

    assertThatThrownBy(() ->
            run(
                INLINE,
                "{\"type\": \"addIncidentNote\", \"incidentId\": \"Q2\", \"fromEmail\":"
                    + " \"%s\", \"note\": \"Rollback started\"}".formatted(FROM)))
        .isInstanceOf(ConnectorException.class)
        .isNotInstanceOf(ConnectorRetryException.class);
  }

  @Test
  void keepsTheClientErrorWhenTheBodyIsNotPagerDutys() {
    stubFor(get(urlPathEqualTo("/oncalls")).willReturn(aResponse().withStatus(502)));

    assertThatThrownBy(() -> run(INLINE, "{\"type\": \"listOnCalls\"}"))
        .isInstanceOfSatisfying(
            ConnectorException.class, e -> assertThat(e.getErrorCode()).isEqualTo("502"));
  }

  @Test
  void failsValidationBeforeAnyRequest() {
    assertThatThrownBy(() ->
            run(
                INLINE,
                "{\"type\": \"requestResponders\", \"incidentId\": \"Q2\", \"requesterId\":"
                    + " \"PL1JMK5\", \"message\": \"Help\", \"userIds\": []}"))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("Set Users, Escalation policies, or both");
    assertThatThrownBy(() ->
            run(
                INLINE,
                "{\"type\": \"requestResponders\", \"incidentId\": \"Q2\", \"requesterId\":"
                    + " \"PL1JMK5\", \"message\": \"Help\", \"userIds\": [null, \" \"]}"))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("Set Users, Escalation policies, or both");
    assertThatThrownBy(() -> run(INLINE, "{\"type\": \"listIncidents\", \"limit\": 101}"))
        .isInstanceOf(ConnectorInputException.class);
    assertThatThrownBy(() ->
            run(
                "\"pagerDutyAuthentication\": {\"apiKey\": \"Token token= \"}",
                "{\"type\": \"listOnCalls\"}"))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("No API key provided");
  }
}
