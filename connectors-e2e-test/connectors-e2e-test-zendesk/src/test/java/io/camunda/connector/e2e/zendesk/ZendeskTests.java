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
package io.camunda.connector.e2e.zendesk;

import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.jsonResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static io.camunda.process.test.api.CamundaAssert.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.http.QueryParameter;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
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
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Applies the real Zendesk element template to service tasks and runs them against a WireMock
 * stand-in for the Zendesk API.
 *
 * <p>Every process starts with {@link #CONFLICTING_VARIABLES}, variables that have the names of
 * REST connector inputs. The tests check that none of them reaches a request.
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
class ZendeskTests {

  private static final String ELEMENT_TEMPLATE_PATH =
      "../../connectors/zendesk/element-templates/zendesk-connector.json";

  /** Larger than an int, like the IDs of current Zendesk accounts. */
  private static final long TICKET_ID = 8929981612030L;

  private static final long USER_ID = 8119246973690L;

  private static final Map<String, Object> UNRELATED_CREDENTIAL =
      Map.of(
          "url",
          "http://localhost:1/leaked",
          "baseUrl",
          "http://localhost:1/leaked",
          "authentication",
          Map.of("type", "bearer", "token", "leaked"));

  private static final Map<String, Object> CONFLICTING_VARIABLES =
      Map.of(
          "authentication",
          Map.of("type", "bearer", "token", "leaked", "audience", "leaked"),
          "authenticationConfiguration",
          UNRELATED_CREDENTIAL,
          "serviceAuthenticationConfiguration",
          UNRELATED_CREDENTIAL,
          "url",
          "http://localhost:1/leaked",
          "relativeUrl",
          "/leaked",
          "body",
          Map.of("leaked", true),
          "headers",
          Map.of("X-Leaked", "leaked"),
          "queryParameters",
          Map.of("leaked", "leaked"));

  @RegisterExtension
  static WireMockExtension wm =
      WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

  @TempDir File tempDir;

  @Autowired CamundaClient camundaClient;

  @Test
  void createsATicketAndReadsItWithTheOAuthClientOfTheTask() {
    stubToken("inline-token");
    wm.stubFor(
        post(urlEqualTo("/api/v2/tickets"))
            .willReturn(jsonResponse("{\"ticket\": {\"id\": %d}}".formatted(TICKET_ID), 201)));
    wm.stubFor(
        get(urlEqualTo("/api/v2/tickets/" + TICKET_ID))
            .willReturn(
                okJson("{\"ticket\": {\"id\": %d, \"status\": \"new\"}}".formatted(TICKET_ID))));

    Map<String, ElementTemplate> tasks = new LinkedHashMap<>();
    tasks.put(
        "create",
        oauthTemplate("create-ticket", "inline-client")
            .property("create-ticket_subject", "Order 4711")
            .property("create-ticket_comment", "The parcel is \"late\"\nby 2 days")
            .property("create-ticket_requesterEmail", "jane@example.com")
            .property("create-ticket_requesterName", "Jane Doe")
            .property("create-ticket_priority", "high")
            .property("create-ticket_groupId", "98738")
            .property("create-ticket_externalId", "=orderId")
            .property("create-ticket_tags", "=[\"vip\", \"order\"]")
            .property("create-ticket_customFields", "=[{id: 27642, value: string(orderId)}]")
            .property("create-ticket_additionalFields", "={brand_id: 123}")
            .property("create-ticket_idempotencyKey", "=\"ticket-\" + string(orderId)")
            .property("resultExpression", "={ticket: response.body.ticket.id}"));
    tasks.put(
        "get",
        oauthTemplate("get-ticket", "inline-client")
            .property("get-ticket_ticketId", "=ticket")
            .property("resultExpression", "={ticketStatus: response.body.ticket.status}"));

    // Named like fields that are empty or hidden in Create ticket.
    var test =
        run(tasks, Map.of("orderId", 4711, "status", "leaked", "assigneeId", 1, "requesterId", 1));

    assertThat(test.getProcessInstanceEvent())
        .hasVariable("ticket", TICKET_ID)
        .hasVariable("ticketStatus", "new");
    List<LoggedRequest> tokenRequests = wm.findAll(postRequestedFor(urlEqualTo("/oauth/tokens")));
    assertThat(tokenRequests)
        .isNotEmpty()
        .allSatisfy(request -> {
          assertThat(request.getHeader("Content-Type"))
              .startsWith("application/x-www-form-urlencoded");
          assertThat(request.getHeader("Authorization")).isNull();
          assertThat(form(request))
              .containsEntry("grant_type", "client_credentials")
              .containsEntry("client_id", "inline-client")
              .containsEntry("client_secret", "client-secret")
              .containsEntry(
                  "scope",
                  "tickets:read tickets:write users:read users:write organizations:read"
                      + " organizations:write read");
        });
    wm.verify(
        1,
        postRequestedFor(urlEqualTo("/api/v2/tickets"))
            .withHeader("Authorization", equalTo("Bearer inline-token"))
            .withHeader("Accept", equalTo("application/json"))
            .withHeader("Content-Type", equalTo("application/json"))
            .withHeader("Idempotency-Key", equalTo("ticket-4711"))
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "ticket": {
                        "subject": "Order 4711",
                        "comment": {"body": "The parcel is \\"late\\"\\nby 2 days", "public": true},
                        "requester": {"name": "Jane Doe", "email": "jane@example.com"},
                        "priority": "high",
                        "group_id": 98738,
                        "external_id": "4711",
                        "tags": ["vip", "order"],
                        "custom_fields": [{"id": 27642, "value": "4711"}],
                        "brand_id": 123
                      }
                    }
                    """)));
    wm.verify(
        1,
        getRequestedFor(urlEqualTo("/api/v2/tickets/" + TICKET_ID))
            .withHeader("Authorization", equalTo("Bearer inline-token"))
            .withRequestBody(absent()));
    assertNothingLeaked();
  }

  @Test
  void addsAnInternalNoteAndReadsTheCommentsWithAnOAuthCredential() {
    stubToken("credential-token");
    wm.stubFor(
        put(urlEqualTo("/api/v2/tickets/" + TICKET_ID))
            .willReturn(okJson("{\"ticket\": {\"id\": %d}}".formatted(TICKET_ID))));
    wm.stubFor(
        get(urlPathEqualTo("/api/v2/tickets/" + TICKET_ID + "/comments"))
            .willReturn(
                okJson(
                    """
                    {
                      "comments": [{"id": 1274, "body": "Checked", "public": false}],
                      "meta": {"has_more": false, "after_cursor": "xxx"}
                    }
                    """)));

    Map<String, ElementTemplate> tasks = new LinkedHashMap<>();
    tasks.put(
        "update",
        credentialTemplate("update-ticket", oauthCredential("credential-client"))
            .property("update-ticket_ticketId", "=ticket")
            .property("update-ticket_commentType", "internal")
            .property("update-ticket_comment", "<b>Checked</b>")
            .property("update-ticket_commentFormat", "html")
            .property("update-ticket_status", "solved")
            .property("update-ticket_assigneeEmail", "agent@example.com")
            .property("update-ticket_safeUpdate", "true")
            .property("update-ticket_updatedStamp", "=lastUpdate"));
    tasks.put(
        "comments",
        credentialTemplate("list-ticket-comments", oauthCredential("credential-client"))
            .property("list-ticket-comments_ticketId", "=ticket")
            .property("list-ticket-comments_sort", "-created_at")
            .property("list-ticket-comments_pageSize", "10")
            .property("list-ticket-comments_pageAfter", "=cursor")
            .property("resultExpression", "={note: response.body.comments[1].body}"));

    var test =
        run(
            tasks,
            Map.of(
                "ticket", TICKET_ID,
                "lastUpdate", "2026-01-31T16:53:51Z",
                "cursor", "a+b/c==",
                "subject", "leaked",
                "tags", List.of("leaked")));

    assertThat(test.getProcessInstanceEvent()).hasVariable("note", "Checked");
    assertThat(wm.findAll(postRequestedFor(urlEqualTo("/oauth/tokens"))))
        .isNotEmpty()
        .allSatisfy(request ->
            assertThat(form(request))
                .containsEntry("client_id", "credential-client")
                .containsEntry("client_secret", "client-secret"));
    wm.verify(
        1,
        putRequestedFor(urlEqualTo("/api/v2/tickets/" + TICKET_ID))
            .withHeader("Authorization", equalTo("Bearer credential-token"))
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "ticket": {
                        "comment": {"html_body": "<b>Checked</b>", "public": false},
                        "status": "solved",
                        "assignee_email": "agent@example.com",
                        "safe_update": true,
                        "updated_stamp": "2026-01-31T16:53:51Z"
                      }
                    }
                    """)));
    LoggedRequest comments =
        onlyRequest(getRequestedFor(urlPathEqualTo("/api/v2/tickets/" + TICKET_ID + "/comments")));
    assertThat(comments.getHeader("Authorization")).isEqualTo("Bearer credential-token");
    assertThat(comments.getBody()).isEmpty();
    assertThat(query(comments))
        .containsOnly(
            Map.entry("sort", "-created_at"),
            Map.entry("page[size]", "10"),
            Map.entry("page[after]", "a+b/c=="));
    assertNothingLeaked();
  }

  @Test
  void searchesWithTheApiTokenOfTheTask() {
    wm.stubFor(
        get(urlPathEqualTo("/api/v2/search"))
            .willReturn(
                okJson(
                    """
                    {"count": 1, "results": [{"id": %d, "result_type": "ticket"}]}
                    """
                        .formatted(TICKET_ID))));
    wm.stubFor(
        get(urlPathEqualTo("/api/v2/users/search"))
            .willReturn(okJson("{\"count\": 1, \"users\": [{\"id\": %d}]}".formatted(USER_ID))));

    Map<String, ElementTemplate> tasks = new LinkedHashMap<>();
    tasks.put(
        "search",
        apiTokenTemplate("search")
            .property("search_query", "=\"type:ticket external_id:\" + orderKey")
            .property("search_sortBy", "created_at")
            .property("search_sortOrder", "asc")
            .property("search_perPage", "50")
            .property("resultExpression", "={found: response.body.results[1].id}"));
    tasks.put(
        "byEmail",
        apiTokenTemplate("search-users")
            .property("search-users_query", "jane+vip@example.com")
            .property("resultExpression", "={user: response.body.users[1].id}"));
    tasks.put(
        "byExternalId",
        apiTokenTemplate("search-users")
            .property("search-users_searchBy", "externalId")
            .property("search-users_externalId", "=customer")
            .property("search-users_brandId", "all"));

    // "page" is an empty field, and "query" and "externalId" are hidden in one search each.
    var test =
        run(
            tasks,
            Map.of(
                "orderKey", "\"A&B 1\"",
                "customer", 4711,
                "page", "leaked",
                "query", "leaked",
                "externalId", "leaked"));

    assertThat(test.getProcessInstanceEvent())
        .hasVariable("found", TICKET_ID)
        .hasVariable("user", USER_ID);
    LoggedRequest search = onlyRequest(getRequestedFor(urlPathEqualTo("/api/v2/search")));
    assertThat(search.getHeader("Authorization")).isEqualTo(basic("ada@example.com/token"));
    assertThat(search.getBody()).isEmpty();
    assertThat(query(search))
        .containsOnly(
            Map.entry("query", "type:ticket external_id:\"A&B 1\""),
            Map.entry("sort_by", "created_at"),
            Map.entry("sort_order", "asc"),
            Map.entry("per_page", "50"));
    assertThat(wm.findAll(getRequestedFor(urlPathEqualTo("/api/v2/users/search"))))
        .extracting(ZendeskTests::query)
        .containsExactlyInAnyOrder(
            Map.of("query", "jane+vip@example.com"),
            Map.of("external_id", "4711", "brand_id", "all"));
    assertNothingLeaked();
  }

  @Test
  void syncsAnOrganizationAndItsUserWithAnApiTokenCredential() {
    wm.stubFor(
        post(urlEqualTo("/api/v2/organizations/create_or_update"))
            .willReturn(jsonResponse("{\"organization\": {\"id\": 35436}}", 201)));
    wm.stubFor(
        post(urlEqualTo("/api/v2/users/create_or_update"))
            .willReturn(okJson("{\"user\": {\"id\": %d}}".formatted(USER_ID))));
    String credential =
        """
        ={
          parameters: {subdomain: "%s", email: "ada@example.com"},
          baseUrl: "http://${subdomain}",
          authentication: {type: "basic", username: "${email}/token", password: "api-token"}
        }
        """
            .formatted(host());

    Map<String, ElementTemplate> tasks = new LinkedHashMap<>();
    tasks.put(
        "organization",
        credentialTemplate("create-or-update-organization", credential)
            .property("create-or-update-organization_externalId", "ACME-1")
            .property("create-or-update-organization_name", "Acme Inc.")
            .property("create-or-update-organization_domainNames", "=[\"example.com\"]")
            .property("create-or-update-organization_organizationFields", "={plan: \"gold\"}")
            .property("resultExpression", "={organization: response.body.organization.id}"));
    tasks.put(
        "user",
        credentialTemplate("create-or-update-user", credential)
            .property("create-or-update-user_email", "jane@example.com")
            .property("create-or-update-user_externalId", "=customer")
            .property("create-or-update-user_name", "Jane Doe")
            .property("create-or-update-user_organizationId", "=organization")
            .property("create-or-update-user_userFields", "={plan: \"gold\"}")
            .property("create-or-update-user_skipVerifyEmail", "true")
            .property("create-or-update-user_additionalFields", "={notes: null}")
            .property("resultExpression", "={user: response.body.user.id}"));

    var test = run(tasks, Map.of("customer", 4711, "notes", "leaked", "phone", "leaked"));

    assertThat(test.getProcessInstanceEvent()).hasVariable("user", USER_ID);
    wm.verify(
        1,
        postRequestedFor(urlEqualTo("/api/v2/organizations/create_or_update"))
            .withHeader("Authorization", equalTo(basic("ada@example.com/token")))
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "organization": {
                        "external_id": "ACME-1",
                        "name": "Acme Inc.",
                        "domain_names": ["example.com"],
                        "organization_fields": {"plan": "gold"}
                      }
                    }
                    """)));
    wm.verify(
        1,
        postRequestedFor(urlEqualTo("/api/v2/users/create_or_update"))
            .withHeader("Authorization", equalTo(basic("ada@example.com/token")))
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "user": {
                        "email": "jane@example.com",
                        "external_id": "4711",
                        "name": "Jane Doe",
                        "organization_id": 35436,
                        "user_fields": {"plan": "gold"},
                        "skip_verify_email": true,
                        "notes": null
                      }
                    }
                    """)));
    assertNothingLeaked();
  }

  @Test
  void aRejectedTicketRaisesAnIncidentWithoutARetry() {
    wm.stubFor(
        post(urlEqualTo("/api/v2/tickets"))
            .willReturn(
                jsonResponse(
                    "{\"error\": \"RecordInvalid\", \"description\": \"Record validation errors\"}",
                    422)));

    ZeebeTest.with(camundaClient)
        .deploy(
            process(
                Map.of(
                    "create",
                    apiTokenTemplate("create-ticket")
                        .property("create-ticket_comment", "Printer offline")
                        .property("create-ticket_requesterType", "apiUser")
                        .property("create-ticket_priority", "wrong"))))
        .createInstance()
        .waitForActiveIncidents();

    wm.verify(
        1,
        postRequestedFor(urlEqualTo("/api/v2/tickets"))
            .withHeader("Authorization", equalTo(basic("ada@example.com/token")))
            .withHeader("Idempotency-Key", absent())
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "ticket": {
                        "comment": {"body": "Printer offline", "public": true},
                        "priority": "wrong"
                      }
                    }
                    """)));
  }

  @Test
  void anUpdateOfAChangedTicketCanBeHandledInTheProcess() {
    wm.stubFor(
        put(urlEqualTo("/api/v2/tickets/35436"))
            .willReturn(
                jsonResponse(
                    "{\"error\": \"UpdateConflict\", \"description\": \"Safe Update prevented\"}",
                    409)));

    var test =
        run(
            Map.of(
                "update",
                apiTokenTemplate("update-ticket")
                    .property("update-ticket_ticketId", "35436")
                    .property("update-ticket_status", "open")
                    .property("update-ticket_safeUpdate", "true")
                    .property("update-ticket_updatedStamp", "2026-01-31T16:53:51Z")
                    .property(
                        "errorExpression",
                        "=if error.code = \"409\" then ignoreError({conflict:"
                            + " error.variables.response.body.error}) else null")),
            Map.of());

    assertThat(test.getProcessInstanceEvent()).hasVariable("conflict", "UpdateConflict");
    wm.verify(
        1,
        putRequestedFor(urlEqualTo("/api/v2/tickets/35436"))
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "ticket": {
                        "status": "open",
                        "safe_update": true,
                        "updated_stamp": "2026-01-31T16:53:51Z"
                      }
                    }
                    """)));
  }

  @Test
  void anUpdateWithoutATicketIdFailsBeforeTheRequest() {
    // The process variable does not exist, so the expression gives null.
    ZeebeTest test =
        ZeebeTest.with(camundaClient)
            .deploy(
                process(
                    Map.of(
                        "update",
                        apiTokenTemplate("update-ticket")
                            .property("update-ticket_ticketId", "=unknownTicket")
                            .property("update-ticket_status", "solved"))))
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
        .satisfies(incident ->
            // The end of the message: the start quotes the expression, which has the text too.
            assertThat(incident.getErrorMessage())
                .contains("': Ticket ID is empty or not a number"));
    assertThat(wm.getAllServeEvents()).isEmpty();
  }

  private static void stubToken(String token) {
    wm.stubFor(
        post(urlEqualTo("/oauth/tokens"))
            .willReturn(
                okJson(
                    """
                    {"access_token": "%s", "token_type": "bearer", "expires_in": 1800}
                    """
                        .formatted(token))));
  }

  /** The OAuth token cache outlives a test, so each test uses its own client ID. */
  private ElementTemplate oauthTemplate(String operationId, String clientId) {
    return ElementTemplate.from(ELEMENT_TEMPLATE_PATH)
        .property("operationId", operationId)
        .property("zendeskSubdomain", "acme")
        // Points the hidden base URL, which the token endpoint also uses, at WireMock.
        .property("baseUrl", wm.baseUrl())
        .property("authentication.clientId", clientId)
        .property("authentication.clientSecret", "client-secret");
  }

  private ElementTemplate apiTokenTemplate(String operationId) {
    return ElementTemplate.from(ELEMENT_TEMPLATE_PATH)
        .property("operationId", operationId)
        .property("zendeskSubdomain", "acme")
        .property("baseUrl", wm.baseUrl())
        .property("zendeskAuthentication", "basic")
        .property("zendeskEmail", "ada@example.com")
        .property("authentication.password", "api-token");
  }

  private ElementTemplate credentialTemplate(String operationId, String credential) {
    return ElementTemplate.from(ELEMENT_TEMPLATE_PATH)
        .property("operationId", operationId)
        .property("serviceAuthenticationConfiguration", credential);
  }

  /** What the credential type saves, with WireMock's host instead of the Zendesk host. */
  private static String oauthCredential(String clientId) {
    return """
    ={
      parameters: {subdomain: "%s"},
      baseUrl: "http://${subdomain}",
      authentication: {
        type: "oauth-client-credentials-flow",
        oauthTokenEndpoint: "http://${subdomain}/oauth/tokens",
        clientId: "%s",
        clientSecret: "client-secret",
        scopes: "tickets:read tickets:write",
        clientAuthentication: "credentialsBody"
      }
    }
    """
        .formatted(host(), clientId);
  }

  private static String host() {
    return "localhost:" + wm.getPort();
  }

  private static String basic(String username) {
    return "Basic "
        + Base64.getEncoder()
            .encodeToString((username + ":api-token").getBytes(StandardCharsets.UTF_8));
  }

  private static LoggedRequest onlyRequest(RequestPatternBuilder pattern) {
    List<LoggedRequest> requests = wm.findAll(pattern);
    assertThat(requests).hasSize(1);
    return requests.getFirst();
  }

  private static Map<String, String> query(LoggedRequest request) {
    return request.getQueryParams().values().stream()
        .collect(Collectors.toMap(QueryParameter::key, QueryParameter::firstValue));
  }

  private static Map<String, String> form(LoggedRequest request) {
    return Arrays.stream(request.getBodyAsString().split("&"))
        .map(pair -> pair.split("=", 2))
        .filter(pair -> pair.length == 2)
        .collect(
            Collectors.toMap(
                pair -> pair[0], pair -> URLDecoder.decode(pair[1], StandardCharsets.UTF_8)));
  }

  /** No request may hold a value of a process variable that only shares the name of an input. */
  private static void assertNothingLeaked() {
    assertThat(wm.getAllServeEvents())
        .isNotEmpty()
        .allSatisfy(event ->
            assertThat(
                    event.getRequest().getUrl()
                        + event.getRequest().getHeaders()
                        + event.getRequest().getBodyAsString())
                .doesNotContainIgnoringCase("leaked"));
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
    Map<String, Object> all = new HashMap<>(CONFLICTING_VARIABLES);
    all.putAll(variables);
    return ZeebeTest.with(camundaClient)
        .deploy(process(tasks))
        .createInstance(all)
        .waitForProcessCompletion();
  }
}
