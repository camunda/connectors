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
package io.camunda.connector.e2e.notion;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.havingExactly;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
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
 * Applies the real Notion element template to service tasks and runs them against a WireMock
 * stand-in for the Notion API.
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
class NotionTests {

  private static final String ELEMENT_TEMPLATE_PATH =
      "../../connectors/notion/element-templates/notion-connector.json";
  private static final String TOKEN = "ntn_inline_token";
  private static final String DATA_SOURCE_ID = "248104cd-477e-80af-bc30-000bd28de8f9";
  private static final String PAGE_ID = "1429989f-e8ac-4eff-bc8f-57f56486db54";

  @RegisterExtension
  static WireMockExtension wm =
      WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

  @TempDir File tempDir;

  @Autowired CamundaClient camundaClient;

  @Test
  void createPageAddsADatabaseItemWithPropertiesAndMarkdownContent() {
    wm.stubFor(
        notion(post(urlPathEqualTo("/v1/pages")), TOKEN)
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "parent": {"data_source_id": "%s"},
                      "properties": {
                        "Name": {"title": [{"text": {"content": "Onboard Ada"}}]},
                        "Status": {"status": {"name": "Not started"}}
                      },
                      "markdown": "## Checklist\\n- Laptop"
                    }\
                    """
                        .formatted(DATA_SOURCE_ID)))
            .willReturn(
                okJson(
                    "{\"object\": \"page\", \"id\": \"%s\", \"url\": \"https://www.notion.so/x\"}"
                        .formatted(PAGE_ID))));

    File createPage =
        template("post-page")
            .property("post-page_parentId", DATA_SOURCE_ID)
            .property(
                "post-page_properties",
                "={\"Name\": {title: [{text: {content: \"Onboard \" + employeeName}}]},"
                    + " \"Status\": {status: {name: \"Not started\"}}}")
            .property("post-page_markdown", "=\"## Checklist\\n- Laptop\"")
            .property("resultExpression", "={createdPageId: response.body.id}")
            .writeTo(new File(tempDir, "create.json"));

    // Process variables named like the credential inputs must not replace the inline token.
    var test =
        run(
            apply(singleTask("createPage"), createPage, "createPage"),
            Map.of(
                "employeeName",
                "Ada",
                "serviceAuthenticationConfiguration",
                Map.of("authentication", Map.of("type", "bearer", "token", "unrelated-token")),
                "authenticationConfiguration",
                Map.of(
                    "url",
                    "https://example.com",
                    "authentication",
                    Map.of("type", "bearer", "token", "unrelated-token"))));

    assertThat(test.getProcessInstanceEvent()).hasVariable("createdPageId", PAGE_ID);
  }

  @Test
  void createPageUnderAPageSendsOnlyTheFieldsThatAreSet() {
    wm.stubFor(
        notion(post(urlPathEqualTo("/v1/pages")), TOKEN)
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "parent": {"page_id": "%s"},
                      "properties": {"title": {"title": [{"text": {"content": "Meeting notes"}}]}}
                    }\
                    """
                        .formatted(PAGE_ID)))
            .willReturn(okJson("{\"object\": \"page\", \"id\": \"%s\"}".formatted(PAGE_ID))));

    File createPage =
        template("post-page")
            .property("post-page_parentType", "page_id")
            .property("post-page_parentId", PAGE_ID)
            .property(
                "post-page_properties", "={title: {title: [{text: {content: \"Meeting notes\"}}]}}")
            .property("resultExpression", "={createdPageId: response.body.id}")
            .writeTo(new File(tempDir, "create-under-page.json"));

    // A process variable named like the empty content field must not be sent.
    var test =
        run(
            apply(singleTask("createPage"), createPage, "createPage"),
            Map.of("markdown", "leaked content"));

    assertThat(test.getProcessInstanceEvent()).hasVariable("createdPageId", PAGE_ID);
  }

  @Test
  void searchFindsADataSourceThatQueryDataSourceThenFilters() {
    wm.stubFor(
        notion(post(urlPathEqualTo("/v1/search")), TOKEN)
            .withQueryParam("filter_properties", havingExactly("title"))
            .withRequestBody(
                equalToJson(
                    """
                    {"query": "Onboarding", "filter": {"property": "object", "value": "data_source"}}
                    """))
            .willReturn(
                okJson(
                    """
                    {"object": "list", "results": [{"object": "data_source", "id": "%s"}], "has_more": false}
                    """
                        .formatted(DATA_SOURCE_ID))));
    wm.stubFor(
        notion(post(urlPathEqualTo("/v1/data_sources/" + DATA_SOURCE_ID + "/query")), TOKEN)
            // Repeated once per property. Names with spaces and URL syntax arrive unchanged.
            .withQueryParam(
                "filter_properties", havingExactly("title", "Status", "Due date", "R&D + Ops #1"))
            .withRequestBody(
                equalToJson(
                    """
                    {"filter": {"property": "Status", "status": {"equals": "In progress"}}}
                    """))
            .willReturn(
                okJson(
                    """
                    {"object": "list", "results": [{"object": "page", "id": "%s"}], "has_more": false}
                    """
                        .formatted(PAGE_ID))));

    File search =
        template("post-search")
            .property("post-search_query", "Onboarding")
            .property("post-search_objectType", "data_source")
            .property("post-search_filterProperties", "=[\"title\"]")
            .property("resultExpression", "={dataSourceId: response.body.results[1].id}")
            .writeTo(new File(tempDir, "search.json"));
    File query =
        template("post-database-query")
            .property("post-database-query_path_data_source_id", "=dataSourceId")
            .property(
                "post-database-query_filter",
                "={property: \"Status\", status: {equals: \"In progress\"}}")
            .property(
                "post-database-query_filterProperties",
                "=[\"title\", \"Status\", \"Due date\", \"R&D + Ops #1\"]")
            .property("resultExpression", "={itemIds: response.body.results.id}")
            .writeTo(new File(tempDir, "query.json"));

    BpmnModelInstance model =
        Bpmn.createProcess()
            .executable()
            .startEvent()
            .serviceTask("search")
            .serviceTask("query")
            .endEvent()
            .done();
    model = apply(model, search, "search");
    model = apply(model, query, "query");

    // Process variables named like the empty sorts and start cursor fields must not be sent.
    var test = run(model, Map.of("sorts", "leaked", "startCursor", "leaked"));

    assertThat(test.getProcessInstanceEvent())
        .hasVariable("dataSourceId", DATA_SOURCE_ID)
        .hasVariable("itemIds", List.of(PAGE_ID));
  }

  @Test
  void updatePageThenAppendContentAndCommentWithTheReusableCredential() {
    wm.stubFor(
        notion(patch(urlPathEqualTo("/v1/pages/" + PAGE_ID)), "credential-token")
            .withRequestBody(
                equalToJson("{\"properties\": {\"Status\": {\"status\": {\"name\": \"Done\"}}}}"))
            .willReturn(okJson("{\"object\": \"page\", \"id\": \"%s\"}".formatted(PAGE_ID))));
    wm.stubFor(
        notion(patch(urlPathEqualTo("/v1/pages/" + PAGE_ID + "/markdown")), "credential-token")
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "type": "insert_content",
                      "insert_content": {"content": "Approved by Ada", "position": {"type": "end"}}
                    }\
                    """))
            .willReturn(
                okJson("{\"object\": \"page_markdown\", \"id\": \"%s\"}".formatted(PAGE_ID))));
    wm.stubFor(
        notion(post(urlPathEqualTo("/v1/comments")), "credential-token")
            .withRequestBody(
                equalToJson(
                    """
                    {"parent": {"page_id": "%s"}, "markdown": "**Approved**"}
                    """
                        .formatted(PAGE_ID)))
            .willReturn(okJson("{\"object\": \"comment\", \"id\": \"c-1\"}")));

    File update =
        credentialTemplate("patch-page")
            .property("patch-page_path_page_id", "=pageId")
            .property("patch-page_properties", "={\"Status\": {status: {name: \"Done\"}}}")
            .writeTo(new File(tempDir, "update.json"));
    File append =
        credentialTemplate("update-page-markdown")
            .property("update-page-markdown_path_page_id", "=pageId")
            .property("update-page-markdown_markdown", "=\"Approved by \" + approver")
            .writeTo(new File(tempDir, "append.json"));
    File comment =
        credentialTemplate("create-a-comment")
            .property("create-a-comment_pageId", "=pageId")
            .property("create-a-comment_markdown", "**Approved**")
            .property("resultExpression", "={commentId: response.body.id}")
            .writeTo(new File(tempDir, "comment.json"));

    BpmnModelInstance model =
        Bpmn.createProcess()
            .executable()
            .startEvent()
            .serviceTask("update")
            .serviceTask("append")
            .serviceTask("comment")
            .endEvent()
            .done();
    model = apply(model, update, "update");
    model = apply(model, append, "append");
    model = apply(model, comment, "comment");

    var test = run(model, Map.of("pageId", PAGE_ID, "approver", "Ada"));

    assertThat(test.getProcessInstanceEvent()).hasVariable("commentId", "c-1");
  }

  @Test
  void getPageAndGetPageAsMarkdownReadThePage() {
    wm.stubFor(
        notion(get(urlPathEqualTo("/v1/pages/" + PAGE_ID)), TOKEN)
            .willReturn(
                okJson(
                    """
                    {"object": "page", "id": "%s", "properties": {"Status": {"status": {"name": "Done"}}}}
                    """
                        .formatted(PAGE_ID))));
    wm.stubFor(
        notion(get(urlPathEqualTo("/v1/pages/" + PAGE_ID + "/markdown")), TOKEN)
            .willReturn(
                okJson(
                    """
                    {"object": "page_markdown", "id": "%s", "markdown": "# Policy", "truncated": false}
                    """
                        .formatted(PAGE_ID))));

    File getPage =
        template("retrieve-a-page")
            .property("retrieve-a-page_path_page_id", PAGE_ID)
            .property("resultExpression", "={status: response.body.properties.Status.status.name}")
            .writeTo(new File(tempDir, "get.json"));
    File getMarkdown =
        template("retrieve-page-markdown")
            .property("retrieve-page-markdown_path_page_id", PAGE_ID)
            .property("resultExpression", "={content: response.body.markdown}")
            .writeTo(new File(tempDir, "markdown.json"));

    BpmnModelInstance model =
        Bpmn.createProcess()
            .executable()
            .startEvent()
            .serviceTask("getPage")
            .serviceTask("getMarkdown")
            .endEvent()
            .done();
    model = apply(model, getPage, "getPage");
    model = apply(model, getMarkdown, "getMarkdown");

    var test = run(model, Map.of());

    assertThat(test.getProcessInstanceEvent())
        .hasVariable("status", "Done")
        .hasVariable("content", "# Policy");
    var markdownRequest =
        wm.getAllServeEvents().stream()
            .map(e -> e.getRequest())
            .filter(r -> r.getUrl().contains("/markdown"))
            .findFirst()
            .orElseThrow();
    assertThat(markdownRequest.getQueryParams()).isEmpty();
  }

  @Test
  void aPageThatIsNotSharedWithTheIntegrationRaisesAnIncident() {
    wm.stubFor(
        notion(get(urlPathEqualTo("/v1/pages/" + PAGE_ID)), TOKEN)
            .willReturn(
                aResponse()
                    .withStatus(404)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        """
                        {"object": "error", "status": 404, "code": "object_not_found",
                         "message": "Could not find page with ID: %s. Make sure the relevant pages and databases are shared with your integration."}
                        """
                            .formatted(PAGE_ID))));

    File getPage =
        template("retrieve-a-page")
            .property("retrieve-a-page_path_page_id", PAGE_ID)
            .writeTo(new File(tempDir, "not-shared.json"));

    ZeebeTest.with(camundaClient)
        .deploy(apply(singleTask("getPage"), getPage, "getPage"))
        .createInstance()
        .waitForActiveIncidents();
  }

  /** Matches what every Notion call must send: the bearer token and the pinned API version. */
  private static MappingBuilder notion(MappingBuilder request, String token) {
    return request
        .withHeader("Authorization", equalTo("Bearer " + token))
        .withHeader("Notion-Version", equalTo("2026-12-01"));
  }

  /** Points the hidden base URL at WireMock and authenticates with the inline token. */
  private ElementTemplate template(String operationId) {
    return ElementTemplate.from(ELEMENT_TEMPLATE_PATH)
        .property("operationId", operationId)
        .property("baseUrl", wm.baseUrl())
        .property("authentication.token", TOKEN);
  }

  /** Points the hidden base URL at WireMock and authenticates with a reusable credential. */
  private ElementTemplate credentialTemplate(String operationId) {
    return ElementTemplate.from(ELEMENT_TEMPLATE_PATH)
        .property("operationId", operationId)
        .property("baseUrl", wm.baseUrl())
        .property(
            "serviceAuthenticationConfiguration",
            "={authentication: {type: \"bearer\", token: \"credential-token\"}}");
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
