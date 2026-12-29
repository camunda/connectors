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
package io.camunda.connector.e2e;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static io.camunda.process.test.api.CamundaAssert.assertThat;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.camunda.client.CamundaClient;
import io.camunda.connector.e2e.app.TestConnectorRuntimeApplication;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.process.test.api.CamundaSpringProcessTest;
import io.camunda.zeebe.model.bpmn.Bpmn;
import java.io.File;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Applies the GitHub outbound template to a one-task process and checks the request that reaches
 * the (mocked) GitHub API. Body checks are strict, so an unexpected {@code null} fails the test.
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
public class GitHubTests {

  private static final String ELEMENT_TEMPLATE_PATH =
      "../../connectors/github/element-templates/github-connector.json";
  private static final String TASK_ID = "githubTask";
  private static final String REPO_PATH = "/repos/camunda/connectors";
  private static final String ISSUE_PATH = REPO_PATH + "/issues/42";

  // Real comment IDs no longer fit into an int
  private static final long COMMENT_ID = 3012345678L;

  @RegisterExtension
  static WireMockExtension wm =
      WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

  @TempDir File tempDir;

  @Autowired CamundaClient camundaClient;

  @Test
  void updateIssueSendsOnlyFilledFields() {
    var template =
        issueTemplate("updateIssue")
            .propertyByBinding("issueNumber", "=42")
            .propertyByBinding("issueLabels", "=[\"bug\"]");

    runPatch(template, ISSUE_PATH);

    verifyPatch(ISSUE_PATH, "{\"labels\": [\"bug\"]}");
  }

  @Test
  void updateIssueSetsMilestone() {
    var template =
        issueTemplate("updateIssue")
            .propertyByBinding("issueNumber", "=42")
            .propertyByBinding("issueMilestone", "=5");

    runPatch(template, ISSUE_PATH);

    verifyPatch(ISSUE_PATH, "{\"milestone\": 5}");
  }

  @Test
  void updateIssueRemovesMilestone() {
    var template =
        issueTemplate("updateIssue")
            .propertyByBinding("issueNumber", "=42")
            .property("removeMilestone", "=true");

    runPatch(template, ISSUE_PATH);

    verifyPatch(ISSUE_PATH, "{\"milestone\": null}");
  }

  @Test
  void updateIssueClearsFieldsSetToEmptyValues() {
    var template =
        issueTemplate("updateIssue")
            .propertyByBinding("issueNumber", "=42")
            .propertyByBinding("githubBody", "=\"\"")
            .propertyByBinding("issueAssignees", "=[]")
            .propertyByBinding("issueLabels", "=[]");

    runPatch(template, ISSUE_PATH);

    verifyPatch(ISSUE_PATH, "{\"body\": \"\", \"assignees\": [], \"labels\": []}");
  }

  @Test
  void updateIssueClosesWithReason() {
    var template =
        issueTemplate("updateIssue")
            .propertyByBinding("issueNumber", "=42")
            .property("newIssueState", "closed")
            .property("newIssueStateReason", "not_planned");

    runPatch(template, ISSUE_PATH);

    verifyPatch(ISSUE_PATH, "{\"state\": \"closed\", \"state_reason\": \"not_planned\"}");
  }

  @Test
  void updateIssueReopensWithoutReason() {
    var template =
        issueTemplate("updateIssue")
            .propertyByBinding("issueNumber", "=42")
            .property("newIssueState", "open");

    runPatch(template, ISSUE_PATH);

    verifyPatch(ISSUE_PATH, "{\"state\": \"open\"}");
  }

  @Test
  void createIssueSendsOnlyFilledFields() {
    var path = REPO_PATH + "/issues";
    var template = issueTemplate("createIssue").propertyByBinding("issueTitle", "Bug");

    runPost(template, path);

    verifyPost(path, "{\"title\": \"Bug\"}");
  }

  @Test
  void createIssueSendsAllFilledFields() {
    var path = REPO_PATH + "/issues";
    var template =
        issueTemplate("createIssue")
            .propertyByBinding("issueTitle", "Bug")
            .propertyByBinding("githubBody", "Details")
            .propertyByBinding("issueAssignees", "=[\"octocat\"]")
            .propertyByBinding("issueLabels", "=[\"bug\"]")
            .propertyByBinding("issueMilestone", "=5");

    runPost(template, path);

    verifyPost(
        path,
        """
        {"title": "Bug", "body": "Details", "assignees": ["octocat"], "labels": ["bug"], "milestone": 5}
        """);
  }

  @Test
  void createReleaseSendsOnlyFilledFields() {
    var path = REPO_PATH + "/releases";
    var template =
        template("releases", "releaseOperationType", "createRelease")
            .propertyByBinding("tagName", "v1");

    runPost(template, path);

    verifyPost(path, "{\"tag_name\": \"v1\", \"make_latest\": \"true\"}");
  }

