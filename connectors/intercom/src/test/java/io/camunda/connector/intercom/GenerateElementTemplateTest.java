/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.intercom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.generator.dsl.ConfigurationProperty;
import io.camunda.connector.generator.dsl.DropdownProperty;
import io.camunda.connector.generator.dsl.DropdownProperty.DropdownChoice;
import io.camunda.connector.generator.dsl.ElementTemplate;
import io.camunda.connector.generator.dsl.HiddenProperty;
import io.camunda.connector.generator.dsl.NumberProperty;
import io.camunda.connector.generator.dsl.Property;
import io.camunda.connector.generator.dsl.PropertyBinding.ConfigurationTemplateProperty;
import io.camunda.connector.generator.dsl.PropertyBinding.ZeebeInput;
import io.camunda.connector.generator.dsl.PropertyBinding.ZeebeTaskDefinition;
import io.camunda.connector.generator.dsl.PropertyCondition;
import io.camunda.connector.generator.dsl.PropertyCondition.AllMatch;
import io.camunda.connector.generator.dsl.PropertyCondition.Equals;
import io.camunda.connector.generator.dsl.PropertyCondition.IsActive;
import io.camunda.connector.generator.dsl.PropertyCondition.IsEmpty;
import io.camunda.connector.generator.dsl.PropertyCondition.OneOf;
import io.camunda.connector.generator.java.annotation.FeelMode;
import io.camunda.connector.generator.java.json.ElementTemplateModule;
import io.camunda.connector.generator.openapi.OpenApiOutboundTemplateGenerator;
import java.lang.module.ModuleDescriptor;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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

  private static final ObjectMapper MAPPER = new ObjectMapper();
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
            "element-templates/intercom-connector.json is stale -- rerun `mvn -pl"
                + " connectors/intercom test-compile exec:java"
                + " -Dexec.mainClass=io.camunda.connector.intercom.GenerateElementTemplate"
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
            "Create contact",
            "Search contacts",
            "Update contact",
            "Add contact note",
            "Send message",
            "Get conversation",
            "Search conversations",
            "Reply to conversation",
            "Manage conversation",
            "Create ticket",
            "Get ticket",
            "Update ticket");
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
  void patchedSpecOffersBearerAuthenticationOnlyAndNoVersionHeaderField() throws Exception {
    JsonNode spec = GenerateElementTemplate.patchedSpec();

    assertThat(spec.at("/security").toString()).isEqualTo("[{\"bearerAuth\":[]}]");
    assertThat(spec.at("/components/securitySchemes").size()).isEqualTo(1);
    assertThat(spec.at("/paths").findValues("in"))
        .extracting(JsonNode::asText)
        .doesNotContain("header");
  }

  @Test
  void pinsTheLatestIntercomVersionTheSpecAllows() throws Exception {
    JsonNode versions =
        MAPPER
            .readTree(Files.readString(GenerateElementTemplate.specPath()))
            .at("/components/schemas/intercom_version/enum");

    // A spec refresh that adds a newer version fails here until the template is reviewed against
    // it. Versions are major.minor numbers, so 2.18 is later than 2.9.
    assertThat(versions).isNotEmpty();
    String latest = null;
    for (JsonNode version : versions) {
      if (latest == null
          || ModuleDescriptor.Version.parse(version.asText())
                  .compareTo(ModuleDescriptor.Version.parse(latest))
              > 0) {
        latest = version.asText();
      }
    }
    assertThat(GenerateElementTemplate.INTERCOM_VERSION).isEqualTo(latest);
    assertThat(
            MAPPER
                .readTree(Files.readString(GenerateElementTemplate.specPath()))
                .at("/info/version")
                .asText())
        .isEqualTo(GenerateElementTemplate.INTERCOM_VERSION);
  }

  @Test
  void everyOperationAcceptsJsonAndSendsThePinnedIntercomVersion() {
    assertThat(template.properties())
        .filteredOn(p -> new ZeebeInput("headers").equals(p.getBinding()))
        .hasSize(GenerateElementTemplate.OPERATION_IDS.size())
        .allSatisfy(p -> {
          assertThat(p).isInstanceOf(HiddenProperty.class);
          // Intercom answers HTTP 406 without Accept: application/json.
          assertThat(p.getValue())
              .isEqualTo("={Accept: \"application/json\", \"Intercom-Version\": \"2.18\"}");
        });
    assertThat(template.properties())
        .extracting(Property::getId)
        .filteredOn(Objects::nonNull)
        .noneMatch(id -> id.contains("_header_") || id.contains("_query_"));
  }

  @Test
  void offersAReusableIntercomCredentialWithTheRegion() throws Exception {
    assertThat(template.configurationTemplates())
        .singleElement()
        .satisfies(credential -> {
          assertThat(credential.id()).isEqualTo(GenerateElementTemplate.CREDENTIAL_ID);
          assertThat(credential.properties())
              .extracting(Property::getId)
              .containsExactly("authentication.type", "baseUrl", "authentication.token");
          assertThat(credential.properties().getFirst())
              .isInstanceOf(HiddenProperty.class)
              .extracting(Property::getValue)
              .isEqualTo("bearer");
          // The region's host, saved as the ServiceAuthenticationConfiguration base URL.
          assertThat(credential.properties().get(1))
              .isInstanceOfSatisfying(
                  DropdownProperty.class,
                  region -> {
                    assertThat(region.getBinding())
                        .isEqualTo(new ConfigurationTemplateProperty("baseUrl"));
                    assertThat(region.getValue()).isEqualTo("https://api.intercom.io");
                    assertThat(region.getChoices())
                        .extracting(DropdownChoice::name, DropdownChoice::value)
                        .containsExactly(
                            tuple("US", "https://api.intercom.io"),
                            tuple("Europe", "https://api.eu.intercom.io"),
                            tuple("Australia", "https://api.au.intercom.io"));
                  });
          assertThat(credential.properties().getLast().getSecret()).isTrue();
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
              // same name cannot replace the inline token.
              assertThat(chooser.getOptional()).isFalse();
            });
  }

  @Test
  void regionsAreTheServersOfTheSpec() throws Exception {
    List<String> servers = new ArrayList<>();
    GenerateElementTemplate.patchedSpec()
        .at("/servers")
        .forEach(server -> servers.add(server.get("url").asText()));

    assertThat(GenerateElementTemplate.REGIONS.values()).containsExactlyElementsOf(servers);
  }

  @Test
  void hidesInlineAuthenticationOnceACredentialIsBound() {
    List<Property> authentication =
        template.properties().stream()
            .filter(p -> "authentication".equals(p.getGroup()))
            .filter(p -> !GenerateElementTemplate.REST_CREDENTIAL_INPUT.equals(p.getId()))
            .toList();

    // The chooser, the inline token, then the region below it. A credential holds both.
    assertThat(authentication)
        .extracting(Property::getId)
        .containsExactly(
            GenerateElementTemplate.CREDENTIAL_CHOOSER_ID,
            "authType",
            "bearer",
            "authentication.token",
            "baseUrl");
    assertThat(authentication.getFirst().getCondition()).isNull();
    assertThat(authentication.subList(1, authentication.size()))
        .allSatisfy(p ->
            assertThat(p.getCondition())
                .isEqualTo(new IsEmpty(GenerateElementTemplate.CREDENTIAL_CHOOSER_ID, true)));
    assertThat(property("bearer").getValue()).isEqualTo("bearer");
    assertThat(property("authentication.token").getSecret()).isTrue();
    assertThat(property("baseUrl"))
        .isInstanceOfSatisfying(
            DropdownProperty.class,
            region ->
                assertThat(region.getChoices())
                    .extracting(DropdownChoice::value)
                    .containsExactlyElementsOf(GenerateElementTemplate.REGIONS.values()));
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
  void withACredentialSendsOnlyTheOperationPath() {
    var credentialChosen = new IsEmpty(GenerateElementTemplate.CREDENTIAL_CHOOSER_ID, false);
    var noCredential = new IsEmpty(GenerateElementTemplate.CREDENTIAL_CHOOSER_ID, true);

    assertThat(property("relativeUrl"))
        .isInstanceOf(HiddenProperty.class)
        .satisfies(p -> {
          assertThat(p.getValue()).isEqualTo("=operationPath");
          assertThat(p.getCondition()).isEqualTo(credentialChosen);
        });
    // The REST connector prefers url over the credential's base URL: map it to null, so a url
    // process variable cannot replace the region's host.
    assertThat(template.properties())
        .filteredOn(p -> new ZeebeInput("url").equals(p.getBinding()))
        .extracting(Property::getValue, Property::getCondition)
        .containsExactlyInAnyOrder(
            tuple("= baseUrl + operationPath", noCredential), tuple("=null", credentialChosen));
  }

  @Test
  void sendsOnlyTheMessageFormatAndTheEscapingChoiceAsQueryParameters() {
    assertThat(template.properties())
        .filteredOn(p -> new ZeebeInput("queryParameters").equals(p.getBinding()))
        .hasSize(GenerateElementTemplate.OPERATION_IDS.size())
        .allSatisfy(p -> assertThat(p).isInstanceOf(HiddenProperty.class))
        .filteredOn(p -> !"={}".equals(p.getValue()))
        .extracting(Property::getId)
        .containsExactlyInAnyOrder(
            "retrieveConversation_$queryParameters", "SearchContacts_$queryParameters");

    // Search contacts returns names and emails as stored by default, so they can be sent back.
    assertThat(property("SearchContacts_escapeIdentity").getValue()).isEqualTo("false");
    assertThat(evaluate("SearchContacts_$queryParameters", Map.of("escapeIdentity", "false")))
        .isEqualTo(json("{\"escape_identity\": \"false\"}"));
    assertThat(evaluate("SearchContacts_$queryParameters", Map.of("escapeIdentity", "true")))
        .isEqualTo(json("{\"escape_identity\": \"true\"}"));

    String query = "retrieveConversation_$queryParameters";
    assertThat(evaluate(query, Map.of("displayAs", "plaintext")))
        .isEqualTo(json("{\"display_as\": \"plaintext\"}"));
    // A display_as process variable is not sent: the dropdown always maps its input.
    assertThat(evaluate(query, Map.of("displayAs", "html"))).isEqualTo(json("{}"));
  }

  @Test
  void everyOperationHasABodyExceptTheGets() {
    assertThat(template.properties())
        .filteredOn(p -> new ZeebeInput("body").equals(p.getBinding()))
        .allSatisfy(p -> assertThat(p).isInstanceOf(HiddenProperty.class))
        .extracting(p -> ((Equals) p.getCondition()).equals())
        .containsExactlyInAnyOrderElementsOf(
            GenerateElementTemplate.OPERATION_IDS.stream()
                .filter(id -> !id.equals("retrieveConversation") && !id.equals("getTicket"))
                .toList());
  }

  @Test
  void createContactOffersTheExternalIdForUsersOnly() {
    // Intercom ignores an external ID for a lead without an error and assigns its own.
    assertThat(property("CreateContact_externalId").getCondition())
        .isEqualTo(
            new AllMatch(
                new Equals("operationId", "CreateContact"),
                new Equals("CreateContact_role", "user")));

    // For a lead the field is not mapped, so an externalId process variable must not be sent.
    assertThat(
            evaluate(
                "CreateContact_body",
                variables("role", "lead", "name", "Ada", "externalId", "C-42")))
        .isEqualTo(json("{\"role\": \"lead\", \"name\": \"Ada\"}"));
    assertThat(evaluate("CreateContact_body", variables("role", "user", "externalId", "C-42")))
        .isEqualTo(json("{\"role\": \"user\", \"external_id\": \"C-42\"}"));
  }

  @Test
  void createContactLeavesOutEmptyFields() {
    var variables = variables("role", "lead", "email", "ada@example.com");
    // Null inside custom attributes clears an attribute, so only the top level is filtered.
    Map<String, Object> customAttributes = new HashMap<>();
    customAttributes.put("plan", "pro");
    customAttributes.put("trial_end", null);
    variables.put("customAttributes", customAttributes);

    assertThat(evaluate("CreateContact_body", variables))
        .isEqualTo(
            json(
                "{\"role\": \"lead\", \"email\": \"ada@example.com\","
                    + " \"custom_attributes\": {\"plan\": \"pro\", \"trial_end\": null}}"));
  }

  @Test
  void updateContactSendsOnlyTheFieldsThatAreSet() {
    assertThat(evaluate("UpdateContact_body", variables("name", "Ada Lovelace")))
        .isEqualTo(json("{\"name\": \"Ada Lovelace\"}"));
  }

  @Test
  void searchSendsTheQueryAndPaginationOnlyWhenSet() {
    Map<String, Object> query = Map.of("field", "email", "operator", "=", "value", "a@b.c");
    var withoutPaging = variables();
    withoutPaging.put("query", query);
    var withPaging = variables("perPage", 20, "startingAfter", "WzE3MDAwMDAwMDBd");
    withPaging.put("query", query);

    for (String body : List.of("SearchContacts_body", "searchConversations_body")) {
      assertThat(evaluate(body, withoutPaging))
          .isEqualTo(
              json(
                  "{\"query\": {\"field\": \"email\", \"operator\": \"=\", \"value\": \"a@b.c\"}}"));
      assertThat(evaluate(body, withPaging).get("pagination"))
          .isEqualTo(json("{\"per_page\": 20, \"starting_after\": \"WzE3MDAwMDAwMDBd\"}"));
    }
  }

  @Test
  void numberFieldsSendTheirValueAsItIs() {
    // Modeler accepts only numbers in a Number field. A FEEL expression can still give a
    // non-number at runtime: it is sent as it is, so Intercom rejects it instead of it being
    // dropped and the default used without an error.
    assertThat(
            List.of(
                "SearchContacts_perPage",
                "searchConversations_perPage",
                "manageConversation_snoozedUntil"))
        .allSatisfy(id -> assertThat(property(id)).isInstanceOf(NumberProperty.class));

    var notANumber = variables("perPage", "abc");
    notANumber.put("query", Map.of("field", "email", "operator", "=", "value", "a@b.c"));
    assertThat(evaluate("SearchContacts_body", notANumber).get("pagination"))
        .isEqualTo(json("{\"per_page\": \"abc\"}"));
  }

  @Test
  void addContactNoteSendsTheAuthorOnlyWhenSet() {
    assertThat(evaluate("createNote_body", variables("noteText", "Onboarded")))
        .isEqualTo(json("{\"body\": \"Onboarded\"}"));
    var withAuthor = variables("noteText", "Onboarded");
    withAuthor.put("adminId", 991267459);
    assertThat(evaluate("createNote_body", withAuthor))
        .isEqualTo(json("{\"body\": \"Onboarded\", \"admin_id\": \"991267459\"}"));
  }

  @Test
  void sendMessageSendsTheSubjectAndStyleOnlyForEmails() {
    var email =
        variables(
            "messageType",
            "email",
            "adminId",
            "991267459",
            "recipientId",
            "6762f0ad1bb69f9f2193bb62",
            "subject",
            "Welcome",
            "emailTemplate",
            "plain",
            "messageText",
            "Hello");

    assertThat(evaluate("createMessage_body", email))
        .isEqualTo(
            json(
                "{\"message_type\": \"email\", \"from\": {\"type\": \"admin\", \"id\": \"991267459\"},"
                    + " \"to\": {\"type\": \"user\", \"id\": \"6762f0ad1bb69f9f2193bb62\"},"
                    + " \"subject\": \"Welcome\", \"template\": \"plain\", \"body\": \"Hello\"}"));

    // For an in-app message the subject and style fields are hidden and not mapped, so the body
    // must not read process variables of those names.
    var inApp = new HashMap<>(email);
    inApp.put("messageType", "in_app");
    // The role is always "user": Intercom finds the recipient by ID. A recipientType process
    // variable is not read. The sender ID is sent as a string, also from a number variable.
    inApp.put("recipientType", "lead");
    inApp.put("adminId", 991267459);
    assertThat(evaluate("createMessage_body", inApp))
        .isEqualTo(
            json(
                "{\"message_type\": \"in_app\", \"from\": {\"type\": \"admin\", \"id\": \"991267459\"},"
                    + " \"to\": {\"type\": \"user\", \"id\": \"6762f0ad1bb69f9f2193bb62\"},"
                    + " \"body\": \"Hello\"}"));
  }

  @Test
  void replyToConversationRepliesAsAnAdmin() {
    var variables = variables("replyType", "note", "replyText", "Refund approved");
    variables.put("adminId", 991267459);

    assertThat(evaluate("replyConversation_body", variables))
        .isEqualTo(
            json(
                "{\"message_type\": \"note\", \"type\": \"admin\", \"admin_id\": \"991267459\","
                    + " \"body\": \"Refund approved\"}"));
  }

  @Test
  void manageConversationSendsOnlyTheFieldsOfTheChosenAction() {
    // Every field is set, as process variables of hidden fields would be: each action must read
    // only its own. assigneeType is no field any more and must never be read: type is always
    // admin, as Intercom tells admin from team by the assignee ID.
    var all =
        variables(
            "adminId",
            "991267459",
            "assigneeType",
            "team",
            "assigneeId",
            "814860",
            "snoozedUntil",
            1767225600,
            "messageText",
            "Over to billing");

    all.put("action", "assignment");
    assertThat(evaluate("manageConversation_body", all))
        .isEqualTo(
            json(
                "{\"message_type\": \"assignment\", \"type\": \"admin\", \"admin_id\":"
                    + " \"991267459\", \"assignee_id\": \"814860\", \"body\": \"Over to"
                    + " billing\"}"));
    all.put("action", "close");
    assertThat(evaluate("manageConversation_body", all))
        .isEqualTo(
            json(
                "{\"message_type\": \"close\", \"type\": \"admin\", \"admin_id\": \"991267459\","
                    + " \"body\": \"Over to billing\"}"));
    all.put("action", "snoozed");
    assertThat(evaluate("manageConversation_body", all))
        .isEqualTo(
            json(
                "{\"message_type\": \"snoozed\", \"admin_id\": \"991267459\","
                    + " \"snoozed_until\": 1767225600}"));
    all.put("action", "open");
    assertThat(evaluate("manageConversation_body", all))
        .isEqualTo(json("{\"message_type\": \"open\", \"admin_id\": \"991267459\"}"));
  }

  @Test
  void createTicketSendsTheContactsAndAttributes() {
    var variables = variables("ticketTypeId", "1234");
    variables.put("contacts", List.of(Map.of("email", "ada@example.com")));
    variables.put("ticketAttributes", Map.of("_default_title_", "Refund"));

    assertThat(evaluate("createTicket_body", variables))
        .isEqualTo(
            json(
                "{\"ticket_type_id\": \"1234\", \"contacts\": [{\"email\": \"ada@example.com\"}],"
                    + " \"ticket_attributes\": {\"_default_title_\": \"Refund\"}}"));
  }

  @Test
  void updateTicketSendsTheAdminAsANumber() {
    var variables = variables("ticketStateId", "7493", "adminId", "991267459");

    assertThat(evaluate("updateTicket_body", variables))
        .isEqualTo(json("{\"ticket_state_id\": \"7493\", \"admin_id\": 991267459}"));

    // Intercom rejects a string admin_id here, so it stays a number. A value that is not a number
    // is sent as it is, so Intercom rejects it instead of it being dropped.
    assertThat(evaluate("updateTicket_body", variables("adminId", "abc")))
        .isEqualTo(json("{\"admin_id\": \"abc\"}"));
  }

  @Test
  void placeholdersOfFeelFieldsHaveNoEqualsSign() {
    // Modeler adds the "=" of a FEEL-required field itself, so a placeholder with one asks for
    // "==".
    assertThat(template.properties())
        .filteredOn(p -> p.getFeel() == FeelMode.required && p.getPlaceholder() != null)
        .hasSize(7)
        .allSatisfy(p -> assertThat(p.getPlaceholder()).as(p.getId()).doesNotStartWith("="));
  }

  @Test
  void placeholdersOfFeelFieldsAreValidFeel() {
    assertThat(template.properties())
        .filteredOn(p -> p.getFeel() == FeelMode.required && p.getPlaceholder() != null)
        .allSatisfy(p ->
            assertThat(FEEL.parseExpression(p.getPlaceholder()).isSuccess())
                .as(p.getId())
                .isTrue());
  }

  @Test
  void noVisibleFieldIsOptional() {
    // An optional field left empty creates no input mapping, so a hidden body or path would read a
    // process variable of the same name. A non-optional field maps its input to null.
    assertThat(template.properties())
        .filteredOn(p -> "parameters".equals(p.getGroup()))
        .filteredOn(p -> !(p instanceof HiddenProperty))
        .isNotEmpty()
        .allSatisfy(p -> {
          assertThat(p.getOptional()).as(p.getId()).isNotEqualTo(Boolean.TRUE);
          assertThat(p.getTooltip()).as(p.getId()).isNotBlank();
          assertThat(p.getValue() == null || p instanceof DropdownProperty)
              .as("only dropdowns have a default: " + p.getId())
              .isTrue();
        });
  }

  @Test
  void hiddenInputsComeAfterTheFieldsTheyRead() {
    // Zeebe applies input mappings in order: a mapping placed before its inputs would read nulls.
    List<Property> properties = template.properties();
    List<String> ids = properties.stream().map(Property::getId).toList();

    List<Property> derived =
        properties.stream()
            .filter(HiddenProperty.class::isInstance)
            .filter(p ->
                new ZeebeInput("body").equals(p.getBinding())
                    || new ZeebeInput("operationPath").equals(p.getBinding())
                    || new ZeebeInput("queryParameters").equals(p.getBinding()))
            .toList();
    assertThat(derived).hasSize(GenerateElementTemplate.OPERATION_IDS.size() * 3 - 2);
    for (Property hidden : derived) {
      String operation = ((Equals) hidden.getCondition()).equals().toString();
      List<Property> fields =
          properties.stream()
              .filter(p -> !(p instanceof HiddenProperty))
              .filter(p -> p.getId() != null && p.getId().startsWith(operation + "_"))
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
    }
    assertThat(ids.indexOf("baseUrl")).isLessThan(ids.indexOf("url"));
    assertThat(derived)
        .allSatisfy(p -> {
          assertThat(ids.indexOf(p.getId())).isLessThan(ids.indexOf("url"));
          assertThat(ids.indexOf(p.getId())).isLessThan(ids.indexOf("relativeUrl"));
        });
  }

  @Test
  void pathParametersAreRequiredWithoutExampleValues() {
    assertThat(template.properties())
        .filteredOn(p -> p.getId() != null && p.getId().contains("_path_"))
        .hasSize(7)
        .allSatisfy(p -> {
          assertThat(p.getValue()).as(p.getId()).isNull();
          assertThat(p.getPlaceholder()).as(p.getId()).isNotBlank();
          assertThat(p.getConstraints().notEmpty()).as(p.getId()).isTrue();
        });
  }

  @Test
  void everyConditionNamesAPropertyOfTheTemplate() {
    // A condition names a property ID, not an input name: one that names an input never matches,
    // and Modeler never shows the field.
    List<String> ids = template.properties().stream().map(Property::getId).toList();

    assertThat(template.properties())
        .filteredOn(p -> p.getCondition() != null)
        .isNotEmpty()
        .allSatisfy(p ->
            assertThat(conditionProperties(p.getCondition()))
                .as(p.getId())
                .allSatisfy(name -> assertThat(ids).contains(name)));
  }

  @Test
  void pathParametersAreJoinedAsStringsSoANumberIdKeepsTheUrl() {
    // Seen live: "/conversations/" + conversation_id with a number gave a null URL.
    List<Property> paths =
        template.properties().stream()
            .filter(p -> new ZeebeInput("operationPath").equals(p.getBinding()))
            .filter(p -> ((String) p.getValue()).contains("+"))
            .toList();
    assertThat(paths)
        .hasSize(7)
        .allSatisfy(p -> assertThat((String) p.getValue()).contains("+string("));
    assertThat(evaluate("retrieveConversation_$path", variables()).isNull()).isTrue();
    var numberId = variables();
    numberId.put("conversation_id", new java.math.BigDecimal("215477537430573"));
    assertThat(evaluate("retrieveConversation_$path", numberId).asText())
        .isEqualTo("/conversations/215477537430573");
    assertThat(evaluate("createNote_$path", variables("contact_id", "abc")).asText())
        .isEqualTo("/contacts/abc/notes");
  }

  @Test
  void snoozeExampleGivesUnixSecondsOneDayAhead() {
    var result =
        FEEL.evaluateExpression(GenerateElementTemplate.SNOOZE_EXAMPLE.substring(1), Map.of());
    assertThat(result.isSuccess()).as(String.valueOf(result.failure())).isTrue();
    long seconds = ((Number) result.result()).longValue();
    long tomorrow = System.currentTimeMillis() / 1000 + 86400;
    assertThat(seconds).isBetween(tomorrow - 60, tomorrow + 60);
    assertThat(property("manageConversation_snoozedUntil").getTooltip())
        .contains("floor((now() + duration(&quot;P1D&quot;)");
  }

  @Test
  void ticketAttributesExampleKeepsTheTitleForANumericOrderId() {
    // In FEEL a string plus a number is null, and a null title in Update ticket clears the
    // existing one, so the copied example must work with a numeric order ID.
    var result =
        FEEL.evaluateExpression(
            GenerateElementTemplate.TICKET_ATTRIBUTES_EXAMPLE,
            Map.of("orderId", 42, "reason", "Damaged"));

    assertThat(result.isSuccess()).as(String.valueOf(result.failure())).isTrue();
    assertThat(result.result())
        .isEqualTo(
            Map.of("_default_title_", "Refund for order 42", "_default_description_", "Damaged"));
    assertThat(template.properties())
        .filteredOn(p -> p.getId() != null && p.getId().endsWith("_ticketAttributes"))
        .hasSize(2)
        .allSatisfy(p ->
            assertThat(p.getPlaceholder())
                .isEqualTo(GenerateElementTemplate.TICKET_ATTRIBUTES_EXAMPLE));
  }

  @Test
  void retriesDefaultToZero() {
    assertThat(property("retryCount").getValue()).isEqualTo("0");
  }

  /** Evaluates the hidden FEEL value of the property and returns the result as JSON. */
  private static JsonNode evaluate(String id, Map<String, Object> variables) {
    String expression = ((String) property(id).getValue()).substring(1); // drop "="
    var result = FEEL.evaluateExpression(expression, variables);
    assertThat(result.isSuccess()).as(id + ": " + result.failure()).isTrue();
    try {
      return MAPPER.readTree(MAPPER.writeValueAsString(result.result()));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * The inputs of every field as the task maps them: null unless set. The hidden bodies read
   * several operations' input names, so all of them are mapped.
   */
  private static Map<String, Object> variables(Object... entries) {
    Map<String, Object> variables = new HashMap<>();
    template.properties().stream()
        .filter(p -> !(p instanceof HiddenProperty))
        .filter(p -> "parameters".equals(p.getGroup()))
        .forEach(p -> variables.put(((ZeebeInput) p.getBinding()).name(), null));
    if (entries.length % 2 != 0) {
      throw new IllegalArgumentException("Expected name and value pairs, got " + entries.length);
    }
    for (int i = 0; i + 1 < entries.length; i += 2) {
      variables.put((String) entries[i], entries[i + 1]);
    }
    return variables;
  }

  private static JsonNode json(String json) {
    try {
      return MAPPER.readTree(json);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static List<String> conditionProperties(PropertyCondition condition) {
    return switch (condition) {
      case AllMatch all ->
          all.allMatch().stream().flatMap(c -> conditionProperties(c).stream()).toList();
      case Equals equals -> List.of(equals.property());
      case OneOf oneOf -> List.of(oneOf.property());
      case IsEmpty isEmpty -> List.of(isEmpty.property());
      case IsActive isActive -> List.of(isActive.property());
    };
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
