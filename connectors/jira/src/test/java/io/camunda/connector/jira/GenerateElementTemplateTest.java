/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.jira;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.generator.dsl.ConfigurationProperty;
import io.camunda.connector.generator.dsl.ConfigurationTemplate;
import io.camunda.connector.generator.dsl.DropdownProperty;
import io.camunda.connector.generator.dsl.DropdownProperty.DropdownChoice;
import io.camunda.connector.generator.dsl.ElementTemplate;
import io.camunda.connector.generator.dsl.HiddenProperty;
import io.camunda.connector.generator.dsl.Property;
import io.camunda.connector.generator.dsl.PropertyBinding.ConfigurationTemplateProperty;
import io.camunda.connector.generator.dsl.PropertyBinding.ZeebeInput;
import io.camunda.connector.generator.dsl.PropertyBinding.ZeebeTaskDefinition;
import io.camunda.connector.generator.dsl.PropertyCondition;
import io.camunda.connector.generator.dsl.PropertyCondition.AllMatch;
import io.camunda.connector.generator.dsl.PropertyCondition.Equals;
import io.camunda.connector.generator.dsl.PropertyCondition.IsEmpty;
import io.camunda.connector.generator.dsl.PropertyCondition.OneOf;
import io.camunda.connector.generator.java.annotation.FeelMode;
import io.camunda.connector.generator.java.json.ElementTemplateModule;
import io.camunda.connector.generator.openapi.OpenApiOutboundTemplateGenerator;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.camunda.feel.api.FeelEngineApi;
import org.camunda.feel.api.FeelEngineBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Guards the committed template against drift (nothing in the build reruns {@link
 * GenerateElementTemplate}) and pins the curation decisions that the raw OpenAPI output gets wrong.
 */
class GenerateElementTemplateTest {

  private static final FeelEngineApi FEEL = FeelEngineBuilder.forJava().build();

  private static final PropertyCondition NO_CREDENTIAL =
      new IsEmpty(GenerateElementTemplate.CREDENTIAL_CHOOSER_ID, true);
  private static final PropertyCondition CREDENTIAL_CHOSEN =
      new IsEmpty(GenerateElementTemplate.CREDENTIAL_CHOOSER_ID, false);

  private static ElementTemplate template;

  @BeforeAll
  static void generateTemplate() throws Exception {
    template = GenerateElementTemplate.generate();
  }

  @Test
  void generatedTemplateMatchesCommittedJson() throws Exception {
    ObjectMapper mapper = new ObjectMapper().registerModule(new ElementTemplateModule());

    JsonNode generated = mapper.readTree(mapper.writeValueAsString(template));
    JsonNode committed =
        mapper.readTree(Files.readString(GenerateElementTemplate.templateOutputPath()));

    assertThat(generated)
        .as(
            "element-templates/jira-connector.json is stale -- rerun `mvn -pl"
                + " connectors/jira test-compile exec:java"
                + " -Dexec.mainClass=io.camunda.connector.jira.GenerateElementTemplate"
                + " -Dexec.classpathScope=test` and commit the result, bumping TEMPLATE_VERSION"
                + " and archiving the previous version first if that version has been released")
        .isEqualTo(committed);
  }

  @Test
  void runsAsHttpJson() {
    assertThat(template.properties())
        .filteredOn(p -> p.getBinding() instanceof ZeebeTaskDefinition)
        .extracting(Property::getValue)
        .contains("io.camunda:http-json:1");
    assertThat(template.engines().camunda()).isEqualTo("^8.11");
  }

  @Test
  void offersExactlyTheCuratedOperationsWithAPresetEach() {
    DropdownProperty operation = (DropdownProperty) property("operationId");

    assertThat(operation.getChoices())
        .extracting(DropdownChoice::value)
        .containsExactlyElementsOf(GenerateElementTemplate.OPERATION_IDS);
    assertThat(operation.getChoices())
        .extracting(DropdownChoice::name)
        .containsExactly(
            "Create issue",
            "Get issue",
            "Edit issue",
            "Search issues (JQL)",
            "Add comment",
            "Get transitions",
            "Transition issue",
            "Assign issue",
            "Link issues",
            "Find users");
    assertThat(template.presets())
        .extracting(p -> p.properties().get("operationId"))
        .containsExactlyElementsOf(GenerateElementTemplate.OPERATION_IDS);
  }

  @Test
  void openApiGeneratorSupportsEveryCuratedOperation() throws Exception {
    var source = GenerateElementTemplate.generationSource();

    assertThat(new OpenApiOutboundTemplateGenerator(false).operations(source))
        .hasSize(GenerateElementTemplate.OPERATION_IDS.size())
        .allSatisfy(op -> assertThat(op.supported()).as(op.id()).isTrue());
  }

