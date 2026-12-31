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
package io.camunda.connector.e2e.jira;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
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

import com.github.tomakehurst.wiremock.client.BasicCredentials;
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
 * Applies the real Jira element template to service tasks and runs them against a WireMock stand-in
 * for the Jira API.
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
class JiraTests {

  private static final String ELEMENT_TEMPLATE_PATH =
      "../../connectors/jira/element-templates/jira-connector.json";

  /** The path of the base URL for scoped API tokens. */
  private static final String GATEWAY = "/ex/jira/11223344-a1b2-3b33-c444-def123456789";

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
  void createsAnIssueAndMovesItWithTheApiTokenOfTheTask() {
    wm.stubFor(
        post(urlEqualTo("/rest/api/3/issue"))
            .willReturn(jsonResponse("{\"id\": \"10001\", \"key\": \"PROJ-1\"}", 201)));
    wm.stubFor(
        get(urlPathEqualTo("/rest/api/3/issue/PROJ-1/transitions"))
            .willReturn(
                okJson(
                    """
                    {
                      "transitions": [
                        {"id": "21", "name": "Start", "to": {"name": "In Progress"}},
                        {"id": "31", "name": "Finish", "to": {"name": "Done"}}
                      ]
                    }
                    """)));
    wm.stubFor(
        post(urlEqualTo("/rest/api/3/issue/PROJ-1/transitions"))
            .willReturn(aResponse().withStatus(204)));

    Map<String, ElementTemplate> tasks = new LinkedHashMap<>();
    tasks.put(
        "create",
        inlineTemplate("create-issue")
            .property("create-issue_projectKey", "PROJ")
            .property("create-issue_issueType", "Task")
            .property("create-issue_summary", "=\"Laptop for order \" + string(orderId)")
            .property("create-issue_description", "=details")
            .property("create-issue_assigneeId", "712020:abc")
            .property("create-issue_priority", "2")
            .property("create-issue_labels", "=[\"onboarding\", \"it\"]")
            .property("create-issue_dueDate", "=date(\"2026-01-31\")")
            .property("create-issue_additionalFields", "={customfield_10050: orderId}")
            .property("resultExpression", "={newIssue: response.body.key}"));
    tasks.put(
        "transitions",
        inlineTemplate("get-transitions")
            .property("get-transitions_issueIdOrKey", "=newIssue")
            .property("get-transitions_screenFields", "true")
            .property(
                "resultExpression",
                "={doneTransition: response.body.transitions[to.name = \"Done\"][1].id}"));
    tasks.put(
        "transition",
        inlineTemplate("transition-issue")
            .property("transition-issue_issueIdOrKey", "=newIssue")
            .property("transition-issue_transitionId", "=doneTransition")
            .property("transition-issue_transitionFields", "={resolution: {name: \"Done\"}}")
            .property("transition-issue_comment", "Delivered")
            .property("resultExpression", "={transitionStatus: response.status}"));

    // The last two are named like empty fields.
    var test =
        run(
            tasks,
            Map.of(
                "orderId",
                4711,
                "details",
                "The \"old\" one\n\nis broken",
                "descriptionAdf",
                Map.of("leaked", true),
                "commentAdf",
                Map.of("leaked", true)));

    assertThat(test.getProcessInstanceEvent())
        .hasVariable("newIssue", "PROJ-1")
        .hasVariable("doneTransition", "31")
        .hasVariable("transitionStatus", 204);
    wm.verify(
        1,
        postRequestedFor(urlEqualTo("/rest/api/3/issue"))
            .withBasicAuth(new BasicCredentials("jane@example.com", "inline-token"))
            .withHeader("Accept", equalTo("application/json"))
            .withHeader("Content-Type", equalTo("application/json"))
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "fields": {
                        "project": {"key": "PROJ"},
                        "issuetype": {"name": "Task"},
                        "summary": "Laptop for order 4711",
                        "description": {
                          "type": "doc",
                          "version": 1,
                          "content": [
                            {
                              "type": "paragraph",
                              "content": [{"type": "text", "text": "The \\"old\\" one"}]
                            },
                            {"type": "paragraph", "content": []},
                            {
                              "type": "paragraph",
                              "content": [{"type": "text", "text": "is broken"}]
                            }
                          ]
                        },
                        "assignee": {"id": "712020:abc"},
                        "priority": {"id": "2"},
                        "labels": ["onboarding", "it"],
                        "duedate": "2026-01-31",
                        "customfield_10050": 4711
                      }
                    }
                    """)));
    LoggedRequest transitions =
        onlyRequest(getRequestedFor(urlPathEqualTo("/rest/api/3/issue/PROJ-1/transitions")));
    assertThat(query(transitions)).containsOnly(Map.entry("expand", "transitions.fields"));
    assertThat(transitions.getBody()).isEmpty();
    wm.verify(
        1,
        postRequestedFor(urlEqualTo("/rest/api/3/issue/PROJ-1/transitions"))
            .withBasicAuth(new BasicCredentials("jane@example.com", "inline-token"))
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "transition": {"id": "31"},
                      "fields": {"resolution": {"name": "Done"}},
                      "update": {
                        "comment": [
                          {
                            "add": {
                              "body": {
                                "type": "doc",
                                "version": 1,
                                "content": [
                                  {
                                    "type": "paragraph",
                                    "content": [{"type": "text", "text": "Delivered"}]
                                  }
                                ]
                              }
                            }
                          }
                        ]
                      }
                    }
                    """)));
    assertNothingLeaked();
  }

  @Test
  void readsEditsAndCommentsAnIssueWithACredential() {
    wm.stubFor(
        get(urlPathEqualTo(GATEWAY + "/rest/api/3/issue/PROJ-1"))
            .willReturn(okJson("{\"key\": \"PROJ-1\", \"fields\": {\"labels\": [\"it\"]}}")));
    wm.stubFor(
        put(urlPathEqualTo(GATEWAY + "/rest/api/3/issue/PROJ-1"))
            .willReturn(
                okJson("{\"key\": \"PROJ-1\", \"fields\": {\"labels\": [\"it\", \"vip\"]}}")));
    wm.stubFor(
        post(urlEqualTo(GATEWAY + "/rest/api/3/issue/PROJ-1/comment"))
            .willReturn(jsonResponse("{\"id\": \"10100\"}", 201)));

    Map<String, ElementTemplate> tasks = new LinkedHashMap<>();
    tasks.put(
        "get",
        credentialTemplate("get-issue")
            .property("get-issue_issueIdOrKey", "=ticket")
            .property("get-issue_fields", "summary,labels")
            .property("resultExpression", "={currentLabels: response.body.fields.labels}"));
    tasks.put(
        "edit",
        credentialTemplate("edit-issue")
            .property("edit-issue_issueIdOrKey", "=ticket")
            .property("edit-issue_labels", "=append(currentLabels, \"vip\")")
            .property("edit-issue_additionalFields", "={duedate: null}")
            .property("resultExpression", "={editedLabels: response.body.fields.labels}"));
    tasks.put(
        "comment",
        credentialTemplate("add-comment")
            .property("add-comment_issueIdOrKey", "=ticket")
            .property("add-comment_commentAdf", "=richText")
            .property("resultExpression", "={newComment: response.body.id}"));

    // The variables after "richText" are named like empty fields.
    var test =
        run(
            tasks,
            Map.of(
                "ticket", "PROJ-1",
                "richText", Map.of("type", "doc", "version", 1, "content", List.of()),
                "expand", "leaked",
                "summary", "leaked",
                "description", "leaked",
                "priority", "leaked",
                "comment", "leaked"));

    assertThat(test.getProcessInstanceEvent())
        .hasVariable("editedLabels", List.of("it", "vip"))
        .hasVariable("newComment", "10100");
    LoggedRequest get =
        onlyRequest(getRequestedFor(urlPathEqualTo(GATEWAY + "/rest/api/3/issue/PROJ-1")));
    assertThat(query(get)).containsOnly(Map.entry("fields", "summary,labels"));
    assertThat(get.getBody()).isEmpty();
    wm.verify(
        1,
        putRequestedFor(urlEqualTo(GATEWAY + "/rest/api/3/issue/PROJ-1?returnIssue=true"))
            .withBasicAuth(new BasicCredentials("bot@example.com", "credential-token"))
            .withRequestBody(
                equalToJson("{\"fields\": {\"labels\": [\"it\", \"vip\"], \"duedate\": null}}")));
    wm.verify(
        1,
        postRequestedFor(urlEqualTo(GATEWAY + "/rest/api/3/issue/PROJ-1/comment"))
            .withBasicAuth(new BasicCredentials("bot@example.com", "credential-token"))
            .withRequestBody(
                equalToJson("{\"body\": {\"type\": \"doc\", \"version\": 1, \"content\": []}}")));
    assertNothingLeaked();
  }

  @Test
  void findsAUserAndAssignsTheIssue() {
    wm.stubFor(
        get(urlPathEqualTo("/rest/api/3/user/search"))
            .willReturn(okJson("[{\"accountId\": \"712020:abc\", \"active\": true}]")));
    wm.stubFor(
        put(urlEqualTo("/rest/api/3/issue/10001/assignee"))
            .willReturn(aResponse().withStatus(204)));

    Map<String, ElementTemplate> tasks = new LinkedHashMap<>();
    tasks.put(
        "find",
        inlineTemplate("find-users")
            .property("find-users_query", "jane+vip@example.com")
            .property("find-users_maxResults", "2")
            .property("resultExpression", "={user: response.body[1].accountId}"));
    tasks.put(
        "assign",
        inlineTemplate("assign-issue")
            .property("assign-issue_issueIdOrKey", "=ticket")
            .property("assign-issue_accountId", "=user"));
    tasks.put(
        "unassign",
        inlineTemplate("assign-issue")
            .property("assign-issue_issueIdOrKey", "=ticket")
            .property("assign-issue_assignTo", "nobody"));

    // "startAt" is an empty field, and "accountId" is hidden in the last task.
    var test = run(tasks, Map.of("ticket", 10001, "startAt", "leaked", "accountId", "leaked"));

    assertThat(test.getProcessInstanceEvent()).hasVariable("user", "712020:abc");
    LoggedRequest find = onlyRequest(getRequestedFor(urlPathEqualTo("/rest/api/3/user/search")));
    assertThat(query(find))
        .containsOnly(Map.entry("query", "jane+vip@example.com"), Map.entry("maxResults", "2"));
    assertThat(find.getBody()).isEmpty();
    assertThat(wm.findAll(putRequestedFor(urlEqualTo("/rest/api/3/issue/10001/assignee"))))
        .extracting(LoggedRequest::getBodyAsString)
        .containsExactlyInAnyOrder("{\"accountId\":\"712020:abc\"}", "{\"accountId\":null}");
    assertNothingLeaked();
  }

  @Test
  void searchesForIssuesAndLinksThem() {
    wm.stubFor(
        post(urlEqualTo("/rest/api/3/search/jql"))
            .willReturn(okJson("{\"issues\": [{\"key\": \"PROJ-2\"}], \"isLast\": true}")));
    wm.stubFor(post(urlEqualTo("/rest/api/3/issueLink")).willReturn(aResponse().withStatus(201)));

    Map<String, ElementTemplate> tasks = new LinkedHashMap<>();
    tasks.put(
        "search",
        inlineTemplate("search-issues")
            .property(
                "search-issues_jql", "=\"project = PROJ AND summary ~ \\\"\" + term + \"\\\"\"")
            .property("search-issues_maxResults", "10")
            .property("search-issues_reconcileIssues", "=[\"10001\"]")
            .property("resultExpression", "={found: response.body.issues[1].key}"));
    tasks.put(
        "link",
        inlineTemplate("link-issues")
            .property("link-issues_linkType", "Blocks")
            .property("link-issues_inwardIssue", "10001")
            .property("link-issues_outwardIssue", "=found")
            .property("link-issues_comment", "Same cause")
            .property("resultExpression", "={linkStatus: response.status}"));

    var test = run(tasks, Map.of("term", "A&B", "nextPageToken", "leaked"));

    assertThat(test.getProcessInstanceEvent())
        .hasVariable("found", "PROJ-2")
        .hasVariable("linkStatus", 201);
    wm.verify(
        1,
        postRequestedFor(urlEqualTo("/rest/api/3/search/jql"))
            .withBasicAuth(new BasicCredentials("jane@example.com", "inline-token"))
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "jql": "project = PROJ AND summary ~ \\"A&B\\"",
                      "fields": ["summary", "status", "assignee", "priority"],
                      "maxResults": 10,
                      "reconcileIssues": [10001]
                    }
                    """)));
    wm.verify(
        1,
        postRequestedFor(urlEqualTo("/rest/api/3/issueLink"))
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "type": {"name": "Blocks"},
                      "inwardIssue": {"id": "10001"},
                      "outwardIssue": {"key": "PROJ-2"},
                      "comment": {
                        "body": {
                          "type": "doc",
                          "version": 1,
                          "content": [
                            {
                              "type": "paragraph",
                              "content": [{"type": "text", "text": "Same cause"}]
                            }
                          ]
                        }
                      }
                    }
                    """)));
    assertNothingLeaked();
  }

  @Test
  void aRejectedIssueRaisesAnIncidentWithoutARetry() {
    wm.stubFor(
        post(urlEqualTo("/rest/api/3/issue"))
            .willReturn(
                jsonResponse(
                    "{\"errorMessages\": [], \"errors\": {\"project\": \"valid project is"
                        + " required\"}}",
                    400)));

    ZeebeTest.with(camundaClient)
        .deploy(
            process(
                Map.of(
                    "create",
                    inlineTemplate("create-issue")
                        .property("create-issue_projectKey", "WRONG")
                        .property("create-issue_issueType", "10001")
                        .property("create-issue_summary", "Laptop"))))
        .createInstance()
        .waitForActiveIncidents();

    wm.verify(
        1,
        postRequestedFor(urlEqualTo("/rest/api/3/issue"))
            .withBasicAuth(new BasicCredentials("jane@example.com", "inline-token"))
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "fields": {
                        "project": {"key": "WRONG"},
                        "issuetype": {"id": "10001"},
                        "summary": "Laptop"
                      }
                    }
                    """)));
  }

  @Test
  void aMissingIssueCanBeHandledInTheProcess() {
    wm.stubFor(
        get(urlEqualTo("/rest/api/3/issue/PROJ-404"))
            .willReturn(
                jsonResponse(
                    "{\"errorMessages\": [\"Issue does not exist\"], \"errors\": {}}", 404)));

    var test =
        run(
            Map.of(
                "get",
                inlineTemplate("get-issue")
                    .property("get-issue_issueIdOrKey", "PROJ-404")
                    .property(
                        "errorExpression",
                        "=if error.code = \"404\" then ignoreError({missing:"
                            + " error.variables.response.body.errorMessages[1]}) else null")),
            Map.of());

    assertThat(test.getProcessInstanceEvent()).hasVariable("missing", "Issue does not exist");
    wm.verify(
        1,
        getRequestedFor(urlEqualTo("/rest/api/3/issue/PROJ-404"))
            .withBasicAuth(new BasicCredentials("jane@example.com", "inline-token")));
    assertNothingLeaked();
  }

  @Test
  void anEditWithoutAnIssueFailsBeforeTheRequest() {
    // The process variable does not exist, so the expression gives null.
    ZeebeTest test =
        ZeebeTest.with(camundaClient)
            .deploy(
                process(
                    Map.of(
                        "edit",
                        inlineTemplate("edit-issue")
                            .property("edit-issue_issueIdOrKey", "=unknownIssue")
                            .property("edit-issue_summary", "Laptop"))))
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
                .contains("': Issue ID or key is empty or has characters"));
    assertThat(wm.getAllServeEvents()).isEmpty();
  }

  private ElementTemplate inlineTemplate(String operationId) {
    return ElementTemplate.from(ELEMENT_TEMPLATE_PATH)
        .property("operationId", operationId)
        .property("siteUrl", "https://acme.atlassian.net")
        // Points the hidden base URL at WireMock.
        .property("baseUrl", wm.baseUrl())
        .property("authentication.username", "jane@example.com")
        .property("authentication.password", "inline-token");
  }

  /** What the credential type saves, with WireMock's host in the URL for scoped API tokens. */
  private ElementTemplate credentialTemplate(String operationId) {
    return ElementTemplate.from(ELEMENT_TEMPLATE_PATH)
        .property("operationId", operationId)
        .property(
            "serviceAuthenticationConfiguration",
            """
            ={
              baseUrl: "%s",
              authentication: {
                type: "basic",
                username: "bot@example.com",
                password: "credential-token"
              }
            }
            """
                .formatted(wm.baseUrl() + GATEWAY));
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
