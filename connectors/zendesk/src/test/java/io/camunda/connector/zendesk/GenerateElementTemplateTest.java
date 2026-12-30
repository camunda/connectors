/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.zendesk;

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

  /** Larger than an int, like the IDs of current Zendesk accounts. */
  private static final long LARGE_ID = 8929981612030L;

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
            "element-templates/zendesk-connector.json is stale -- rerun `mvn -pl"
                + " connectors/zendesk test-compile exec:java"
                + " -Dexec.mainClass=io.camunda.connector.zendesk.GenerateElementTemplate"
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
            "Create ticket",
            "Get ticket",
            "Update ticket",
            "List ticket comments",
            "Search",
            "Create or update user",
            "Search users",
            "Create or update organization");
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
                "create-ticket", "POST /api/v2/tickets",
                "get-ticket", "GET /api/v2/tickets/{ticket_id}",
                "update-ticket", "PUT /api/v2/tickets/{ticket_id}",
                "list-ticket-comments", "GET /api/v2/tickets/{ticket_id}/comments",
                "search", "GET /api/v2/search",
                "create-or-update-user", "POST /api/v2/users/create_or_update",
                "search-users", "GET /api/v2/users/search",
                "create-or-update-organization", "POST /api/v2/organizations/create_or_update"));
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
    JsonNode schemas = GenerateElementTemplate.patchedSpec().at("/components/schemas");
    Map<String, Object> createByEmail = allFields("create-ticket");
    createByEmail.put("requesterType", "email");
    Map<String, Object> createById = allFields("create-ticket");
    createById.put("requesterType", "id");
    Map<String, Object> update = allFields("update-ticket");
    update.put("safeUpdate", "true");

    Map<String, Object> ticket = body("create-ticket", createByEmail);
    assertWritable(schemas.path("TicketObject"), ticket);
    assertThat(ticket).containsKeys("requester", "comment").doesNotContainKey("requester_id");
    assertWritable(schemas.path("TicketCommentObject"), ticket.get("comment"));
    assertWritable(schemas.path("TicketObject"), body("create-ticket", createById));
    assertWritable(schemas.path("TicketObject"), body("update-ticket", update));
    assertThat(body("update-ticket", update))
        .containsKeys("comment", "safe_update", "updated_stamp");
    assertWritable(
        schemas.path("UserMergeInput"),
        body("create-or-update-user", allFields("create-or-update-user")));
    assertWritable(
        schemas.path("OrganizationCreateOrUpdateInput"),
        body("create-or-update-organization", allFields("create-or-update-organization")));
  }

  @Test
  void queryParametersAreThoseOfTheSpec() throws Exception {
    JsonNode spec = GenerateElementTemplate.patchedSpec();
    Map<String, String> paths =
        Map.of(
            "list-ticket-comments", "/api/v2/tickets/{ticket_id}/comments",
            "search", "/api/v2/search",
            "search-users", "/api/v2/users/search");

    paths.forEach((operation, path) -> {
      List<String> known = new ArrayList<>();
      for (JsonNode parameter : spec.path("paths").path(path).path("get").path("parameters")) {
        JsonNode resolved =
            parameter.has("$ref")
                ? spec.at(parameter.path("$ref").asText().substring(1))
                : parameter;
        if ("query".equals(resolved.path("in").asText())) {
          known.add(resolved.path("name").asText());
        }
      }
      Map<String, Object> sent = evaluate(operation + "_$queryParameters", allFields(operation));
      assertThat(sent.keySet())
          .as(operation)
          .isNotEmpty()
          .allSatisfy(name -> assertThat(known).contains(name.replaceAll("\\[.*]", "")));
    });
  }

  @Test
  void helpTextNamesTheValuesOfTheSpec() throws Exception {
    JsonNode ticket =
        GenerateElementTemplate.patchedSpec().at("/components/schemas/TicketObject/properties");
    for (String field : List.of("status", "priority", "type")) {
      assertThat(ticket.path(field).path("enum")).as(field).isNotEmpty();
      for (JsonNode value : ticket.path(field).path("enum")) {
        assertThat(property("create-ticket_" + field).getTooltip())
            .contains("<code>" + value.asText() + "</code>");
      }
    }
    assertThat(choices("list-ticket-comments_sort"))
        .containsExactlyInAnyOrder("created_at", "-created_at");
  }

  @Test
  void offersAReusableZendeskCredential() {
    ConfigurationTemplate credential = template.configurationTemplates().getFirst();

    assertThat(template.configurationTemplates()).hasSize(1);
    assertThat(credential.id()).isEqualTo("io.camunda.connectors:zendesk-authentication:1");
    assertThat(credential.properties())
        .extracting(p -> ((ConfigurationTemplateProperty) p.getBinding()).name())
        .containsExactly(
            "parameters.subdomain",
            "baseUrl",
            "authentication.type",
            "authentication.oauthTokenEndpoint",
            "authentication.clientId",
            "authentication.clientSecret",
            "authentication.scopes",
            "authentication.clientAuthentication",
            "parameters.email",
            "authentication.username",
            "authentication.password");
    assertThat(credentialValue("baseUrl")).isEqualTo("https://${subdomain}.zendesk.com");
    assertThat(credentialValue("authentication.oauthTokenEndpoint"))
        .isEqualTo("https://${subdomain}.zendesk.com/oauth/tokens");
    assertThat(credentialValue("authentication.username")).isEqualTo("${email}/token");
    assertThat(credentialValue("authentication.clientAuthentication")).isEqualTo("credentialsBody");
    assertThat(credential.properties())
        .filteredOn(p -> Boolean.TRUE.equals(p.getSecret()))
        .extracting(Property::getId)
        .containsExactly("authentication.clientSecret", "authentication.password");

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

  @Test
  void theCredentialAndTheTaskOfferTheSameAuthentication() {
    DropdownProperty inline = (DropdownProperty) property("zendeskAuthentication");
    DropdownProperty credential =
        (DropdownProperty)
            template.configurationTemplates().getFirst().properties().stream()
                .filter(p -> "authenticationType".equals(p.getId()))
                .findFirst()
                .orElseThrow();

    assertThat(inline.getChoices()).isEqualTo(credential.getChoices());
    assertThat(inline.getValue()).isEqualTo("oauth-client-credentials-flow");
    assertThat(credential.getValue()).isEqualTo("oauth-client-credentials-flow");
    assertThat(property("authentication.scopes").getValue())
        .isEqualTo(credentialValue("authentication.scopes"));
  }

  @Test
  void theDefaultScopesAreThoseThatTheSpecNamesForTheOperations() throws Exception {
    JsonNode spec =
        new ObjectMapper().readTree(Files.readString(GenerateElementTemplate.specPath()));
    List<String> scopes =
        List.of(((String) property("authentication.scopes").getValue()).split(" "));
    for (JsonNode path : spec.path("paths")) {
      for (JsonNode operation : path) {
        if (operation.has("operationId")) {
          List<String> accepted = new ArrayList<>();
          for (JsonNode requirement : operation.path("security")) {
            requirement.path("oauth2").forEach(scope -> accepted.add(scope.asText()));
          }
          assertThat(scopes)
              .as(operation.path("operationId").asText())
              .containsAnyElementsOf(accepted);
        }
      }
    }
  }

  @ParameterizedTest
  @CsvSource({
    "acme,true",
    "acme-2,true",
    "camunda.secrets.ZENDESK_SUBDOMAIN,true",
    "https://acme.zendesk.com,false",
    "acme.zendesk.com,false",
    "evil.example/,false",
    "acme?x,false",
    "acme#x,false",
    "'acme ',false",
    "-acme,false"
  })
  void theCredentialAcceptsOnlyASubdomainOrASecret(String value, boolean valid) {
    // Only syntax that JavaScript regular expressions share: Modeler evaluates the pattern.
    Property subdomain = template.configurationTemplates().getFirst().properties().getFirst();
    assertThat(value.matches(subdomain.getConstraints().pattern().value())).isEqualTo(valid);
  }

  @ParameterizedTest
  @CsvSource({
    "acme,true",
    "=subdomain,true",
    "{{secrets.ZENDESK_SUBDOMAIN}},true",
    "{{ secrets.ZENDESK_SUBDOMAIN }},true",
    "https://acme.zendesk.com,false",
    "acme.zendesk.com,false",
    "acme?x,false",
    "acme#x,false"
  })
  void theTaskAcceptsASubdomainAnExpressionOrASecret(String value, boolean valid) {
    assertThat(value.matches(property("zendeskSubdomain").getConstraints().pattern().value()))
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
  void theBaseUrlIsAlwaysAZendeskHost() {
    assertThat(evaluateFeel("baseUrl", Map.of("zendeskSubdomain", "acme")))
        .isEqualTo("https://acme.zendesk.com");
    assertThat(evaluateFeel("baseUrl", Map.of("zendeskSubdomain", "{{secrets.SUBDOMAIN}}")))
        .isEqualTo("https://{{secrets.SUBDOMAIN}}.zendesk.com");
    // What =camunda.secrets.SUBDOMAIN gives before the engine replaces it at job activation.
    assertThat(evaluateFeel("baseUrl", Map.of("zendeskSubdomain", "camunda.secrets.SUBDOMAIN")))
        .isEqualTo("https://camunda.secrets.SUBDOMAIN.zendesk.com");
    for (String subdomain :
        Arrays.asList(
            null, "", "evil.example/", "evil.example#", "evil.example?a=", "a.b", "a b")) {
      Map<String, Object> variables = new HashMap<>();
      variables.put("zendeskSubdomain", subdomain);
      assertThat(failureMessage("baseUrl", variables))
          .as(String.valueOf(subdomain))
          .contains("Subdomain is empty or has characters other than letters, digits and -");
    }
    assertThat(
            evaluateFeel(
                "authentication.oauthTokenEndpoint", Map.of("baseUrl", "https://acme.zendesk.com")))
        .isEqualTo("https://acme.zendesk.com/oauth/tokens");
    assertThat(evaluateFeel("authentication.username", Map.of("zendeskEmail", "ada@example.com")))
        .isEqualTo("ada@example.com/token");
  }

  @Test
  void hidesTheInlineAuthenticationOnceACredentialIsBound() {
    for (String id :
        List.of("zendeskSubdomain", "baseUrl", "zendeskAuthentication", "authentication.type")) {
      assertThat(property(id).getCondition()).as(id).isEqualTo(NO_CREDENTIAL);
    }
    Map<String, List<String>> fields =
        Map.of(
            "oauth-client-credentials-flow",
            List.of(
                "authentication.oauthTokenEndpoint",
                "authentication.clientId",
                "authentication.clientSecret",
                "authentication.scopes",
                "authentication.clientAuthentication"),
            "basic",
            List.of("zendeskEmail", "authentication.username", "authentication.password"));
    fields.forEach((type, ids) ->
        assertThat(ids)
            .allSatisfy(id ->
                assertThat(property(id).getCondition())
                    .as(id)
                    .isEqualTo(
                        new AllMatch(NO_CREDENTIAL, new Equals("zendeskAuthentication", type)))));
    assertThat(property("authentication.clientSecret").getSecret()).isTrue();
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
    assertThat(checked).isGreaterThan(60);
    assertOrder("zendeskSubdomain", "baseUrl", "authentication.oauthTokenEndpoint");
    // Zeebe evaluates all authentication.* mappings at the place of the first one.
    assertOrder("baseUrl", "zendeskAuthentication", "zendeskEmail", "authentication.type");
    assertThat(property("authentication.type").getValue()).isEqualTo("=zendeskAuthentication");
    assertThat(properties.stream().map(Property::getId).filter(Objects::nonNull))
        .filteredOn(id -> id.startsWith("authentication."))
        .first()
        .isEqualTo("authentication.type");
    assertOrder("baseUrl", "url");
    assertOrder("search_$path", "relativeUrl");
  }

  @Test
  void placeholdersOfFeelFieldsHaveNoEqualsSign() {
    // Modeler adds the "=" of a FEEL-required field itself, so a placeholder with one asks for
    // "==".
    assertThat(template.properties())
        .filteredOn(p -> p.getFeel() == FeelMode.required && p.getPlaceholder() != null)
        .hasSize(14)
        .allSatisfy(p -> assertThat(p.getPlaceholder()).as(p.getId()).doesNotStartWith("="))
        .allSatisfy(p ->
            assertThat(FEEL.parseExpression(p.getPlaceholder()).isSuccess())
                .as(p.getId())
                .isTrue());
  }

  @Test
  void onlyTicketWritesDefaultToZeroRetries() {
    Property retries = property("retryCount");
    Property notIdempotent = property("retryCountNotIdempotent");

    assertThat(notIdempotent.getValue()).isEqualTo("0");
    assertThat(notIdempotent.getCondition())
        .isEqualTo(new OneOf("operationId", List.of("create-ticket", "update-ticket")));
    assertThat(notIdempotent.getBinding()).isEqualTo(retries.getBinding());
    assertThat(retries.getValue()).isEqualTo("3");
    List<String> covered = new ArrayList<>(((OneOf) retries.getCondition()).oneOf());
    covered.addAll(((OneOf) notIdempotent.getCondition()).oneOf());
    assertThat(covered).containsExactlyInAnyOrderElementsOf(GenerateElementTemplate.OPERATION_IDS);
  }

  @Test
  void theIdempotencyKeyIsAFeelExpressionAndSentOnlyIfSet() {
    Property key = property("create-ticket_idempotencyKey");
    assertThat(key.getFeel()).isEqualTo(FeelMode.required);
    assertThat(key.getTooltip())
        .contains("new value for each new ticket", "iteration of a loop", "only for retries");

    Map<String, Object> variables = nulls("create-ticket");
    assertThat(evaluate("create-ticket_$headers", variables))
        .containsOnly(Map.entry("Accept", "application/json"));
    variables.put("idempotencyKey", 4711);
    assertThat(evaluate("create-ticket_$headers", variables))
        .containsOnly(
            Map.entry("Accept", "application/json"), Map.entry("Idempotency-Key", "4711"));
  }

  @Test
  void emptyFieldsAreLeftOutOfTheBody() {
    // "value" and "v" are also names of process variables, which must not stand in for an empty
    // field.
    Map<String, Object> variables = nulls("create-ticket");
    variables.putAll(
        Map.of(
            "value", "process variable",
            "v", "process variable",
            "comment", "It is offline",
            "commentFormat", "text",
            "commentType", "public",
            "requesterType", "apiUser",
            "subject", ""));

    assertThat(body("create-ticket", variables))
        .containsOnly(Map.entry("comment", Map.of("body", "It is offline", "public", true)));
  }

  @Test
  void idsAreSentAsNumbers() {
    Map<String, Object> variables = nulls("create-ticket");
    variables.putAll(
        Map.of(
            "comment", "<p>Hi</p>",
            "commentFormat", "html",
            "commentType", "internal",
            "requesterType", "id",
            "requesterId", String.valueOf(LARGE_ID),
            "groupId", LARGE_ID,
            "assigneeId", 35436));

    Map<String, Object> ticket = body("create-ticket", variables);

    assertThat(ticket)
        .containsEntry("comment", Map.of("html_body", "<p>Hi</p>", "public", false))
        .containsOnlyKeys("comment", "requester_id", "group_id", "assignee_id");
    assertThat(((Number) ticket.get("requester_id")).longValue()).isEqualTo(LARGE_ID);
    assertThat(((Number) ticket.get("group_id")).longValue()).isEqualTo(LARGE_ID);
    assertThat(((Number) ticket.get("assignee_id")).longValue()).isEqualTo(35436);
  }

  @Test
  void numbersInTextFieldsAreSentAsText() {
    Map<String, Object> variables = nulls("create-ticket");
    variables.putAll(
        Map.of(
            "subject",
            4711,
            "comment",
            42,
            "commentFormat",
            "text",
            "commentType",
            "public",
            "requesterType",
            "apiUser",
            "externalId",
            4711));

    assertThat(body("create-ticket", variables))
        .containsOnly(
            Map.entry("subject", "4711"),
            Map.entry("comment", Map.of("body", "42", "public", true)),
            Map.entry("external_id", "4711"));
  }

  @Test
  void aRequesterIsEitherAnEmailAddressOrAnId() {
    // The fields of the other choices are hidden and not mapped, so they hold process variables.
    Map<String, Object> variables = nulls("create-ticket");
    variables.putAll(
        Map.of(
            "comment", "c",
            "commentFormat", "text",
            "commentType", "public",
            "requesterEmail", "jane@example.com",
            "requesterId", 1));

    variables.put("requesterType", "email");
    assertThat(body("create-ticket", variables))
        .containsEntry("requester", Map.of("email", "jane@example.com"))
        .doesNotContainKey("requester_id");
    variables.put("requesterType", "id");
    assertThat(body("create-ticket", variables)).doesNotContainKey("requester");
    variables.put("requesterType", "apiUser");
    assertThat(body("create-ticket", variables)).containsOnlyKeys("comment");
  }

  @Test
  void anUnusableValueInATicketFailsTheTask() {
    Map<String, Object> valid = nulls("create-ticket");
    valid.putAll(
        Map.of(
            "comment", "c",
            "commentFormat", "text",
            "commentType", "public",
            "requesterType", "email",
            "requesterEmail", "jane@example.com"));
    assertThat(body("create-ticket", valid)).containsOnlyKeys("comment", "requester");

    assertBodyFails("create-ticket", valid, "comment", null, "Create ticket needs a description");
    assertBodyFails("create-ticket", valid, "comment", "", "Create ticket needs a description");
    assertBodyFails("create-ticket", valid, "requesterEmail", null, "Requester email is empty");
    assertBodyFails("create-ticket", valid, "groupId", "Support", "Group ID is not a number");
    assertBodyFails("create-ticket", valid, "assigneeId", "1 2", "Assignee ID is not a number");
    assertBodyFails(
        "create-ticket", valid, "organizationId", "x", "Organization ID is not a number");
    assertBodyFails(
        "create-ticket", valid, "tags", Arrays.asList("a", null), "Tags contains an empty value");
    assertBodyFails("create-ticket", valid, "tags", List.of(""), "Tags contains an empty value");
    assertBodyFails(
        "create-ticket",
        valid,
        "customFields",
        Collections.singletonList(null),
        "Custom fields contains an empty value");
    assertBodyFails(
        "create-ticket",
        valid,
        "additionalFields",
        List.of(1),
        "Additional fields is not a FEEL context");
    valid.put("requesterType", "id");
    assertBodyFails("create-ticket", valid, "requesterId", null, "Requester ID is empty");
    assertBodyFails("create-ticket", valid, "requesterId", "jane", "Requester ID is not a number");
  }

  @Test
  void anUpdateSendsACommentOnlyIfOneIsChosen() {
    Map<String, Object> variables = nulls("update-ticket");
    variables.putAll(
        Map.of(
            "commentType", "none",
            "comment", "process variable",
            "commentFormat", "process variable",
            "safeUpdate", "false",
            "updatedStamp", "process variable",
            "status", "solved"));
    assertThat(body("update-ticket", variables)).containsOnly(Map.entry("status", "solved"));

    variables.putAll(
        Map.of("commentType", "internal", "comment", "Checked", "commentFormat", "text"));
    assertThat(body("update-ticket", variables))
        .containsEntry("comment", Map.of("body", "Checked", "public", false));
    variables.put("commentType", "public");
    assertThat(body("update-ticket", variables))
        .containsEntry("comment", Map.of("body", "Checked", "public", true));
    assertBodyFails("update-ticket", variables, "comment", null, "Comment text is empty");
  }

  @Test
  void aSafeUpdateNeedsTheLastKnownUpdate() {
    Map<String, Object> variables = nulls("update-ticket");
    variables.putAll(Map.of("commentType", "none", "safeUpdate", "true"));
    variables.put("updatedStamp", "2026-01-31T16:53:51Z");
    assertThat(body("update-ticket", variables))
        .containsOnly(
            Map.entry("safe_update", true), Map.entry("updated_stamp", "2026-01-31T16:53:51Z"));
    assertBodyFails("update-ticket", variables, "updatedStamp", null, "Last known update is empty");
  }

  @Test
  void anEmptyListClearsTagsAndASingleValueIsAList() {
    Map<String, Object> variables = nulls("update-ticket");
    variables.putAll(Map.of("commentType", "none", "safeUpdate", "false", "tags", List.of()));
    assertThat(body("update-ticket", variables)).containsOnly(Map.entry("tags", List.of()));
    variables.put("tags", "vip");
    assertThat(body("update-ticket", variables)).containsOnly(Map.entry("tags", List.of("vip")));
  }

  @Test
  void additionalFieldsOverrideTheOthersAndCanClearAField() {
    Map<String, Object> variables = nulls("update-ticket");
    Map<String, Object> additional = new HashMap<>();
    additional.put("assignee_id", null);
    additional.put("status", "open");
    additional.put("brand_id", 123);
    variables.putAll(
        Map.of(
            "commentType", "none",
            "safeUpdate", "false",
            "status", "solved",
            "additionalFields", additional));

    assertThat(body("update-ticket", variables))
        .containsEntry("assignee_id", null)
        .containsEntry("status", "open")
        .containsOnlyKeys("assignee_id", "status", "brand_id");
  }

  @Test
  void aUserNeedsAnEmailAddressOrAnExternalId() {
    Map<String, Object> variables = nulls("create-or-update-user");
    variables.putAll(Map.of("name", "Jane", "skipVerifyEmail", "true"));
    String message = "Create or update user needs an email address or an external ID";
    assertThat(failureMessage("create-or-update-user_body", variables)).contains(message);
    assertBodyFails("create-or-update-user", variables, "email", "", message);

    variables.put("externalId", 4711);
    assertThat(body("create-or-update-user", variables))
        .containsOnly(
            Map.entry("name", "Jane"),
            Map.entry("external_id", "4711"),
            Map.entry("skip_verify_email", true));
    // The additional fields are part of the check: they can clear the only key or set one.
    assertBodyFails(
        "create-or-update-user",
        variables,
        "additionalFields",
        Collections.singletonMap("external_id", null),
        message);
    Map<String, Object> byId = new HashMap<>(variables);
    byId.put("externalId", null);
    byId.put("additionalFields", Map.of("id", 35436));
    assertThat(body("create-or-update-user", byId)).containsKeys("id", "name");

    variables.put("userFields", Map.of("plan", "gold"));
    assertThat(body("create-or-update-user", variables))
        .containsEntry("user_fields", Map.of("plan", "gold"));
    assertBodyFails(
        "create-or-update-user",
        variables,
        "userFields",
        "gold",
        "User fields is not a FEEL context");
  }

  @Test
  void anOrganizationNeedsAnId() {
    Map<String, Object> variables = nulls("create-or-update-organization");
    variables.put("name", "Acme");
    assertThat(failureMessage("create-or-update-organization_body", variables))
        .contains("Create or update organization needs an external ID or an organization ID");

    variables.put("externalId", "ACME-1");
    variables.put("domainNames", List.of("example.com"));
    assertThat(body("create-or-update-organization", variables))
        .containsOnly(
            Map.entry("name", "Acme"),
            Map.entry("external_id", "ACME-1"),
            Map.entry("domain_names", List.of("example.com")));
    assertBodyFails(
        "create-or-update-organization",
        variables,
        "additionalFields",
        Collections.singletonMap("external_id", null),
        "Create or update organization needs an external ID or an organization ID");
  }

  @Test
  void ticketPathsAcceptNumbersAndText() {
    assertThat(evaluatePath("get-ticket", Map.of("ticketId", 35436)))
        .isEqualTo("/api/v2/tickets/35436");
    assertThat(evaluatePath("update-ticket", Map.of("ticketId", LARGE_ID)))
        .isEqualTo("/api/v2/tickets/8929981612030");
    assertThat(evaluatePath("list-ticket-comments", Map.of("ticketId", "35436")))
        .isEqualTo("/api/v2/tickets/35436/comments");
  }

  @Test
  void aTicketIdThatWouldCallAnotherEndpointFailsTheTask() {
    for (String operation : List.of("get-ticket", "update-ticket", "list-ticket-comments")) {
      for (String id : Arrays.asList(null, "", "..", "1/2", "1?x=", "1#b", "1 2", "update_many")) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("ticketId", id);
        assertThat(failureMessage(operation + "_$path", variables))
            .as(operation + " with " + id)
            .contains("Ticket ID is empty or not a number");
      }
    }
  }

  @Test
  void aSearchWithoutAValueFailsInsteadOfReturningEverything() {
    for (String empty : Arrays.asList(null, "")) {
      Map<String, Object> variables = new HashMap<>();
      variables.put("query", empty);
      assertThat(failureMessage("search_$path", variables)).contains("Search needs a query");

      // The hidden field is not mapped, so it holds a process variable.
      variables.putAll(Map.of("searchBy", "query", "externalId", "process variable"));
      assertThat(failureMessage("search-users_$path", variables))
          .contains("Search users needs a query or an external ID");
      variables.putAll(Map.of("searchBy", "externalId", "query", "process variable"));
      variables.put("externalId", empty);
      assertThat(failureMessage("search-users_$path", variables))
          .contains("Search users needs a query or an external ID");
    }
    assertThat(evaluatePath("search", Map.of("query", "type:ticket"))).isEqualTo("/api/v2/search");
    assertThat(evaluatePath("search-users", Map.of("searchBy", "externalId", "externalId", 7)))
        .isEqualTo("/api/v2/users/search");
  }

  @Test
  void emptyQueryParametersAreNotSent() {
    Map<String, Object> search = nulls("search");
    search.putAll(Map.of("query", "type:ticket", "sortBy", "relevance", "sortOrder", "desc"));
    assertThat(evaluate("search_$queryParameters", search))
        .containsOnly(Map.entry("query", "type:ticket"));
    search.putAll(Map.of("sortBy", "created_at", "page", "2", "perPage", "50"));
    assertThat(evaluate("search_$queryParameters", search))
        .containsOnly(
            Map.entry("query", "type:ticket"),
            Map.entry("sort_by", "created_at"),
            Map.entry("sort_order", "desc"),
            Map.entry("page", "2"),
            Map.entry("per_page", "50"));

    Map<String, Object> users = nulls("search-users");
    users.putAll(Map.of("searchBy", "query", "query", "jane", "externalId", "process variable"));
    assertThat(evaluate("search-users_$queryParameters", users))
        .containsOnly(Map.entry("query", "jane"));
    users.put("brandId", 0);
    assertThat(evaluate("search-users_$queryParameters", users))
        .containsOnlyKeys("query", "brand_id");
  }

  @Test
  void commentsAlwaysUseTheCursorPagination() {
    Map<String, Object> variables = nulls("list-ticket-comments");
    variables.put("sort", "created_at");
    Map<String, Object> parameters = evaluate("list-ticket-comments_$queryParameters", variables);
    assertThat(parameters).containsOnlyKeys("sort", "page[size]");
    assertThat(((Number) parameters.get("page[size]")).intValue()).isEqualTo(100);

    variables.putAll(Map.of("pageSize", "10", "pageAfter", "cursor=="));
    assertThat(evaluate("list-ticket-comments_$queryParameters", variables))
        .containsOnly(
            Map.entry("sort", "created_at"),
            Map.entry("page[size]", "10"),
            Map.entry("page[after]", "cursor=="));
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
    variables.replaceAll((name, value) -> {
      if (name.endsWith("Id") && !"externalId".equals(name)) {
        return 1;
      }
      return "additionalFields".equals(name)
              || name.endsWith("nFields")
              || "userFields".equals(name)
          ? Map.of()
          : "x";
    });
    return variables;
  }

  /** The object inside the wrapper of the request body. */
  @SuppressWarnings("unchecked")
  private static Map<String, Object> body(String operation, Map<String, Object> variables) {
    Map<String, Object> body = evaluate(operation + "_body", variables);
    assertThat(body).hasSize(1);
    return (Map<String, Object>) body.values().iterator().next();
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

  private static List<String> choices(String id) {
    return ((DropdownProperty) property(id))
        .getChoices().stream().map(DropdownChoice::value).toList();
  }

  private static Object credentialValue(String binding) {
    return template.configurationTemplates().getFirst().properties().stream()
        .filter(p -> new ConfigurationTemplateProperty(binding).equals(p.getBinding()))
        .findFirst()
        .orElseThrow()
        .getValue();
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