  @Test
  void overlayGivesEachEndpointItsOperationId() throws Exception {
    Map<String, String> endpoints = new TreeMap<>();
    for (var path : GenerateElementTemplate.patchedSpec().path("paths").properties()) {
      for (var method : path.getValue().properties()) {
        if (method.getValue().has("operationId")) {
          endpoints.put(
              method.getValue().path("operationId").asText(),
              method.getKey().toUpperCase() + " " + path.getKey());
        }
      }
    }

    assertThat(endpoints)
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "create-issue", "POST /rest/api/3/issue",
                "get-issue", "GET /rest/api/3/issue/{issueIdOrKey}",
                "edit-issue", "PUT /rest/api/3/issue/{issueIdOrKey}",
                "search-issues", "POST /rest/api/3/search/jql",
                "add-comment", "POST /rest/api/3/issue/{issueIdOrKey}/comment",
                "get-transitions", "GET /rest/api/3/issue/{issueIdOrKey}/transitions",
                "transition-issue", "POST /rest/api/3/issue/{issueIdOrKey}/transitions",
                "assign-issue", "PUT /rest/api/3/issue/{issueIdOrKey}/assignee",
                "link-issues", "POST /rest/api/3/issueLink",
                "find-users", "GET /rest/api/3/user/search"));
  }

  @Test
  void noCuratedOperationIsDeprecated() throws Exception {
    for (JsonNode path : GenerateElementTemplate.patchedSpec().path("paths")) {
      for (JsonNode operation : path) {
        assertThat(operation.path("deprecated").asBoolean())
            .as(operation.path("operationId").asText())
            .isFalse();
      }
    }
  }

  @Test
  void requestBodiesOnlyHoldWritableFieldsOfTheSpec() throws Exception {
    // Fails after a spec refresh that renames a field, and when a body misspells one.
    JsonNode spec = GenerateElementTemplate.patchedSpec();
    JsonNode schemas = spec.at("/components/schemas");
    for (String operation : List.of("create-issue", "edit-issue", "transition-issue")) {
      assertWritable(schemas.path("IssueUpdateDetails"), body(operation, allFields(operation)));
    }
    assertWritable(
        schemas.path("SearchAndReconcileRequestBean"),
        body("search-issues", allFields("search-issues")));
    assertWritable(schemas.path("Comment"), body("add-comment", allFields("add-comment")));
    assertWritable(schemas.path("User"), body("assign-issue", allFields("assign-issue")));
    Map<String, Object> link = body("link-issues", allFields("link-issues"));
    assertWritable(schemas.path("LinkIssueRequestJsonBean"), link);
    assertThat(link).containsOnlyKeys("type", "inwardIssue", "outwardIssue", "comment");
    assertWritable(schemas.path("Comment"), link.get("comment"));

    // The spec has no schema for the fields of an issue, only an example.
    JsonNode example =
        spec.path("paths")
            .path("/rest/api/3/issue")
            .at("/post/requestBody/content/application~1json/example/fields");
    assertThat(issueFields("create-issue", allFields("create-issue")))
        .hasSize(8)
        .allSatisfy((name, value) -> assertThat(example.has(name)).as(name).isTrue());
  }

  @Test
  void queryParametersAreThoseOfTheSpec() throws Exception {
    JsonNode paths = GenerateElementTemplate.patchedSpec().path("paths");
    Map<String, JsonNode> operations =
        Map.of(
            "get-issue", paths.path("/rest/api/3/issue/{issueIdOrKey}").path("get"),
            "edit-issue", paths.path("/rest/api/3/issue/{issueIdOrKey}").path("put"),
            "get-transitions",
                paths.path("/rest/api/3/issue/{issueIdOrKey}/transitions").path("get"),
            "find-users", paths.path("/rest/api/3/user/search").path("get"));

    operations.forEach((operation, spec) -> {
      List<String> known = new ArrayList<>();
      for (JsonNode parameter : spec.path("parameters")) {
        if ("query".equals(parameter.path("in").asText())) {
          known.add(parameter.path("name").asText());
        }
      }
      Map<String, Object> variables = allFields(operation);
      variables.replace("screenFields", "true");
      assertThat(evaluate(operation + "_$queryParameters", variables).keySet())
          .as(operation)
          .isNotEmpty()
          .isSubsetOf(known);
    });
  }

  @Test
  void offersAReusableJiraCredential() {
    ConfigurationTemplate credential = template.configurationTemplates().getFirst();

    assertThat(template.configurationTemplates()).hasSize(1);
    assertThat(credential.id()).isEqualTo("io.camunda.connectors:jira-authentication:1");
    assertThat(credential.properties())
        .extracting(p -> ((ConfigurationTemplateProperty) p.getBinding()).name())
        .containsExactly(
            "baseUrl", "authentication.type", "authentication.username", "authentication.password");
    assertThat(credential.properties().get(1).getValue()).isEqualTo("basic");
    assertThat(credential.properties())
        .filteredOn(p -> Boolean.TRUE.equals(p.getSecret()))
        .extracting(Property::getId)
        .containsExactly("authentication.password");

    assertThat(property(GenerateElementTemplate.CREDENTIAL_CHOOSER_ID))
        .isInstanceOfSatisfying(
            ConfigurationProperty.class,
            chooser -> {
              assertThat(chooser.getConfigurationTemplate()).isEqualTo(credential.id());
              assertThat(chooser.getBinding())
                  .isEqualTo(new ZeebeInput("serviceAuthenticationConfiguration"));
              // An empty chooser still maps its input to null, so a process variable of the
              // same name cannot replace the inline fields.
              assertThat(chooser.getOptional()).isFalse();
            });
  }

  @ParameterizedTest
  @CsvSource({
    "https://acme.atlassian.net,true",
    "https://api.atlassian.com/ex/jira/11223344-a1b2-3b33-c444-def123456789,true",
    "camunda.secrets.JIRA_URL,true",
    "https://acme.atlassian.net/,false",
    "https://acme.atlassian.net/jira,false",
    "http://acme.atlassian.net,false",
    "acme.atlassian.net,false",
    "https://acme.atlassian.net?x,false",
    "https://acme.atlassian.net#x,false",
    "https://acme.atlassian.net@evil.example,false",
    "'https://acme.atlassian.net ',false"
  })
  void theCredentialAcceptsOnlyASiteUrlOrASecret(String value, boolean valid) {
    // Only syntax that JavaScript regular expressions share: Modeler evaluates the pattern.
    Property siteUrl = template.configurationTemplates().getFirst().properties().getFirst();
    assertThat(value.matches(siteUrl.getConstraints().pattern().value())).isEqualTo(valid);
  }

  @ParameterizedTest
  @CsvSource({
    "https://acme.atlassian.net,true",
    "https://api.atlassian.com/ex/jira/11223344-a1b2-3b33-c444-def123456789,true",
    "=site,true",
    "=camunda.secrets.JIRA_URL,false",
    "= camunda.secrets.JIRA_URL,false",
    "{{secrets.JIRA_URL}},true",
    "{{ secrets.JIRA_URL }},true",
    "{{secrets.jira.url}},true",
    "{{secrets.jira/base-url}},true",
    "{{secrets.}},false",
    "{{secrets.jira url}},false",
    "{{secrets.JIRA_URL}}/jira,false",
    "{{secrets.JIRA_URL}}{{secrets.JIRA_PATH}},false",
    "https://acme.atlassian.net/,false",
    "acme.atlassian.net,false",
    "https://acme.atlassian.net?x,false",
    "https://acme.atlassian.net#x,false"
  })
  void theTaskAcceptsASiteUrlAnExpressionOrASecret(String value, boolean valid) {
    assertThat(value.matches(property("siteUrl").getConstraints().pattern().value()))
        .isEqualTo(valid);
  }

  @Test
  void onlyRequiredFieldsHaveAPattern() {
    List<Property> all = new ArrayList<>(template.properties());
    all.addAll(template.configurationTemplates().getFirst().properties());
    assertThat(all)
        .filteredOn(p -> p.getConstraints() != null && p.getConstraints().pattern() != null)
        .isNotEmpty()
        .allSatisfy(p -> assertThat(p.getConstraints().notEmpty()).as(p.getId()).isTrue());
  }

  @Test
  void theBaseUrlIsAlwaysASiteUrl() {
    for (String siteUrl :
        List.of(
            "https://acme.atlassian.net",
            "https://api.atlassian.com/ex/jira/11223344-a1b2",
            "{{secrets.JIRA_URL}}",
            "{{ secrets.jira.url }}",
            "{{secrets.jira/base-url}}")) {
      assertThat(evaluateFeel("baseUrl", Map.of("siteUrl", siteUrl))).isEqualTo(siteUrl);
    }
    for (String siteUrl :
        Arrays.asList(
            null,
            "",
            "acme",
            "http://acme.atlassian.net",
            "https://acme.atlassian.net/",
            "https://acme.atlassian.net?a=",
            "https://acme.atlassian.net#",
            "{{secrets.JIRA_URL}}/jira",
            "{{secrets.JIRA_URL}}{{secrets.JIRA_PATH}}",
            // What =camunda.secrets.JIRA_URL gives. The engine would not replace it in the URL.
            "camunda.secrets.JIRA_URL")) {
      Map<String, Object> variables = new HashMap<>();
      variables.put("siteUrl", siteUrl);
      assertThat(failureMessage("baseUrl", variables))
          .as(String.valueOf(siteUrl))
          .contains("Site URL is empty, a camunda.secrets reference, or not a URL like");
    }
  }

  @Test
  void hidesTheInlineAuthenticationOnceACredentialIsBound() {
    for (String id :
        List.of(
            "siteUrl",
            "baseUrl",
            "authentication.type",
            "authentication.username",
            "authentication.password")) {
      assertThat(property(id).getCondition()).as(id).isEqualTo(NO_CREDENTIAL);
    }
    assertThat(property("authentication.type").getValue()).isEqualTo("basic");
    assertThat(property("authentication.password").getSecret()).isTrue();
  }

  @Test
  void mapsTheInputsThatWouldReplaceTheCredentialOrTheUrlToNull() {
    assertNullInput("authenticationConfiguration", "authenticationConfiguration", null);
    assertNullInput("authenticationFromCredential", "authentication", CREDENTIAL_CHOSEN);
    assertNullInput("urlFromCredential", "url", CREDENTIAL_CHOSEN);
    assertNullInput("relativeUrlWithoutCredential", "relativeUrl", NO_CREDENTIAL);

    assertThat(property("relativeUrl").getValue()).isEqualTo("=operationPath");
    assertThat(property("relativeUrl").getCondition()).isEqualTo(CREDENTIAL_CHOSEN);
    assertThat(property("url").getValue()).isEqualTo("= baseUrl + operationPath");
    assertThat(property("url").getCondition()).isEqualTo(NO_CREDENTIAL);
  }

  @Test
  void everyOperationMapsPathHeadersQueryBodyAndMethodOnce() {
    // An input that an operation does not map would read a process variable of the same name.
    for (String input : List.of("operationPath", "headers", "queryParameters", "body", "method")) {
      assertThat(template.properties())
          .filteredOn(p -> new ZeebeInput(input).equals(p.getBinding()))
          .allSatisfy(p -> assertThat(p).isInstanceOf(HiddenProperty.class))
          .extracting(p -> ((Equals) p.getCondition()).equals())
          .as(input)
          .containsExactlyInAnyOrderElementsOf(GenerateElementTemplate.OPERATION_IDS);
    }
    for (String operation : GenerateElementTemplate.OPERATION_IDS) {
      if (GenerateElementTemplate.WITH_BODY.contains(operation)) {
        assertThat(property(operation + "_body").getValue()).isNotEqualTo("=null");
      } else {
        assertThat(property(operation + "_body").getValue()).isEqualTo("=null");
      }
    }
  }

  @Test
  void noVisibleFieldIsOptional() {
    // An optional field left empty creates no input mapping, so a hidden body or path would read a
    // process variable of the same name. A non-optional field maps its input to null.
    assertThat(template.properties())
        .filteredOn(p ->
            Set.of("parameters", "authentication", "timeout")
                .contains(String.valueOf(p.getGroup())))
        .filteredOn(p -> !(p instanceof HiddenProperty))
        .isNotEmpty()
        .allSatisfy(p -> assertThat(p.getOptional()).as(p.getId()).isNotEqualTo(Boolean.TRUE));
  }

  @Test
  void hiddenInputsComeAfterTheFieldsTheyRead() {
    // Zeebe applies input mappings in order: a mapping placed before its inputs would read nulls.
    List<Property> properties = template.properties();
    int checked = 0;
    for (Property field : properties) {
      if (field instanceof HiddenProperty || !"parameters".equals(field.getGroup())) {
        continue;
      }
      List<Property> readers =
          properties.stream()
              .filter(HiddenProperty.class::isInstance)
              .filter(p -> operationOf(field).equals(operationOf(p)))
              .filter(p -> reads(p, ((ZeebeInput) field.getBinding()).name()))
              .toList();
      assertThat(readers)
          .as("inputs that read " + field.getId())
          .isNotEmpty()
          .allSatisfy(reader ->
              assertThat(properties.indexOf(field))
                  .as(field.getId() + " before " + reader.getId())
                  .isLessThan(properties.indexOf(reader)));
      checked++;
    }
    assertThat(checked).isGreaterThan(40);
    assertOrder("siteUrl", "baseUrl");
    assertOrder("baseUrl", "url");
    assertOrder("get-issue_$path", "relativeUrl");
  }

  @Test
  void placeholdersOfFeelFieldsHaveNoEqualsSign() {
    // Modeler adds the "=" of a FEEL-required field itself, so a placeholder with one asks for
    // "==".
    assertThat(template.properties())
        .filteredOn(p -> p.getFeel() == FeelMode.required && p.getPlaceholder() != null)
        .hasSize(11)
        .allSatisfy(p -> assertThat(p.getPlaceholder()).as(p.getId()).doesNotStartWith("="))
        .allSatisfy(p ->
            assertThat(FEEL.parseExpression(p.getPlaceholder()).isSuccess())
                .as(p.getId())
                .isTrue());
  }

  @Test
  void onlyWritesThatCreateSomethingDefaultToZeroRetries() {
    Property retries = property("retryCount");
    Property notIdempotent = property("retryCountNotIdempotent");

    assertThat(notIdempotent.getValue()).isEqualTo("0");
    assertThat(notIdempotent.getCondition())
        .isEqualTo(
            new OneOf(
                "operationId",
                List.of("create-issue", "add-comment", "transition-issue", "link-issues")));
    assertThat(notIdempotent.getBinding()).isEqualTo(retries.getBinding());
    assertThat(retries.getValue()).isEqualTo("3");
    List<String> covered = new ArrayList<>(((OneOf) retries.getCondition()).oneOf());
    covered.addAll(((OneOf) notIdempotent.getCondition()).oneOf());
    assertThat(covered).containsExactlyInAnyOrderElementsOf(GenerateElementTemplate.OPERATION_IDS);
  }

  @Test
  void emptyFieldsAreLeftOutOfANewIssue() {
    // "value", "v" and "line" are also names of process variables, which must not stand in for an
    // empty field.
    Map<String, Object> variables = newIssue();
    variables.putAll(
        Map.of("value", "process variable", "v", "process variable", "line", "process variable"));
    variables.put("priority", "");

    assertThat(issueFields("create-issue", variables))
        .containsOnly(
            Map.entry("project", Map.of("key", "PROJ")),
            Map.entry("issuetype", Map.of("name", "Task")),
            Map.entry("summary", "Set up a laptop"));
  }

  @Test
  void aNewIssueHoldsAllFieldsInTheFormThatJiraExpects() {
    Map<String, Object> variables = newIssue();
    variables.putAll(
        Map.of(
            "issueType",
            10001,
            "summary",
            4711,
            "description",
            "Hi",
            "assigneeId",
            "712020:abc",
            "priority",
            "2",
            "labels",
            List.of("it", "vip"),
            "dueDate",
            LocalDate.of(2026, 1, 31),
            "additionalFields",
            Map.of("customfield_10050", "x")));

    assertThat(issueFields("create-issue", variables))
        .containsOnly(
            Map.entry("project", Map.of("key", "PROJ")),
            Map.entry("issuetype", Map.of("id", "10001")),
            Map.entry("summary", "4711"),
            Map.entry("description", document(paragraph("Hi"))),
            Map.entry("assignee", Map.of("id", "712020:abc")),
            Map.entry("priority", Map.of("id", "2")),
            Map.entry("labels", List.of("it", "vip")),
            Map.entry("duedate", "2026-01-31"),
            Map.entry("customfield_10050", "x"));
  }

  @Test
  void anUnusableValueInANewIssueFailsTheTask() {
    Map<String, Object> valid = newIssue();
    for (String empty : Arrays.asList(null, "")) {
      assertBodyFails("create-issue", valid, "projectKey", empty, "Project key is empty");
      assertBodyFails("create-issue", valid, "issueType", empty, "Issue type is empty");
      assertBodyFails("create-issue", valid, "summary", empty, "Summary is empty");
    }
    assertBodyFails(
        "create-issue",
        valid,
        "labels",
        Arrays.asList("a", null),
        "Labels contains an empty value");
    assertBodyFails(
        "create-issue", valid, "descriptionAdf", "text", "Description (ADF) is not a FEEL context");
    assertBodyFails(
        "create-issue",
        valid,
        "additionalFields",
        List.of(1),
        "Additional fields is not a FEEL context");
  }

  @Test
  void plainTextBecomesOneParagraphPerLine() {
    Map<String, Object> variables = nulls("add-comment");
    variables.put("comment", "First \"line\" \\n\r\n\n{third}\n");
    assertThat(body("add-comment", variables))
        .containsOnly(
            Map.entry(
                "body",
                document(
                    paragraph("First \"line\" \\n"),
                    // Jira rejects an empty text node.
                    emptyParagraph(),
                    paragraph("{third}"),
                    emptyParagraph())));
    variables.put("comment", 42);
    assertThat(body("add-comment", variables)).containsEntry("body", document(paragraph("42")));
  }

  @Test
  void adfIsUsedInsteadOfPlainText() {
    Map<String, Object> adf = document(paragraph("Rich"));
    for (String operation : List.of("add-comment", "transition-issue", "link-issues")) {
      Map<String, Object> variables = allFields(operation);
      variables.putAll(Map.of("comment", "Plain", "commentAdf", adf));
      assertThat(body(operation, variables).toString()).contains("Rich").doesNotContain("Plain");
      assertBodyFails(
          operation, variables, "commentAdf", "text", "Comment (ADF) is not a FEEL context");
    }
    Map<String, Object> issue = newIssue();
    issue.putAll(Map.of("description", "Plain", "descriptionAdf", adf));
    assertThat(issueFields("create-issue", issue)).containsEntry("description", adf);
  }

  @Test
  void aCommentNeedsAText() {
    Map<String, Object> variables = nulls("add-comment");
    assertBodyFails("add-comment", variables, "comment", null, "Add comment needs a comment");
    assertBodyFails("add-comment", variables, "comment", "", "Add comment needs a comment");
  }

  @Test
  void anEditSendsOnlyTheFieldsThatAreSet() {
    Map<String, Object> variables = nulls("edit-issue");
    assertThat(failureMessage("edit-issue_body", variables))
        .contains("Edit issue needs at least one field to change");
    variables.put("additionalFields", Map.of());
    assertThat(failureMessage("edit-issue_body", variables))
        .contains("Edit issue needs at least one field to change");

    variables.put("labels", List.of());
    assertThat(issueFields("edit-issue", variables)).containsOnly(Map.entry("labels", List.of()));
    variables.put("labels", "vip");
    assertThat(issueFields("edit-issue", variables))
        .containsOnly(Map.entry("labels", List.of("vip")));
    assertThat(evaluate("edit-issue_$queryParameters", variables))
        .containsOnly(Map.entry("returnIssue", "true"));
  }

  @Test
  void additionalFieldsOverrideTheOthersAndCanClearAField() {
    Map<String, Object> additional = new HashMap<>();
    additional.put("description", null);
    additional.put("priority", Map.of("name", "Low"));
    Map<String, Object> variables = nulls("edit-issue");
    variables.putAll(
        Map.of("description", "Old", "priority", "High", "additionalFields", additional));

    assertThat(issueFields("edit-issue", variables))
        .containsEntry("description", null)
        .containsEntry("priority", Map.of("name", "Low"))
        .hasSize(2);
  }

  @Test
  void aSearchSendsListsAndNumbers() {
    Map<String, Object> variables = nulls("search-issues");
    variables.put("jql", "project = PROJ");
    assertThat(body("search-issues", variables)).containsOnly(Map.entry("jql", "project = PROJ"));

    variables.putAll(
        Map.of(
            "fields", " summary, status ,",
            "maxResults", "100",
            "nextPageToken", "token==",
            "reconcileIssues", List.of("10001", 10002)));
    Map<String, Object> body = body("search-issues", variables);
    assertThat(body)
        .containsOnlyKeys("jql", "fields", "maxResults", "nextPageToken", "reconcileIssues")
        .containsEntry("fields", List.of("summary", "status"))
        .containsEntry("nextPageToken", "token==");
    assertThat(((Number) body.get("maxResults")).intValue()).isEqualTo(100);
    assertThat((List<?>) body.get("reconcileIssues"))
        .extracting(id -> ((Number) id).longValue())
        .containsExactly(10001L, 10002L);
    variables.put("fields", List.of("summary", "duedate"));
    assertThat(body("search-issues", variables))
        .containsEntry("fields", List.of("summary", "duedate"));
    assertThat(property("search-issues_fields").getValue())
        .isEqualTo("summary,status,assignee,priority");
  }

  @Test
  void anUnusableValueInASearchFailsTheTask() {
    Map<String, Object> valid = nulls("search-issues");
    valid.put("jql", "project = PROJ");
    assertBodyFails("search-issues", valid, "jql", null, "JQL is empty");
    assertBodyFails("search-issues", valid, "jql", "", "JQL is empty");
    assertBodyFails("search-issues", valid, "maxResults", "all", "Page size is not a number");
    assertBodyFails(
        "search-issues",
        valid,
        "fields",
        Collections.singletonList(null),
        "Fields contains an empty value");
    assertBodyFails(
        "search-issues",
        valid,
        "reconcileIssues",
        Collections.singletonList(null),
        "Issues to reconcile contains an empty value");
    assertBodyFails(
        "search-issues",
        valid,
        "reconcileIssues",
        List.of("PROJ-1"),
        "An ID in Issues to reconcile is not a number");
  }

  @Test
  void aTransitionSendsFieldsAndCommentOnlyIfSet() {
    Map<String, Object> variables = nulls("transition-issue");
    variables.put("transitionId", 31);
    assertThat(body("transition-issue", variables))
        .containsOnly(Map.entry("transition", Map.of("id", "31")));

    variables.putAll(
        Map.of(
            "comment", "Done", "transitionFields", Map.of("resolution", Map.of("name", "Done"))));
    assertThat(body("transition-issue", variables))
        .containsOnly(
            Map.entry("transition", Map.of("id", "31")),
            Map.entry("fields", Map.of("resolution", Map.of("name", "Done"))),
            Map.entry(
                "update",
                Map.of(
                    "comment",
                    List.of(Map.of("add", Map.of("body", document(paragraph("Done"))))))));
    for (String id : Arrays.asList(null, "", "Done")) {
      assertBodyFails(
          "transition-issue",
          variables,
          "transitionId",
          id,
          "Transition ID is empty or not a number");
    }
    assertBodyFails(
        "transition-issue",
        variables,
        "transitionFields",
        "Done",
        "Screen fields is not a FEEL context");
  }

  @Test
  void anEmptyAccountIdDoesNotRemoveTheAssignee() {
    Map<String, Object> variables = new HashMap<>();
    variables.putAll(Map.of("assignTo", "user", "accountId", "712020:abc"));
    assertThat(body("assign-issue", variables)).containsOnly(Map.entry("accountId", "712020:abc"));
    assertBodyFails("assign-issue", variables, "accountId", null, "Account ID is empty");
    assertBodyFails("assign-issue", variables, "accountId", "", "Account ID is empty");

    // The account ID is hidden and not mapped, so it holds a process variable.
    variables.put("assignTo", "default");
    assertThat(body("assign-issue", variables)).containsOnly(Map.entry("accountId", "-1"));
    variables.put("assignTo", "nobody");
    assertThat(body("assign-issue", variables)).hasSize(1).containsEntry("accountId", null);
  }

  @Test
  void aLinkTakesIdsKeysAndNames() {
    Map<String, Object> variables = nulls("link-issues");
    variables.putAll(Map.of("linkType", "Blocks", "inwardIssue", "PROJ-1", "outwardIssue", 10002));
    assertThat(body("link-issues", variables))
        .containsOnly(
            Map.entry("type", Map.of("name", "Blocks")),
            Map.entry("inwardIssue", Map.of("key", "PROJ-1")),
            Map.entry("outwardIssue", Map.of("id", "10002")));
    variables.put("linkType", "10000");
    assertThat(body("link-issues", variables)).containsEntry("type", Map.of("id", "10000"));

    assertBodyFails("link-issues", variables, "linkType", null, "Link type is empty");
    assertBodyFails("link-issues", variables, "inwardIssue", null, "Inward issue is empty");
    assertBodyFails(
        "link-issues", variables, "outwardIssue", "a b", "Outward issue is empty or has");
  }

  @Test
  void issuePathsAcceptIdsAndKeys() {
    assertThat(evaluatePath("get-issue", Map.of("issueIdOrKey", 10001)))
        .isEqualTo("/rest/api/3/issue/10001");
    assertThat(evaluatePath("edit-issue", Map.of("issueIdOrKey", "PROJ_2-1")))
        .isEqualTo("/rest/api/3/issue/PROJ_2-1");
    assertThat(evaluatePath("add-comment", Map.of("issueIdOrKey", "PROJ-1")))
        .isEqualTo("/rest/api/3/issue/PROJ-1/comment");
    for (String operation : List.of("get-transitions", "transition-issue")) {
      assertThat(evaluatePath(operation, Map.of("issueIdOrKey", "PROJ-1")))
          .isEqualTo("/rest/api/3/issue/PROJ-1/transitions");
    }
    assertThat(evaluatePath("assign-issue", Map.of("issueIdOrKey", "PROJ-1")))
        .isEqualTo("/rest/api/3/issue/PROJ-1/assignee");
  }

  @Test
  void anIssueKeyThatWouldCallAnotherEndpointFailsTheTask() {
    for (String operation :
        List.of(
            "get-issue",
            "edit-issue",
            "add-comment",
            "get-transitions",
            "transition-issue",
            "assign-issue")) {
      for (String id : Arrays.asList(null, "", "..", "A-1/votes", "A-1?x=", "A-1#b", "A 1")) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("issueIdOrKey", id);
        assertThat(failureMessage(operation + "_$path", variables))
            .as(operation + " with " + id)
            .contains("Issue ID or key is empty or has characters other than");
      }
    }
  }

  @Test
  void emptyQueryParametersAreNotSent() {
    Map<String, Object> issue = nulls("get-issue");
    assertThat(evaluate("get-issue_$queryParameters", issue)).isEmpty();
    issue.putAll(Map.of("fields", List.of("summary", "status"), "expand", "names,changelog"));
    assertThat(evaluate("get-issue_$queryParameters", issue))
        .containsOnly(
            Map.entry("fields", "summary,status"), Map.entry("expand", "names,changelog"));

    assertThat(evaluate("get-transitions_$queryParameters", Map.of("screenFields", "false")))
        .isEmpty();
    assertThat(evaluate("get-transitions_$queryParameters", Map.of("screenFields", "true")))
        .containsOnly(Map.entry("expand", "transitions.fields"));

    Map<String, Object> users = nulls("find-users");
    users.put("query", "jane");
    assertThat(evaluate("find-users_$queryParameters", users))
        .containsOnly(Map.entry("query", "jane"));
    users.putAll(Map.of("startAt", "50", "maxResults", 10));
    assertThat(evaluate("find-users_$queryParameters", users))
        .containsOnlyKeys("query", "startAt", "maxResults");
  }

  @Test
  void aUserSearchWithoutAQueryFails() {
    for (String empty : Arrays.asList(null, "")) {
      Map<String, Object> variables = nulls("find-users");
      variables.put("query", empty);
      assertThat(failureMessage("find-users_$queryParameters", variables))
          .contains("Query is empty");
    }
  }

  @Test
  void helpTextNamesWhatJiraDoesBeyondTheObvious() {
    assertThat(property("add-comment_comment").getTooltip()).contains("customers can see");
    assertThat(property("transition-issue_comment").getTooltip()).contains("only saves it if");
    assertThat(property("link-issues_inwardIssue").getTooltip()).contains("<b>blocks</b>");
    assertThat(property("find-users_query").getTooltip()).contains("Browse users and groups");
  }

  @ParameterizedTest
  @ValueSource(strings = {"connectionTimeoutInSeconds", "readTimeoutInSeconds"})
  void offersTheTimeoutsOfTheRestConnector(String id) {
    assertThat(property(id).getBinding()).isEqualTo(new ZeebeInput(id));
    assertThat(property(id).getValue()).isEqualTo(20);
  }

  private static void assertNullInput(String id, String input, PropertyCondition condition) {
    assertThat(property(id)).isInstanceOf(HiddenProperty.class);
    assertThat(property(id).getBinding()).isEqualTo(new ZeebeInput(input));
    assertThat(property(id).getValue()).isEqualTo("=null");
    assertThat(property(id).getCondition()).isEqualTo(condition);
  }

  private static void assertOrder(String... ids) {
    List<String> order = template.properties().stream().map(Property::getId).toList();
    assertThat(Arrays.stream(ids).map(order::indexOf)).isSorted().doesNotContain(-1);
  }

  private static void assertBodyFails(
      String operation, Map<String, Object> valid, String field, Object value, String message) {
    Map<String, Object> variables = new HashMap<>(valid);
    variables.put(field, value);
    assertThat(failureMessage(operation + "_body", variables)).contains(message);
  }

  @SuppressWarnings("unchecked")
  private static void assertWritable(JsonNode schema, Object sent) {
    assertThat(((Map<String, Object>) sent).keySet())
        .isNotEmpty()
        .allSatisfy(name -> {
          assertThat(schema.path("properties").has(name)).as(name).isTrue();
          assertThat(schema.path("properties").path(name).path("readOnly").asBoolean())
              .as(name)
              .isFalse();
        });
  }

  /** The inputs of an operation's visible fields, all empty. */
  private static Map<String, Object> nulls(String operation) {
    Map<String, Object> variables = new HashMap<>();
    template.properties().stream()
        .filter(p -> "parameters".equals(p.getGroup()) && !(p instanceof HiddenProperty))
        .filter(p -> operation.equals(operationOf(p)))
        .forEach(p -> variables.put(((ZeebeInput) p.getBinding()).name(), null));
    return variables;
  }

  /** The inputs of an operation's visible fields, all set to a value of the right type. */
  private static Map<String, Object> allFields(String operation) {
    Map<String, Object> variables = nulls(operation);
    variables.replaceAll((name, value) ->
        switch (name) {
          case "transitionId", "maxResults", "startAt", "reconcileIssues" -> 1;
          case "additionalFields" -> Map.of();
          case "transitionFields" -> Map.of("resolution", Map.of("name", "Done"));
          case "descriptionAdf", "commentAdf" -> document(paragraph("x"));
          case "assignTo" -> "user";
          default -> "x";
        });
    return variables;
  }

  /** The inputs of Create issue with only the required fields set. */
  private static Map<String, Object> newIssue() {
    Map<String, Object> variables = nulls("create-issue");
    variables.putAll(
        Map.of("projectKey", "PROJ", "issueType", "Task", "summary", "Set up a laptop"));
    return variables;
  }

  @SafeVarargs
  private static Map<String, Object> document(Map<String, Object>... paragraphs) {
    return Map.of("type", "doc", "version", 1L, "content", List.of(paragraphs));
  }

  private static Map<String, Object> paragraph(String text) {
    return Map.of("type", "paragraph", "content", List.of(Map.of("type", "text", "text", text)));
  }

  private static Map<String, Object> emptyParagraph() {
    return Map.of("type", "paragraph", "content", List.of());
  }

  private static Map<String, Object> body(String operation, Map<String, Object> variables) {
    return evaluate(operation + "_body", variables);
  }

  /** The {@code fields} object of the request body. */
  @SuppressWarnings("unchecked")
  private static Map<String, Object> issueFields(String operation, Map<String, Object> variables) {
    Map<String, Object> body = body(operation, variables);
    assertThat(body).containsOnlyKeys("fields");
    return (Map<String, Object>) body.get("fields");
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> evaluate(String id, Map<String, Object> variables) {
    return (Map<String, Object>) evaluateFeel(id, variables);
  }

  private static String evaluatePath(String operation, Map<String, Object> variables) {
    return (String) evaluateFeel(operation + "_$path", variables);
  }

  private static Object evaluateFeel(String id, Map<String, Object> variables) {
    var result = FEEL.evaluateExpression(expression(id), variables);
    assertThat(result.isSuccess()).as(id + ": " + result).isTrue();
    return result.result();
  }

  /** The message of the FEEL assertion that fails the expression. */
  private static String failureMessage(String id, Map<String, Object> variables) {
    var result = FEEL.evaluateExpression(expression(id), variables);
    assertThat(result.isSuccess()).as(id + " with " + variables).isFalse();
    // The engine's message also quotes the expression, so only the part after it counts.
    String message = result.failure().message();
    return message.substring(message.lastIndexOf("': ") + 3);
  }

  private static String expression(String id) {
    String value = (String) property(id).getValue();
    assertThat(value).startsWith("=");
    return value.substring(1);
  }

  /** The operation a property belongs to, or an empty string if it serves several. */
  private static String operationOf(Property property) {
    List<PropertyCondition> conditions =
        property.getCondition() instanceof AllMatch all
            ? List.copyOf(all.allMatch())
            : property.getCondition() == null ? List.of() : List.of(property.getCondition());
    return conditions.stream()
        .filter(c -> c instanceof Equals equals && "operationId".equals(equals.property()))
        .map(c -> String.valueOf(((Equals) c).equals()))
        .findFirst()
        .orElse("");
  }

  /** Whether the hidden FEEL value names the input as a variable, not as a key or in a string. */
  private static boolean reads(Property hidden, String input) {
    return hidden.getValue() instanceof String value
        && Pattern.compile("(?<![\\w\"/])" + Pattern.quote(input) + "(?![\\w\":])")
            .matcher(value)
            .find();
  }

  private static Property property(String id) {
    return template.properties().stream()
        .filter(p -> Objects.equals(id, p.getId()))
        .findFirst()
        .orElseThrow(() -> new AssertionError("No property " + id));
  }
}