  @Test
  void createReleaseSendsAllFilledFields() {
    var path = REPO_PATH + "/releases";
    var template =
        template("releases", "releaseOperationType", "createRelease")
            .propertyByBinding("tagName", "v1")
            .propertyByBinding("releaseName", "First")
            .propertyByBinding("githubBody", "Notes")
            .property("makeLatest", "false");

    runPost(template, path);

    verifyPost(
        path,
        """
        {"tag_name": "v1", "name": "First", "body": "Notes", "make_latest": "false"}
        """);
  }

  @Test
  void createIssueCommentMapsTheComment() {
    var path = ISSUE_PATH + "/comments";
    wm.stubFor(
        post(urlEqualTo(path))
            .willReturn(ResponseDefinitionBuilder.okForJson(Map.of("id", COMMENT_ID))));
    var template =
        issueTemplate("createIssueComment")
            .propertyByBinding("issueNumber", "=42")
            .propertyByBinding("githubBody", "In progress");

    var test = run(template);

    wm.verify(
        postRequestedFor(urlEqualTo(path))
            .withRequestBody(equalToJson("{\"body\": \"In progress\"}")));
    assertThat(test.getProcessInstanceEvent())
        .hasVariable("createdComment", Map.of("id", COMMENT_ID));
  }

  @Test
  void updateIssueCommentUsesTheCommentId() {
    var path = REPO_PATH + "/issues/comments/" + COMMENT_ID;
    var template =
        issueTemplate("updateIssueComment")
            .propertyByBinding("issueCommentId", "=" + COMMENT_ID)
            .propertyByBinding("githubBody", "Done");

    var test = runPatch(template, path);

    verifyPatch(path, "{\"body\": \"Done\"}");
    assertThat(test.getProcessInstanceEvent())
        .hasVariable("updatedComment", Map.of("id", COMMENT_ID));
  }

  @Test
  void updateReleaseSendsOnlyFilledFields() {
    var path = REPO_PATH + "/releases/7";
    var template =
        template("releases", "releaseOperationType", "updateRelease")
            .propertyByBinding("releaseId", "7")
            .propertyByBinding("tagName", "v1");

    runPatch(template, path);

    verifyPatch(path, "{\"tag_name\": \"v1\", \"make_latest\": \"true\"}");
  }

  @Test
  void updateRepositorySendsOnlyFilledFields() {
    runPatch(template("repositories", "reposOperationType", "updateRepo"), REPO_PATH);

    verifyPatch(REPO_PATH, "{\"visibility\": \"private\"}");
  }

  @Test
  void updateLabelSendsOnlyFilledFields() {
    var path = REPO_PATH + "/labels/bug";
    var template =
        template("labels", "labelOperationType", "updateLabel")
            .propertyByBinding("labelName", "bug")
            .propertyByBinding("labelColor", "ff0000");

    runPatch(template, path);

    verifyPatch(path, "{\"color\": \"ff0000\"}");
  }

  private static ElementTemplate issueTemplate(String operation) {
    return template("issues", "issueOperationType", operation);
  }

  private static ElementTemplate template(String group, String operationId, String operation) {
    return ElementTemplate.from(ELEMENT_TEMPLATE_PATH)
        .property("operationGroup", group)
        .property(operationId, operation)
        .property("authentication.pat", "github-token")
        .propertyByBinding("baseUrl", "http://localhost:" + wm.getPort())
        .propertyByBinding("owner", "camunda")
        .propertyByBinding("repo", "connectors");
  }

  private ZeebeTest runPatch(ElementTemplate template, String path) {
    wm.stubFor(
        patch(urlEqualTo(path))
            .willReturn(ResponseDefinitionBuilder.okForJson(Map.of("id", COMMENT_ID))));
    return run(template);
  }

  private ZeebeTest runPost(ElementTemplate template, String path) {
    wm.stubFor(
        post(urlEqualTo(path))
            .willReturn(ResponseDefinitionBuilder.okForJson(Map.of("id", COMMENT_ID))));
    return run(template);
  }

  private static void verifyPost(String path, String expectedBody) {
    wm.verify(
        postRequestedFor(urlEqualTo(path))
            .withRequestBody(equalToJson(expectedBody, false, false)));
  }

  private static void verifyPatch(String path, String expectedBody) {
    wm.verify(
        patchRequestedFor(urlEqualTo(path))
            .withHeader("Authorization", equalTo("Bearer github-token"))
            .withRequestBody(equalToJson(expectedBody, false, false)));
  }

  private ZeebeTest run(ElementTemplate template) {
    var templateFile = template.writeTo(new File(tempDir, "template.json"));
    var process =
        Bpmn.createProcess().executable().startEvent().serviceTask(TASK_ID).endEvent().done();
    var model =
        new BpmnFile(process)
            .writeToFile(new File(tempDir, "test.bpmn"))
            .apply(templateFile, TASK_ID, new File(tempDir, "result.bpmn"));
    return ZeebeTest.with(camundaClient).deploy(model).createInstance().waitForProcessCompletion();
  }
}
