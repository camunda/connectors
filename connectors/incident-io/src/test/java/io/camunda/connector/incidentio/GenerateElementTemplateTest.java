/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.incidentio;

import static org.assertj.core.api.Assertions.assertThat;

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
import io.camunda.connector.generator.dsl.PropertyCondition.AllMatch;
import io.camunda.connector.generator.dsl.PropertyCondition.Equals;
import io.camunda.connector.generator.dsl.PropertyCondition.IsEmpty;
import io.camunda.connector.generator.dsl.PropertyCondition.OneOf;
import io.camunda.connector.generator.java.annotation.FeelMode;
import io.camunda.connector.generator.java.json.ElementTemplateModule;
import io.camunda.connector.generator.openapi.OpenApiOutboundTemplateGenerator;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.camunda.feel.api.FeelEngineApi;
import org.camunda.feel.api.FeelEngineBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Guards the committed template against drift (nothing in the build reruns {@link
 * GenerateElementTemplate}) and pins the curation decisions that the raw OpenAPI output gets wrong.
 */
class GenerateElementTemplateTest {

  private static final FeelEngineApi FEEL = FeelEngineBuilder.forJava().build();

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
            "element-templates/incident-io-connector.json is stale -- rerun `mvn -pl"
                + " connectors/incident-io test-compile exec:java"
                + " -Dexec.mainClass=io.camunda.connector.incidentio.GenerateElementTemplate"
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
            "Post incident update",
            "Attach external resource",
            "Create escalation",
            "Get escalation",
            "Create follow-up",
            "Find users",
            "List severities",
            "List incident statuses");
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
        endpoints.put(
            method.getValue().path("operationId").asText(),
            method.getKey().toUpperCase() + " " + path.getKey());
      }
    }

    assertThat(endpoints)
        .containsExactlyInAnyOrderEntriesOf(
            Map.ofEntries(
                Map.entry("create-incident", "POST /v2/incidents"),
                Map.entry("get-incident", "GET /v2/incidents/{id}"),
                Map.entry("list-incidents", "GET /v2/incidents"),
                Map.entry("update-incident", "POST /v2/incidents/{id}/actions/edit"),
                Map.entry("post-incident-update", "POST /v2/incident_updates"),
                Map.entry("attach-resource", "POST /v1/incident_attachments"),
                Map.entry("create-escalation", "POST /v3/escalations"),
                Map.entry("get-escalation", "GET /v3/escalations/{id}"),
                Map.entry("create-follow-up", "POST /v3/follow_ups"),
                Map.entry("find-users", "GET /v2/users"),
                Map.entry("list-severities", "GET /v1/severities"),
                Map.entry("list-incident-statuses", "GET /v1/incident_statuses")));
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
  void requestBodiesOnlyHoldFieldsOfTheSpec() throws Exception {
    // Fails after a spec refresh that renames a field, and when a body misspells one.
    JsonNode spec = GenerateElementTemplate.patchedSpec();
    Map<String, List<String>> sent =
        Map.of(
            "IncidentsCreatePayloadV2",
            keys(evaluate("create-incident_body", allFields("create-incident"))),
            "IncidentEditPayloadV2",
            keys(evaluate("update-incident_body", allFields("update-incident")).get("incident")),
            "IncidentUpdatesCreatePayloadV2",
            keys(evaluate("post-incident-update_body", allFields("post-incident-update"))),
            "EscalationsCreatePayloadV3",
            keys(evaluate("create-escalation_body", allFields("create-escalation"))),
            "FollowUpsCreatePayloadV3",
            keys(evaluate("create-follow-up_body", allFields("create-follow-up"))));

    sent.forEach((schema, fields) -> {
      JsonNode properties = spec.at("/components/schemas/" + schema + "/properties");
      assertThat(fields).as(schema).isNotEmpty().allMatch(properties::has);
      for (JsonNode required : spec.at("/components/schemas/" + schema + "/required")) {
        assertThat(fields).as(schema).contains(required.asText());
      }
    });
  }

  @Test
  void dropdownsOfferTheValuesOfTheSpec() throws Exception {
    JsonNode spec = GenerateElementTemplate.patchedSpec();
    JsonNode create = spec.at("/components/schemas/IncidentsCreatePayloadV2/properties");
    List<String> resourceTypes =
        enumValues(
            spec.at(
                "/components/schemas/IncidentAttachmentsCreatePayloadV1/properties/resource"
                    + "/properties/resource_type"));

    assertThat(choices("create-incident_visibility"))
        .containsExactlyInAnyOrderElementsOf(enumValues(create.get("visibility")));
    assertThat(choices("create-incident_mode"))
        .containsExactlyInAnyOrderElementsOf(enumValues(create.get("mode")));
    // "scrubbed" marks an attachment whose content was removed. It cannot be attached.
    assertThat(resourceTypes).contains("scrubbed");
    assertThat(choices("attach-resource_resourceType"))
        .doesNotContain("scrubbed")
        .containsExactlyInAnyOrderElementsOf(
            resourceTypes.stream().filter(type -> !"scrubbed".equals(type)).toList());
    assertThat(property("create-incident_visibility").getValue()).isEqualTo("public");
    assertThat(property("create-incident_mode").getValue()).isEqualTo("standard");
  }

  @Test
  void offersAReusableIncidentIoCredential() {
    assertThat(template.configurationTemplates())
        .singleElement()
        .satisfies(credential -> {
          assertThat(credential.id()).isEqualTo(GenerateElementTemplate.CREDENTIAL_ID);
          assertThat(credential.properties())
              .extracting(Property::getId)
              .containsExactly("authentication.type", "authentication.token");
          assertThat(credential.properties().getFirst())
              .isInstanceOf(HiddenProperty.class)
              .extracting(Property::getValue)
              .isEqualTo("bearer");
          Property apiKey = credential.properties().getLast();
          assertThat(apiKey.getBinding())
              .isEqualTo(new ConfigurationTemplateProperty("authentication.token"));
          assertThat(apiKey.getSecret()).isTrue();
          assertThat(apiKey.getTooltip()).contains("permissions", "incidents.view");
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
              // same name cannot replace the inline API key.
              assertThat(chooser.getOptional()).isFalse();
            });
  }

  @Test
  void hidesTheInlineApiKeyOnceACredentialIsBound() {
    for (String id : List.of("authentication.type", "authentication.token")) {
      assertThat(property(id).getCondition())
          .isEqualTo(new IsEmpty(GenerateElementTemplate.CREDENTIAL_CHOOSER_ID, true));
    }
    assertThat(property("authentication.type").getValue()).isEqualTo("bearer");
    assertThat(property("authentication.token").getSecret()).isTrue();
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
  void sendsEveryRequestToTheFixedIncidentIoHost() {
    assertThat(property("baseUrl"))
        .isInstanceOf(HiddenProperty.class)
        .extracting(Property::getValue)
        .isEqualTo("https://api.incident.io");
    assertThat(property("url")).isInstanceOf(HiddenProperty.class);
    assertThat(property("url").getValue()).isEqualTo("= baseUrl + operationPath");
  }

  @Test
  void everyOperationMapsPathHeadersQueryAndMethodOnce() {
    // An input that an operation does not map would read a process variable of the same name.
    for (String input : List.of("operationPath", "headers", "queryParameters", "method")) {
      assertThat(template.properties())
          .filteredOn(p -> new ZeebeInput(input).equals(p.getBinding()))
          .allSatisfy(p -> assertThat(p).isInstanceOf(HiddenProperty.class))
          .extracting(p -> ((Equals) p.getCondition()).equals())
          .as(input)
          .containsExactlyInAnyOrderElementsOf(GenerateElementTemplate.OPERATION_IDS);
    }
  }

  @Test
  void noVisibleFieldIsOptional() {
    // An optional field left empty creates no input mapping, so a hidden body or path would read a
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
    assertThat(properties.indexOf(property("baseUrl")))
        .isLessThan(properties.indexOf(property("url")));
  }

  @Test
  void placeholdersOfFeelFieldsHaveNoEqualsSign() {
    // Modeler adds the "=" of a FEEL-required field itself, so a placeholder with one asks for
    // "==".
    assertThat(template.properties())
        .filteredOn(p -> p.getFeel() == FeelMode.required && p.getPlaceholder() != null)
        .hasSize(9)
        .allSatisfy(p -> assertThat(p.getPlaceholder()).as(p.getId()).doesNotStartWith("="))
        .allSatisfy(p ->
            assertThat(FEEL.parseExpression(p.getPlaceholder()).isSuccess())
                .as(p.getId())
                .isTrue());
  }

  @Test
  void idempotencyKeysAreRequiredFeelExpressions() {
    for (String operation :
        List.of("create-incident", "post-incident-update", "create-escalation")) {
      Property key = property(operation + "_idempotencyKey");
      assertThat(key.getFeel()).isEqualTo(FeelMode.required);
      assertThat(key.getConstraints().notEmpty()).isTrue();
      assertThat(key.getTooltip()).contains("business key");
    }
  }

  @Test
  void onlyOperationsWithoutAnIdempotencyKeyDefaultToZeroRetries() {
    Property retries = property("retryCount");
    Property notIdempotent = property("retryCountNotIdempotent");

    assertThat(notIdempotent.getValue()).isEqualTo("0");
    assertThat(notIdempotent.getCondition())
        .isEqualTo(new OneOf("operationId", List.of("attach-resource", "create-follow-up")));
    assertThat(notIdempotent.getBinding()).isEqualTo(retries.getBinding());
    assertThat(retries.getValue()).isEqualTo("3");
    List<String> covered = new ArrayList<>(((OneOf) retries.getCondition()).oneOf());
    covered.addAll(((OneOf) notIdempotent.getCondition()).oneOf());
    assertThat(covered).containsExactlyInAnyOrderElementsOf(GenerateElementTemplate.OPERATION_IDS);
  }

  @Test
  void emptyFieldsAreLeftOutOfTheBody() {
    // "value" is also the name of a process variable, which must not stand in for an empty field.
    Map<String, Object> variables = nulls("create-incident");
    variables.put("value", "process variable");
    variables.putAll(Map.of("idempotencyKey", 4711, "visibility", "public", "mode", "standard"));

    assertThat(evaluate("create-incident_body", variables))
        .containsOnly(
            Map.entry("idempotency_key", "4711"),
            Map.entry("visibility", "public"),
            Map.entry("mode", "standard"));

    Map<String, Object> update = nulls("update-incident");
    update.putAll(Map.of("severityId", "sev-1", "notifyIncidentChannel", "false"));
    assertThat(evaluate("update-incident_body", update))
        .containsOnly(
            Map.entry("incident", Map.of("severity_id", "sev-1")),
            Map.entry("notify_incident_channel", false));
  }

  @Test
  void anEscalationPagesEitherAPathOrUsers() {
    // The field of the other target is hidden and not mapped, so it holds a process variable.
    Map<String, Object> variables = nulls("create-escalation");
    variables.putAll(
        Map.of("idempotencyKey", "k", "title", "t", "escalationPathId", "p", "userIds", "u"));

    variables.put("escalationTarget", "escalation_path");
    assertThat(evaluate("create-escalation_body", variables))
        .containsEntry("escalation_path_id", "p")
        .doesNotContainKey("user_ids");

    variables.put("escalationTarget", "users");
    assertThat(evaluate("create-escalation_body", variables))
        .containsEntry("user_ids", List.of("u"))
        .doesNotContainKey("escalation_path_id");
    variables.put("userIds", List.of("u", "v"));
    assertThat(evaluate("create-escalation_body", variables))
        .containsEntry("user_ids", List.of("u", "v"));
  }

  @Test
  void anAttachmentHoldsEitherAUrlOrAnExternalId() {
    // The fields that a dropdown hides are not mapped, so they hold process variables.
    Map<String, Object> variables =
        new HashMap<>(
            Map.of("incidentId", "i", "resourceUrl", "https://x", "externalId", 42, "title", "T"));
    variables.put("emoji", null);

    variables.put("resourceType", "arbitrary_url");
    variables.put("referenceType", "external_id");
    assertThat(evaluate("attach-resource_body", variables))
        .containsEntry("incident_id", "i")
        .containsEntry(
            "resource", Map.of("resource_type", "arbitrary_url", "url", "https://x", "title", "T"));

    variables.put("resourceType", "jira_issue");
    assertThat(evaluate("attach-resource_body", variables))
        .containsEntry("resource", Map.of("resource_type", "jira_issue", "external_id", "42"));

    variables.put("referenceType", "url");
    assertThat(evaluate("attach-resource_body", variables))
        .containsEntry("resource", Map.of("resource_type", "jira_issue", "url", "https://x"));
  }

  @Test
  void pathsAcceptIdsAndNumbers() {
    assertThat(evaluatePath("get-incident_$path", Map.of("id", 123)))
        .isEqualTo("/v2/incidents/123");
    assertThat(evaluatePath("get-incident_$path", Map.of("id", "123")))
        .isEqualTo("/v2/incidents/123");
    assertThat(evaluatePath("update-incident_$path", Map.of("id", "01FDAG4SAP5TYPT98WGR2N7W91")))
        .isEqualTo("/v2/incidents/01FDAG4SAP5TYPT98WGR2N7W91/actions/edit");
    assertThat(evaluatePath("get-escalation_$path", Map.of("id", "01FDAG4SAP5TYPT98WGR2N7W91")))
        .isEqualTo("/v3/escalations/01FDAG4SAP5TYPT98WGR2N7W91");
  }

  @Test
  void anIdThatWouldCallAnotherEndpointFailsTheTask() {
    for (String path :
        List.of("get-incident_$path", "update-incident_$path", "get-escalation_$path")) {
      for (String id :
          Arrays.asList(null, "", "..", "a/b", "../incident_updates?x=", "a#b", "a b")) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("id", id);
        assertThat(failureMessage(path, variables))
            .as(path + " with " + id)
            .contains("ID is empty or has characters other than letters, digits, _ and -");
      }
    }
  }

  @Test
  void findUsersNeedsAnEmailAddress() {
    Map<String, Object> variables = nulls("find-users");
    assertThat(failureMessage("find-users_$path", variables))
        .contains("Find users needs an email address");
    variables.put("email", "");
    assertThat(failureMessage("find-users_$path", variables))
        .contains("Find users needs an email address");
    variables.put("email", "ada@example.com");
    assertThat(evaluatePath("find-users_$path", variables)).isEqualTo("/v2/users");
    assertThat(evaluate("find-users_$queryParameters", variables))
        .containsOnly(Map.entry("email", "ada@example.com"));
  }

  @Test
  void listIncidentsWithoutFiltersSendsOnlyTheDefaultFilterMode() {
    Map<String, Object> variables = nulls("list-incidents");
    assertThat(evaluatePath("list-incidents_$path", variables))
        .isEqualTo("/v2/incidents?filter_mode=all");
  }

  @Test
  void aFilterFromALookupThatFoundNothingDoesNotListAllIncidents() {
    for (String filter : List.of("statusIds", "statusCategories", "severityIds")) {
      for (List<String> value :
          List.of(
              List.<String>of(),
              Collections.<String>singletonList(null),
              Arrays.asList("a", null))) {
        Map<String, Object> variables = nulls("list-incidents");
        variables.put(filter, value);
        assertThat(failureMessage("list-incidents_$path", variables))
            .as(filter + " " + value)
            .contains("filter is an empty list or contains null");
      }
    }
  }

  @Test
  void listIncidentsRepeatsEachFilterOncePerValue() {
    Map<String, Object> variables = nulls("list-incidents");
    variables.put("statusIds", List.of("s1", "s2"));
    variables.put("statusCategories", "live"); // a single value works like a list of one
    variables.put("severityIds", List.of("sev"));
    variables.put("createdFrom", LocalDate.of(2026, 1, 1)); // a FEEL date
    variables.put("createdTo", "2026-01-31");
    variables.put("pageSize", 250);
    variables.put("after", "last");

    assertThat(evaluatePath("list-incidents_$path", variables))
        .isEqualTo(
            "/v2/incidents?filter_mode=all"
                + "&status%5Bone_of%5D=s1&status%5Bone_of%5D=s2"
                + "&status_category%5Bone_of%5D=live"
                + "&severity%5Bone_of%5D=sev"
                + "&created_at%5Bgte%5D=2026-01-01"
                + "&created_at%5Blte%5D=2026-01-31"
                + "&page_size=250&after=last");
  }

  @Test
  void everyCodePointInAFilterValueSurvivesAsAValidUrl() {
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
      if (!value.isEmpty()) {
        values.add(value.toString());
      }
    }
    values.add(new StringBuilder().appendCodePoint(0x10000).appendCodePoint(0x1F389).toString());
    Map<String, Object> variables = nulls("list-incidents");
    variables.put("statusIds", values);

    URI url =
        URI.create("https://api.incident.io" + evaluatePath("list-incidents_$path", variables));

    assertThat(url.getHost()).isEqualTo("api.incident.io");
    assertThat(url.getRawPath()).isEqualTo("/v2/incidents");
    assertThat(Arrays.stream(url.getRawQuery().split("&")).skip(1))
        .extracting(parameter -> {
          assertThat(parameter).startsWith("status%5Bone_of%5D=");
          return URLDecoder.decode(
              parameter.substring("status%5Bone_of%5D=".length()), StandardCharsets.UTF_8);
        })
        .containsExactlyElementsOf(values);
  }

  @Test
  void escapedCodePointsAreExactlyTheQuerySyntaxAndWhatUriCreateRejects() {
    List<Integer> rejected = new ArrayList<>();
    for (int codePoint = 0; codePoint <= Character.MAX_CODE_POINT; codePoint++) {
      if (codePoint <= 0xFFFF && Character.isSurrogate((char) codePoint)) {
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

  /** The inputs of an operation's visible fields, all empty. */
  private static Map<String, Object> nulls(String operation) {
    Map<String, Object> variables = new HashMap<>();
    template.properties().stream()
        .filter(p -> "parameters".equals(p.getGroup()) && !(p instanceof HiddenProperty))
        .filter(p -> operation.equals(operationOf(p)))
        .forEach(p -> variables.put(((ZeebeInput) p.getBinding()).name(), null));
    return variables;
  }

  /** The inputs of an operation's visible fields, all set. */
  private static Map<String, Object> allFields(String operation) {
    Map<String, Object> variables = nulls(operation);
    variables.replaceAll((name, value) -> "x");
    return variables;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> evaluate(String id, Map<String, Object> variables) {
    return (Map<String, Object>) evaluateFeel(id, variables);
  }

  private static String evaluatePath(String id, Map<String, Object> variables) {
    return (String) evaluateFeel(id, variables);
  }

  private static Object evaluateFeel(String id, Map<String, Object> variables) {
    String expression = ((String) property(id).getValue()).substring(1); // drop "="
    var result = FEEL.evaluateExpression(expression, variables);
    assertThat(result.isSuccess()).as(String.valueOf(result.failure())).isTrue();
    return result.result();
  }

  /** The message of the FEEL assertion that fails the expression. */
  private static String failureMessage(String id, Map<String, Object> variables) {
    String expression = ((String) property(id).getValue()).substring(1); // drop "="
    var result = FEEL.evaluateExpression(expression, variables);
    assertThat(result.isSuccess()).as(id + " with " + variables).isFalse();
    // The engine's message also quotes the expression, so only the part after it counts.
    String message = result.failure().message();
    return message.substring(message.lastIndexOf("': ") + 3);
  }

  @SuppressWarnings("unchecked")
  private static List<String> keys(Object context) {
    return List.copyOf(((Map<String, Object>) context).keySet());
  }

  private static List<String> choices(String id) {
    return ((DropdownProperty) property(id))
        .getChoices().stream().map(DropdownChoice::value).toList();
  }

  private static List<String> enumValues(JsonNode schema) {
    List<String> values = new ArrayList<>();
    schema.path("enum").forEach(value -> values.add(value.asText()));
    assertThat(values).isNotEmpty();
    return values;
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
