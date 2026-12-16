/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.pagerduty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.generator.dsl.ConfigurationProperty;
import io.camunda.connector.generator.dsl.DropdownProperty;
import io.camunda.connector.generator.dsl.DropdownProperty.DropdownChoice;
import io.camunda.connector.generator.dsl.ElementTemplate;
import io.camunda.connector.generator.dsl.HiddenProperty;
import io.camunda.connector.generator.dsl.Property;
import io.camunda.connector.generator.dsl.PropertyBinding.ConfigurationTemplateProperty;
import io.camunda.connector.generator.dsl.PropertyBinding.ZeebeInput;
import io.camunda.connector.generator.dsl.PropertyBinding.ZeebeTaskDefinition;
import io.camunda.connector.generator.dsl.PropertyCondition;
import io.camunda.connector.generator.dsl.PropertyCondition.Equals;
import io.camunda.connector.generator.dsl.PropertyCondition.IsEmpty;
import io.camunda.connector.generator.java.annotation.FeelMode;
import io.camunda.connector.generator.java.json.ElementTemplateModule;
import io.camunda.connector.generator.openapi.OpenApiOutboundTemplateGenerator;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.camunda.feel.api.FeelEngineApi;
import org.camunda.feel.api.FeelEngineBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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
            "element-templates/pagerduty-connector.json is stale -- rerun `mvn -pl"
                + " connectors/pagerduty test-compile exec:java"
                + " -Dexec.mainClass=io.camunda.connector.pagerduty.GenerateElementTemplate"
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
  void offersExactlyTheCuratedOperationsWithAStepAndPresetEach() {
    DropdownProperty operation = (DropdownProperty) property("operationId");

    assertThat(operation.getChoices())
        .extracting(DropdownChoice::value)
        .containsExactlyElementsOf(GenerateElementTemplate.OPERATION_IDS);
    assertThat(operation.getChoices())
        .extracting(DropdownChoice::name)
        .containsExactly(
            "Create incident",
            "Get incident",
            "List incidents",
            "Update incident",
            "Add incident note",
            "Post status update",
            "Request responders",
            "List on-calls");
    assertThat(template.presets())
        .extracting(p -> p.properties().get("operationId"))
        .containsExactlyElementsOf(GenerateElementTemplate.OPERATION_IDS);
    assertThat(GenerateElementTemplate.OPERATIONS).hasSizeLessThanOrEqualTo(20);
  }

  @Test
  void openApiGeneratorSupportsEveryCuratedOperation() throws Exception {
    var source = GenerateElementTemplate.generationSource();

    assertThat(new OpenApiOutboundTemplateGenerator(false).operations(source))
        .hasSize(GenerateElementTemplate.OPERATION_IDS.size())
        .allSatisfy(op -> assertThat(op.supported()).as(op.id()).isTrue());
  }

  @Test
  void patchedSpecOffersTheApiKeyOnlyAndNoHeaderFields() throws Exception {
    JsonNode spec = GenerateElementTemplate.patchedSpec();

    assertThat(spec.at("/security").toString()).isEqualTo("[{\"api_key\":[]}]");
    assertThat(spec.at("/components/securitySchemes").size()).isEqualTo(1);
    assertThat(spec.at("/components/securitySchemes/api_key/name").asText())
        .isEqualTo("Authorization");
    assertThat(spec.at("/servers/0/url").asText()).isEqualTo(GenerateElementTemplate.US_BASE_URL);
    assertThat(spec.at("/paths").findValues("$ref"))
        .extracting(JsonNode::asText)
        .doesNotContain(
            "#/components/parameters/header_Accept",
            "#/components/parameters/header_Content-Type",
            "#/components/parameters/from_header");
  }

  @Test
  void theSpecRequiresTheFromHeaderOnTheseOperationsOnly() throws Exception {
    // The overlay removes the From header, so read the pinned spec: a refresh that changes which
    // operations need it fails here until FROM_OPERATIONS is reviewed.
    JsonNode spec =
        new ObjectMapper().readTree(Files.readString(GenerateElementTemplate.specPath()));
    List<String> withFrom = new ArrayList<>();
    for (JsonNode path : spec.at("/paths")) {
      for (JsonNode operation : path) {
        if (operation.path("parameters").findValuesAsText("$ref").stream()
            .anyMatch("#/components/parameters/from_header"::equals)) {
          withFrom.add(operation.path("operationId").asText());
        }
      }
    }

    assertThat(withFrom)
        .containsExactlyInAnyOrderElementsOf(GenerateElementTemplate.FROM_OPERATIONS);
  }

  @Test
  void everyReferenceInThePinnedSpecResolves() throws Exception {
    JsonNode spec =
        new ObjectMapper().readTree(Files.readString(GenerateElementTemplate.specPath()));

    assertThat(spec.findValuesAsText("$ref"))
        .isNotEmpty()
        .allSatisfy(ref -> assertThat(spec.at(ref.substring(1)).isMissingNode()).as(ref).isFalse());
  }

  @Test
  void theRefreshKeepsTheComponentThatOwnsANestedReference() {
    assertThat(RefreshOpenApiSpec.ownerOf("#/components/schemas/Tag/allOf/0"))
        .isEqualTo("#/components/schemas/Tag");
    assertThat(RefreshOpenApiSpec.ownerOf("#/components/schemas/Tag"))
        .isEqualTo("#/components/schemas/Tag");
  }

  @Test
  void offersAReusablePagerDutyCredentialWithTheRegion() {
    assertThat(template.configurationTemplates())
        .singleElement()
        .satisfies(credential -> {
          assertThat(credential.id()).isEqualTo(GenerateElementTemplate.CREDENTIAL_ID);
          assertThat(credential.properties())
              .extracting(Property::getId, Property::getValue)
              .containsExactly(
                  tuple("authentication.type", "apiKey"),
                  tuple("authentication.apiKeyLocation", "headers"),
                  tuple("authentication.name", "Authorization"),
                  tuple("authentication.value", null),
                  tuple("baseUrl", "https://api.pagerduty.com"));
          assertThat(credential.properties())
              .allSatisfy(p ->
                  assertThat(p.getBinding()).isInstanceOf(ConfigurationTemplateProperty.class));
          Property key = credential.properties().get(3);
          assertThat(key.getSecret()).isTrue();
          assertThat(((DropdownProperty) credential.properties().getLast()).getChoices())
              .extracting(DropdownChoice::value)
              .containsExactly("https://api.pagerduty.com", "https://api.eu.pagerduty.com");
        });

    assertThat(property(GenerateElementTemplate.CREDENTIAL_CHOOSER_ID))
        .isInstanceOfSatisfying(
            ConfigurationProperty.class,
            chooser -> {
              assertThat(chooser.getConfigurationTemplate())
                  .isEqualTo(GenerateElementTemplate.CREDENTIAL_ID);
              assertThat(chooser.getBinding())
                  .isEqualTo(new ZeebeInput("serviceAuthenticationConfiguration"));
              // An empty chooser still maps its input to null, so a process variable of the
              // same name cannot replace the inline key.
              assertThat(chooser.getOptional()).isFalse();
            });
  }

  @Test
  void hidesTheInlineKeyAndRegionOnceACredentialIsBound() {
    List<Property> authentication =
        template.properties().stream()
            .filter(p -> "authentication".equals(p.getGroup()))
            .filter(p -> !GenerateElementTemplate.REST_CREDENTIAL_INPUT.equals(p.getId()))
            .filter(p -> !"authenticationWithCredential".equals(p.getId()))
            .toList();

    assertThat(authentication)
        .extracting(Property::getId, Property::getValue)
        .containsExactly(
            tuple(GenerateElementTemplate.CREDENTIAL_CHOOSER_ID, null),
            tuple("authentication.type", "apiKey"),
            tuple("authentication.apiKeyLocation", "headers"),
            tuple("authentication.name", "Authorization"),
            tuple("authentication.value", null),
            tuple("region", "us"));
    assertThat(authentication.subList(1, authentication.size()))
        .allSatisfy(p -> assertThat(p.getCondition()).isEqualTo(NO_CREDENTIAL));
    assertThat(property("authentication.value").getSecret()).isTrue();
  }

  @Test
  void mapsTheInlineAuthenticationToNullOnceACredentialIsBound() {
    assertThat(property("authenticationWithCredential"))
        .isInstanceOf(HiddenProperty.class)
        .satisfies(p -> {
          assertThat(p.getBinding()).isEqualTo(new ZeebeInput("authentication"));
          assertThat(p.getValue()).isEqualTo("=null");
          assertThat(p.getCondition()).isEqualTo(CREDENTIAL_CHOSEN);
        });
  }

  @Test
  void pathsConvertTheIncidentIdToAString() {
    assertThat(template.properties())
        .filteredOn(p -> p.getId() != null && p.getId().endsWith("_$path"))
        .extracting(Property::getValue)
        .filteredOn(v -> String.valueOf(v).contains("/incidents/\""))
        .hasSize(5)
        .allSatisfy(
            v -> assertThat(String.valueOf(v)).contains("string(id)").doesNotContain("+id"));
  }

  @Test
  void theGetIncidentPathAcceptsAnIncidentNumber() {
    assertThat(evaluate(property("getIncident_$path"), Map.of("id", 1234)))
        .isEqualTo("/incidents/1234");
    assertThat(evaluate(property("getIncident_$path"), Map.of("id", "Q2LMA8KXL3DEQ5")))
        .isEqualTo("/incidents/Q2LMA8KXL3DEQ5");
  }

  @Test
  void anIdFromFeelCannotLeaveItsPathSegment() {
    assertThat(evaluate(property("createIncidentNote_$path"), Map.of("id", "../users?a=%#")))
        .isEqualTo("/incidents/%2E%2E%2Fusers%3Fa=%25%23/notes");
  }

  @Test
  void alwaysMapsTheRestConnectorsCredentialToNull() {
    assertThat(property(GenerateElementTemplate.REST_CREDENTIAL_INPUT))
        .isInstanceOf(HiddenProperty.class)
        .satisfies(p -> {
          assertThat(p.getValue()).isEqualTo("=null");
          assertThat(p.getCondition()).isNull();
        });
  }

  @Test
  void sendsTheFullUrlWithoutACredentialAndTheRelativeUrlWithOne() {
    assertThat(template.properties())
        .filteredOn(p -> "url".equals(p.getGroup()))
        .allSatisfy(p -> assertThat(p).isInstanceOf(HiddenProperty.class))
        .extracting(p -> p.getBinding(), Property::getValue, Property::getCondition)
        .containsExactly(
            tuple(
                new ZeebeInput("baseUrl"),
                "=if region = \"eu\" then \"https://api.eu.pagerduty.com\""
                    + " else \"https://api.pagerduty.com\"",
                NO_CREDENTIAL),
            tuple(new ZeebeInput("url"), "= baseUrl + operationPath", NO_CREDENTIAL),
            tuple(new ZeebeInput("relativeUrl"), "=null", NO_CREDENTIAL),
            tuple(new ZeebeInput("relativeUrl"), "=operationPath", CREDENTIAL_CHOSEN),
            tuple(new ZeebeInput("url"), "=null", CREDENTIAL_CHOSEN));
  }

  @ParameterizedTest
  @CsvSource({"us, https://api.pagerduty.com", "eu, https://api.eu.pagerduty.com"})
  void theRegionPicksTheBaseUrl(String region, String baseUrl) {
    assertThat(evaluate(property("baseUrl"), Map.of("region", region))).isEqualTo(baseUrl);
  }

  @Test
  void everyOperationSendsTheRequiredHeadersAndTheFromEmailWhereNeeded() {
    List<Property> headers =
        template.properties().stream()
            .filter(p -> new ZeebeInput("headers").equals(p.getBinding()))
            .toList();

    assertThat(headers).hasSize(GenerateElementTemplate.OPERATION_IDS.size());
    for (Property property : headers) {
      String operation = (String) ((Equals) property.getCondition()).equals();
      Map<String, Object> expected = new HashMap<>();
      expected.put("Accept", "application/vnd.pagerduty+json;version=2");
      expected.put("Content-Type", "application/json");
      if (GenerateElementTemplate.FROM_OPERATIONS.contains(operation)) {
        expected.put("From", "ada@example.com");
        assertThat(property(operation + "_fromEmail").getConstraints().notEmpty()).isTrue();
      }
      assertThat(property).isInstanceOf(HiddenProperty.class);
      assertThat(evaluate(property, Map.of("fromEmail", "ada@example.com")))
          .as(operation)
          .isEqualTo(expected);
    }
    assertThat(template.properties())
        .filteredOn(p -> new ZeebeInput("fromEmail").equals(p.getBinding()))
        .extracting(p -> ((Equals) p.getCondition()).equals())
        .containsExactlyInAnyOrderElementsOf(GenerateElementTemplate.FROM_OPERATIONS);
  }

  @Test
  void dropsTheGeneratedQueryAndBodyFields() {
    assertThat(template.properties())
        .extracting(Property::getId)
        .filteredOn(Objects::nonNull)
        .noneMatch(
            id -> id.contains("_query_") || id.contains("_header_") || id.contains("_body_"));
    assertThat(template.properties())
        .filteredOn(p -> new ZeebeInput("queryParameters").equals(p.getBinding()))
        .hasSize(GenerateElementTemplate.OPERATION_IDS.size())
        .filteredOn(p -> !"={}".equals(p.getValue()))
        .extracting(p -> ((Equals) p.getCondition()).equals())
        .containsExactlyInAnyOrder("listIncidents", "listOnCalls");
  }

  @Test
  void listIncidentsSendsOnlyTheFiltersThatAreSet() {
    Map<String, Object> variables = new HashMap<>();
    for (String name :
        List.of("statuses", "serviceIds", "teamIds", "incidentKey", "since", "until", "limit")) {
      variables.put(name, null);
    }
    variables.put("dateRange", "range");
    variables.put("offset", "25");

    assertThat(evaluate(property("listIncidents_$path"), variables)).isEqualTo("/incidents");
    assertThat(evaluate(property("listIncidents_$queryParameters"), variables))
        .isEqualTo(Map.of("offset", "25"));

    variables.put("dateRange", "all");
    variables.put("statuses", List.of());
    assertThat(evaluate(property("listIncidents_$path"), variables)).isEqualTo("/incidents");
    assertThat(evaluate(property("listIncidents_$queryParameters"), variables))
        .isEqualTo(Map.of("date_range", "all", "offset", "25"));
  }

  @Test
  void listFiltersRepeatOncePerValueAsAValidUrl() {
    Map<String, Object> variables =
        Map.of(
            "statuses",
            List.of("triggered", "acknowledged"),
            "serviceIds",
            List.of("PWIXJZS"),
            "teamIds",
            List.of("P Q&R+1#[x]", "Prix (€)", "tab\there", "Task name"));

    String path = (String) evaluate(property("listIncidents_$path"), variables);

    URI url = URI.create(GenerateElementTemplate.US_BASE_URL + path);
    assertThat(url.getRawPath()).isEqualTo("/incidents");
    assertThat(url.getRawQuery().split("&"))
        .extracting(parameter -> {
          String[] nameAndValue = parameter.split("=", 2);
          return tuple(nameAndValue[0], URLDecoder.decode(nameAndValue[1], StandardCharsets.UTF_8));
        })
        .containsExactly(
            tuple("statuses%5B%5D", "triggered"),
            tuple("statuses%5B%5D", "acknowledged"),
            tuple("service_ids%5B%5D", "PWIXJZS"),
            tuple("team_ids%5B%5D", "P Q&R+1#[x]"),
            tuple("team_ids%5B%5D", "Prix (€)"),
            tuple("team_ids%5B%5D", "tab\there"),
            tuple("team_ids%5B%5D", "Task name"));
  }

  @Test
  void listOnCallsAppendsItsListFiltersAndMapsTheOthers() {
    Map<String, Object> variables = new HashMap<>();
    variables.put("scheduleIds", List.of("PI7DH85"));
    variables.put("escalationPolicyIds", null);
    variables.put("userIds", List.of("PXPGF42", "PAM4FGS"));
    variables.put("since", "2026-12-01T09:00:00+01:00");
    variables.put("until", null);
    variables.put("earliest", "true");
    variables.put("limit", null);
    variables.put("offset", null);

    assertThat(evaluate(property("listOnCalls_$path"), variables))
        .isEqualTo(
            "/oncalls?schedule_ids%5B%5D=PI7DH85&user_ids%5B%5D=PXPGF42&user_ids%5B%5D=PAM4FGS");
    // The REST connector encodes the query parameter map, including the + in Since.
    assertThat(evaluate(property("listOnCalls_$queryParameters"), variables))
        .isEqualTo(Map.of("since", "2026-12-01T09:00:00+01:00", "earliest", "true"));

    variables.put("earliest", "false");
    assertThat(evaluate(property("listOnCalls_$queryParameters"), variables))
        .isEqualTo(Map.of("since", "2026-12-01T09:00:00+01:00"));
  }

  @Test
  void aNullScheduleIdIsSentEmptySoPagerDutyAddsTheDirectOnCalls() {
    Map<String, Object> variables = new HashMap<>();
    variables.put("scheduleIds", Arrays.asList(null, "PI7DH85"));
    variables.put("escalationPolicyIds", null);
    variables.put("userIds", null);

    assertThat(evaluate(property("listOnCalls_$path"), variables))
        .isEqualTo("/oncalls?schedule_ids%5B%5D=&schedule_ids%5B%5D=PI7DH85");
  }

  @Test
  void everyCodePointInAListValueSurvivesAsAValidUrl() {
    // Sweeps every code point of the Basic Multilingual Plane, 256 per value, plus some
    // supplementary ones, through the FEEL expression and URI.create, which the runtime's host
    // validation uses. A character missing from URL_ESCAPED_CODE_POINTS fails here.
    List<String> values = new ArrayList<>();
    for (int start = 0; start <= 0xFFFF; start += 256) {
      StringBuilder value = new StringBuilder();
      for (int codePoint = start; codePoint < start + 256; codePoint++) {
        if (!Character.isSurrogate((char) codePoint)) {
          value.appendCodePoint(codePoint);
        }
      }
      values.add(value.toString());
    }
    values.add(new StringBuilder().appendCodePoint(0x10000).appendCodePoint(0x1F389).toString());
    values.add(new StringBuilder().appendCodePoint(0xE0020).appendCodePoint(0x10FFFF).toString());
    Map<String, Object> variables = new HashMap<>();
    variables.put("scheduleIds", null);
    variables.put("escalationPolicyIds", null);
    variables.put("userIds", values);

    String path = (String) evaluate(property("listOnCalls_$path"), variables);

    URI url = URI.create(GenerateElementTemplate.US_BASE_URL + path);
    assertThat(url.getHost()).isEqualTo("api.pagerduty.com");
    assertThat(url.getRawPath()).isEqualTo("/oncalls");
    assertThat(url.getRawQuery().split("&"))
        .extracting(parameter ->
            URLDecoder.decode(
                parameter.substring("user_ids%5B%5D=".length()), StandardCharsets.UTF_8))
        .containsExactlyElementsOf(values);
  }

  @Test
  void escapedCodePointsAreExactlyTheQuerySyntaxAndWhatUriCreateRejects() {
    List<Integer> rejected = new ArrayList<>();
    for (int codePoint = 0; codePoint <= Character.MAX_CODE_POINT; codePoint++) {
      if (Character.isSurrogate((char) codePoint) && codePoint <= 0xFFFF) {
        continue;
      }
      try {
        URI.create("https://h/p?q=a" + new String(Character.toChars(codePoint)) + "b");
      } catch (IllegalArgumentException e) {
        rejected.add(codePoint);
      }
    }

    assertThat(GenerateElementTemplate.URL_ESCAPED_CODE_POINTS)
        .startsWith((int) '%')
        .containsAll(rejected)
        .containsAll(List.of((int) '&', (int) '+', (int) '#'))
        .hasSize(rejected.size() + 5); // % is rejected too, and & + # [ ] are not
  }

  @Test
  void createIncidentSendsOnlyTheFieldsThatAreSet() {
    Map<String, Object> variables = new HashMap<>();
    variables.put("title", "Order processing is failing");
    variables.put("serviceId", "PWIXJZS");
    variables.put("urgency", "default");
    for (String name :
        List.of("details", "incidentKey", "priorityId", "escalationPolicyId", "assigneeIds")) {
      variables.put(name, null);
    }

    assertThat(evaluate(property("createIncident_body"), variables))
        .isEqualTo(
            Map.of(
                "incident",
                Map.of(
                    "type",
                    "incident",
                    "title",
                    "Order processing is failing",
                    "service",
                    Map.of("id", "PWIXJZS", "type", "service_reference"))));

    variables.put("urgency", "high");
    variables.put("details", "Disk full");
    variables.put("incidentKey", "order-4711");
    variables.put("priorityId", "P53ZZH5");
    variables.put("assigneeIds", List.of("PXPGF42"));
    @SuppressWarnings("unchecked")
    Map<String, Object> incident =
        (Map<String, Object>)
            ((Map<String, Object>) evaluate(property("createIncident_body"), variables))
                .get("incident");
    assertThat(incident)
        .containsEntry("urgency", "high")
        .containsEntry("body", Map.of("type", "incident_body", "details", "Disk full"))
        .containsEntry("incident_key", "order-4711")
        .containsEntry("priority", Map.of("id", "P53ZZH5", "type", "priority_reference"))
        .containsEntry(
            "assignments",
            List.of(Map.of("assignee", Map.of("id", "PXPGF42", "type", "user_reference"))))
        .doesNotContainKey("escalation_policy");
  }

  @Test
  void updateIncidentChangesOnlyWhatIsSet() {
    Map<String, Object> variables = new HashMap<>();
    variables.put("status", "resolved");
    variables.put("resolution", "Restarted the service");
    variables.put("assigneeIds", null);
    variables.put("escalationPolicyId", null);

    assertThat(evaluate(property("updateIncident_body"), variables))
        .isEqualTo(
            Map.of(
                "incident",
                Map.of(
                    "type",
                    "incident_reference",
                    "status",
                    "resolved",
                    "resolution",
                    "Restarted the service")));

    variables.put("status", "unchanged");
    variables.put("resolution", null);
    variables.put("escalationPolicyId", "PT20YPA");
    assertThat(evaluate(property("updateIncident_body"), variables))
        .isEqualTo(
            Map.of(
                "incident",
                Map.of(
                    "type",
                    "incident_reference",
                    "escalation_policy",
                    Map.of("id", "PT20YPA", "type", "escalation_policy_reference"))));
  }

  @Test
  void requestRespondersTargetsUsersAndEscalationPolicies() {
    Map<String, Object> variables = new HashMap<>();
    variables.put("requesterId", "PL1JMK5");
    variables.put("message", "Join the bridge");
    variables.put("responderUserIds", List.of("PJ25ZYX"));
    variables.put("responderEscalationPolicyIds", null);

    assertThat(evaluate(property("createIncidentResponderRequest_body"), variables))
        .isEqualTo(
            Map.of(
                "requester_id",
                "PL1JMK5",
                "message",
                "Join the bridge",
                "responder_request_targets",
                List.of(
                    Map.of(
                        "responder_request_target",
                        Map.of("id", "PJ25ZYX", "type", "user_reference")))));
  }

  @Test
  void noteAndStatusUpdateBodies() {
    assertThat(evaluate(property("createIncidentNote_body"), Map.of("note", "Rolled back")))
        .isEqualTo(Map.of("note", Map.of("content", "Rolled back")));
    Map<String, Object> variables = new HashMap<>();
    variables.put("message", "Fix deployed");
    variables.put("subject", null);
    variables.put("htmlMessage", null);
    assertThat(evaluate(property("createIncidentStatusUpdate_body"), variables))
        .isEqualTo(Map.of("message", "Fix deployed"));
  }

  @Test
  void everyOperationThatSendsABodyHasAHiddenOne() {
    assertThat(template.properties())
        .filteredOn(p -> new ZeebeInput("body").equals(p.getBinding()))
        .allSatisfy(p -> assertThat(p).isInstanceOf(HiddenProperty.class))
        .extracting(p -> ((Equals) p.getCondition()).equals())
        .containsExactlyInAnyOrder(
            "createIncident",
            "updateIncident",
            "createIncidentNote",
            "createIncidentStatusUpdate",
            "createIncidentResponderRequest");
  }

  @Test
  void placeholdersOfFeelFieldsHaveNoEqualsSign() {
    // Modeler adds the "=" of a FEEL-required field itself, so a placeholder with one asks for
    // "==".
    assertThat(template.properties())
        .filteredOn(p -> p.getFeel() == FeelMode.required && p.getPlaceholder() != null)
        .hasSize(10)
        .allSatisfy(p -> assertThat(p.getPlaceholder()).as(p.getId()).doesNotStartWith("="));
  }

  @Test
  void noVisibleFieldIsOptional() {
    // An optional field left empty creates no input mapping, so a hidden input would read a
    // process variable of the same name. A non-optional field maps its input to null.
    assertThat(template.properties())
        .filteredOn(p -> "parameters".equals(p.getGroup()))
        .filteredOn(p -> !(p instanceof HiddenProperty))
        .isNotEmpty()
        .allSatisfy(p -> assertThat(p.getOptional()).as(p.getId()).isNotEqualTo(Boolean.TRUE));
  }

  @Test
  void hiddenInputsComeAfterTheFieldsTheyRead() {
    // Zeebe applies input mappings in order: a mapping placed before its inputs would read nulls.
    List<Property> properties = template.properties();
    List<String> ids = properties.stream().map(Property::getId).toList();

    List<Property> derived =
        properties.stream()
            .filter(HiddenProperty.class::isInstance)
            .filter(p -> p.getCondition() instanceof Equals)
            .filter(p -> p.getValue() instanceof String value && value.startsWith("="))
            .toList();
    // A path, headers and query parameters per operation, and five bodies.
    assertThat(derived).hasSize(GenerateElementTemplate.OPERATION_IDS.size() * 3 + 5);
    for (Property hidden : derived) {
      List<Property> fields =
          properties.stream()
              .filter(p -> !(p instanceof HiddenProperty))
              .filter(
                  p -> p.getCondition() != null && p.getCondition().equals(hidden.getCondition()))
              .filter(p -> reads(hidden, ((ZeebeInput) p.getBinding()).name()))
              .toList();
      if (new ZeebeInput("body").equals(hidden.getBinding())) {
        assertThat(fields).as(hidden.getId() + " reads fields").isNotEmpty();
      }
      for (Property field : fields) {
        assertThat(ids.indexOf(field.getId()))
            .as(field.getId() + " before " + hidden.getId())
            .isLessThan(ids.indexOf(hidden.getId()));
      }
      assertThat(ids.indexOf(hidden.getId())).isLessThan(ids.indexOf("url"));
    }
    assertThat(ids.indexOf("region")).isLessThan(ids.indexOf("baseUrl"));
    assertThat(ids.indexOf("baseUrl")).isLessThan(ids.indexOf("url"));
  }

  @ParameterizedTest
  @CsvSource({
    "PWIXJZS, true",
    "Q2LMA8KXL3DEQ5, true",
    "=serviceId, true",
    "https://acme.pagerduty.com/service-directory/PWIXJZS, false",
    "P WIX, false"
  })
  void idFieldsAcceptPagerDutyIds(String value, boolean valid) {
    for (String id :
        List.of(
            "getIncident_path_id",
            "updateIncident_path_id",
            "createIncidentNote_path_id",
            "createIncidentStatusUpdate_path_id",
            "createIncidentResponderRequest_path_id",
            "createIncident_serviceId",
            "createIncidentResponderRequest_requesterId")) {
      Property property = property(id);
      assertThat(property.getConstraints().notEmpty()).as(id).isTrue();
      assertThat(Pattern.matches(property.getConstraints().pattern().value(), value))
          .as(id + " accepts " + value)
          .isEqualTo(valid);
    }
  }

  @ParameterizedTest
  @CsvSource({
    "Token token=y_NbAkKc66ryYTWUXYEu, true, true",
    "'{{secrets.PAGERDUTY_API_KEY}}', true, false",
    "camunda.secrets.PAGERDUTY_API_KEY, false, false",
    "Token token=camunda.secrets.PAGERDUTY_API_KEY, true, true",
    "'=\"Token token=\" + camunda.secrets.PAGERDUTY_API_KEY', true, false",
    "=apiKey, true, false",
    "y_NbAkKc66ryYTWUXYEu, false, false",
    "Bearer y_NbAkKc66ryYTWUXYEu, false, false"
  })
  void apiKeyFieldsAskForTheWholeAuthorizationValue(
      String value, boolean validOnTask, boolean validInCredential) {
    Property credentialKey =
        template.configurationTemplates().getFirst().properties().stream()
            .filter(p -> "authentication.value".equals(p.getId()))
            .findFirst()
            .orElseThrow();

    assertThat(
            Pattern.matches(
                property("authentication.value").getConstraints().pattern().value(), value))
        .isEqualTo(validOnTask);
    assertThat(Pattern.matches(credentialKey.getConstraints().pattern().value(), value))
        .isEqualTo(validInCredential);
  }

  @ParameterizedTest
  @CsvSource({"ada@example.com, true", "=requester, true", "ada, false", "ada @example.com, false"})
  void fromFieldsAskForAnEmailAddress(String value, boolean valid) {
    for (String operation : GenerateElementTemplate.FROM_OPERATIONS) {
      Property property = property(operation + "_fromEmail");
      assertThat(Pattern.matches(property.getConstraints().pattern().value(), value))
          .as(operation + " accepts " + value)
          .isEqualTo(valid);
    }
  }

  @Test
  void retriesDefaultToZero() {
    assertThat(property("retryCount").getValue()).isEqualTo("0");
  }

  private static Object evaluate(Property property, Map<String, Object> variables) {
    var result = FEEL.evaluateExpression(((String) property.getValue()).substring(1), variables);
    assertThat(result.isSuccess()).as(String.valueOf(result.failure())).isTrue();
    return result.result();
  }

  /** Whether the hidden FEEL value names the input as a variable, not as part of another name. */
  private static boolean reads(Property hidden, String input) {
    return Pattern.compile("(?<![\\w\"])" + Pattern.quote(input) + "(?![\\w\"])")
        .matcher((String) hidden.getValue())
        .find();
  }

  private static Property property(String id) {
    return template.properties().stream()
        .filter(p -> Objects.equals(id, p.getId()))
        .findFirst()
        .orElseThrow(() -> new AssertionError("No property " + id));
  }
}
