/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.intercom;

import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import io.camunda.connector.generator.api.GeneratorConfiguration;
import io.camunda.connector.generator.api.GeneratorConfiguration.ConnectorMode;
import io.camunda.connector.generator.api.RestTemplateGenerator;
import io.camunda.connector.generator.dsl.ConfigurationProperty;
import io.camunda.connector.generator.dsl.ConfigurationTemplate;
import io.camunda.connector.generator.dsl.DropdownProperty;
import io.camunda.connector.generator.dsl.DropdownProperty.DropdownChoice;
import io.camunda.connector.generator.dsl.ElementTemplate;
import io.camunda.connector.generator.dsl.ElementTemplateBuilder;
import io.camunda.connector.generator.dsl.ElementTemplateCategory;
import io.camunda.connector.generator.dsl.ElementTemplateIcon;
import io.camunda.connector.generator.dsl.Engines;
import io.camunda.connector.generator.dsl.HiddenProperty;
import io.camunda.connector.generator.dsl.LeafStep;
import io.camunda.connector.generator.dsl.NumberProperty;
import io.camunda.connector.generator.dsl.Preset;
import io.camunda.connector.generator.dsl.Property;
import io.camunda.connector.generator.dsl.PropertyBinding.ConfigurationTemplateProperty;
import io.camunda.connector.generator.dsl.PropertyBinding.ZeebeInput;
import io.camunda.connector.generator.dsl.PropertyCondition;
import io.camunda.connector.generator.dsl.PropertyCondition.AllMatch;
import io.camunda.connector.generator.dsl.PropertyCondition.Equals;
import io.camunda.connector.generator.dsl.PropertyCondition.IsEmpty;
import io.camunda.connector.generator.dsl.PropertyCondition.OneOf;
import io.camunda.connector.generator.dsl.PropertyConstraints;
import io.camunda.connector.generator.dsl.PropertyGroup;
import io.camunda.connector.generator.dsl.Step;
import io.camunda.connector.generator.dsl.StringProperty;
import io.camunda.connector.generator.dsl.TextProperty;
import io.camunda.connector.generator.java.annotation.FeelMode;
import io.camunda.connector.generator.java.json.ElementTemplateModule;
import io.camunda.connector.generator.openapi.OpenApiGenerationSource;
import io.camunda.connector.generator.openapi.OpenApiOutboundTemplateGenerator;
import io.camunda.connector.generator.openapi.OpenApiOverlay;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Generates the Intercom element template from Intercom's published OpenAPI spec.
 *
 * <p>The connector is template-only: it runs as {@code io.camunda:http-json:1} and has no runtime
 * code. The template is built in three steps:
 *
 * <ol>
 *   <li>{@code intercom-openapi.json} is a pinned, trimmed copy of the operations below from
 *       Intercom's spec for API version {@value #INTERCOM_VERSION} (see {@link
 *       RefreshOpenApiSpec}). {@code intercom-openapi-overlay.json} applies Camunda's spec changes
 *       as an OpenAPI Overlay: no Intercom-Version header field.
 *   <li>The OpenAPI generator (congen's {@code openapi-outbound}) turns the curated operations into
 *       an element template.
 *   <li>{@link #curate(ElementTemplate)} fixes what the raw output gets wrong for Intercom.
 * </ol>
 *
 * <p>Run manually after changing the spec, the overlay or this class, and commit the regenerated
 * {@code element-templates/intercom-connector.json}: {@code mvn -pl connectors/intercom
 * test-compile exec:java -Dexec.mainClass=io.camunda.connector.intercom.GenerateElementTemplate
 * -Dexec.classpathScope=test}
 */
public class GenerateElementTemplate {

  static final String CREATE_CONTACT = "CreateContact";
  static final String SEARCH_CONTACTS = "SearchContacts";
  static final String UPDATE_CONTACT = "UpdateContact";
  static final String ADD_CONTACT_NOTE = "createNote";
  static final String SEND_MESSAGE = "createMessage";
  static final String GET_CONVERSATION = "retrieveConversation";
  static final String SEARCH_CONVERSATIONS = "searchConversations";
  static final String REPLY_TO_CONVERSATION = "replyConversation";
  static final String MANAGE_CONVERSATION = "manageConversation";
  static final String CREATE_TICKET = "createTicket";
  static final String GET_TICKET = "getTicket";
  static final String UPDATE_TICKET = "updateTicket";

  /**
   * The curated operations, in the order the operation dropdown lists them. Up to 20 is a ceiling,
   * not a target: an operation is listed only if processes use it.
   */
  static final List<Operation> OPERATIONS =
      List.of(
          new Operation(
              CREATE_CONTACT,
              "Create contact",
              "Register a new customer or lead in Intercom",
              List.of("create contact", "new customer", "lead", "user", "register")),
          new Operation(
              SEARCH_CONTACTS,
              "Search contacts",
              "Find Intercom contacts by ID, email, external ID or another attribute",
              List.of("search contacts", "find contact", "lookup", "email", "external ID")),
          new Operation(
              UPDATE_CONTACT,
              "Update contact",
              "Set the attributes of an Intercom contact, for example the onboarding status",
              List.of("update contact", "custom attributes", "sync", "onboarding")),
          new Operation(
              ADD_CONTACT_NOTE,
              "Add contact note",
              "Record a process outcome as a note on an Intercom contact",
              List.of("note", "contact note", "record outcome", "log")),
          new Operation(
              SEND_MESSAGE,
              "Send message",
              "Send an in-app message or an email to an Intercom contact",
              List.of("message", "email", "in-app", "notify customer", "outbound")),
          new Operation(
              GET_CONVERSATION,
              "Get conversation",
              "Read an Intercom conversation with its parts, for example for routing or AI triage",
              List.of("get conversation", "read conversation", "triage", "AI agent", "support")),
          new Operation(
              SEARCH_CONVERSATIONS,
              "Search conversations",
              "Find Intercom conversations by contact, state or another attribute",
              List.of("search conversations", "find conversation", "open conversations")),
          new Operation(
              REPLY_TO_CONVERSATION,
              "Reply to conversation",
              "Answer the customer in an Intercom conversation, or add an internal note",
              List.of("reply", "answer", "respond", "internal note", "support")),
          new Operation(
              MANAGE_CONVERSATION,
              "Manage conversation",
              "Assign an Intercom conversation to an admin or team, or close, snooze or reopen it",
              List.of("assign", "close", "snooze", "reopen", "route", "conversation state")),
          new Operation(
              CREATE_TICKET,
              "Create ticket",
              "Open an Intercom ticket for a tracked case or back-office work",
              List.of("create ticket", "case", "back-office", "support ticket")),
          new Operation(
              GET_TICKET,
              "Get ticket",
              "Read an Intercom ticket, for example to branch on its state",
              List.of("get ticket", "ticket state", "read ticket")),
          new Operation(
              UPDATE_TICKET,
              "Update ticket",
              "Set the state, assignee or attributes of an Intercom ticket",
              List.of("update ticket", "ticket state", "assign ticket", "resolve")));

  static final Set<String> OPERATION_IDS =
      OPERATIONS.stream().map(Operation::id).collect(Collectors.toCollection(LinkedHashSet::new));

  static final String TEMPLATE_ID = "io.camunda.connectors.Intercom.v1";
  static final long TEMPLATE_VERSION = 1L;

  static final String CREDENTIAL_ID = "io.camunda.connectors:intercom-authentication:1";
  static final String CREDENTIAL_CHOOSER_ID = "serviceAuthenticationConfiguration";

  /**
   * The REST connector's credential input, which takes precedence over all other authentication.
   */
  static final String REST_CREDENTIAL_INPUT = "authenticationConfiguration";

  /**
   * The Intercom API version every request is pinned to: the version of the spec the template is
   * generated from. Without the header, Intercom uses the version set on the app, so the request
   * and response formats could differ from the template's.
   */
  static final String INTERCOM_VERSION = "2.18";

  /**
   * Sent on every call. Intercom answers HTTP 406 to a request without {@code Accept:
   * application/json}.
   */
  static final String HEADERS =
      "={Accept: \"application/json\", \"Intercom-Version\": \"" + INTERCOM_VERSION + "\"}";

  /** The API host of each Intercom region, in the order the region dropdowns list them. */
  static final Map<String, String> REGIONS = regions();

  private static final String OPERATION_PROPERTY_ID = "operationId";
  private static final String DOCUMENTATION_URL =
      "https://docs.camunda.io/docs/8.11/components/connectors/out-of-the-box-connectors/intercom/";
  private static final String API_REFERENCE_URL =
      "https://developers.intercom.com/docs/references/rest-api/api.intercom.io";

  private static final PropertyCondition NO_CREDENTIAL = new IsEmpty(CREDENTIAL_CHOOSER_ID, true);
  private static final PropertyCondition CREDENTIAL_CHOSEN =
      new IsEmpty(CREDENTIAL_CHOOSER_ID, false);

  private static final String TOKEN_TOOLTIP =
      "The access token of an Intercom app, from the app's <b>Authentication</b> page in the <a"
          + " href='https://developers.intercom.com/docs/build-an-integration/learn-more/authentication'"
          + " target='_blank'>Developer Hub</a>. The app needs the permissions of the operations"
          + " you use, such as reading and writing users, conversations and tickets.";

  private static final String REGION_TOOLTIP =
      "Where your Intercom workspace is hosted. Use Europe or Australia only if the workspace is"
          + " hosted there: its address is then app.eu.intercom.com or app.au.intercom.com.";

  private static final String ADMIN_ID_PLACEHOLDER = "991267459";

  /** The Ticket attributes placeholder, checked by GenerateElementTemplateTest. */
  static final String TICKET_ATTRIBUTES_EXAMPLE =
      "{\"_default_title_\": \"Refund for order \" + string(orderId),"
          + " \"_default_description_\": reason}";

  /** FEEL for one day from now as Unix seconds, shown in the Snooze until tooltip. */
  static final String SNOOZE_EXAMPLE =
      "=floor((now() + duration(\"P1D\") - date and time(\"1970-01-01T00:00:00Z\"))"
          + " / duration(\"PT1S\"))";

  private static final String SNOOZE_EXAMPLE_HTML = SNOOZE_EXAMPLE.replace("\"", "&quot;");
  private static final String CONTACT_ID_PLACEHOLDER = "6762f0ad1bb69f9f2193bb62";

  private static final String CUSTOM_ATTRIBUTES_TOOLTIP =
      "Optional custom attributes as a FEEL context, keyed by attribute name. Create the"
          + " attributes in Intercom first: Intercom rejects attributes it does not know.";

  /** Labels, tooltips and placeholders for the path parameters, keyed by property ID suffix. */
  private static final Map<String, Parameter> PATH_PARAMETERS =
      Map.of(
          "path_contact_id",
          new Parameter(
              "Contact ID",
              "Intercom ID of the contact: the <code>id</code> that <b>Create contact</b> and"
                  + " <b>Search contacts</b> return. Not your external ID.",
              CONTACT_ID_PLACEHOLDER),
          "path_conversation_id",
          new Parameter(
              "Conversation ID",
              "ID of the conversation: the <code>id</code> that <b>Search conversations</b>"
                  + " returns.",
              "215467493583812"),
          "path_ticket_id",
          new Parameter(
              "Ticket ID",
              "ID of the ticket: the <code>id</code> that <b>Create ticket</b> returns. Not the"
                  + " ticket number shown in the Intercom inbox.",
              "42"));

  public static void main(String[] args) throws Exception {
    Path outputPath = templateOutputPath();
    Files.createDirectories(outputPath.getParent());
    ObjectMapper mapper = new ObjectMapper().registerModule(new ElementTemplateModule());
    Files.writeString(outputPath, prettyPrinter(mapper).writeValueAsString(generate()));
    System.out.println("Wrote " + outputPath);
  }

  static ObjectWriter prettyPrinter(ObjectMapper mapper) {
    DefaultIndenter lfIndenter = new DefaultIndenter().withLinefeed("\n");
    return mapper
        .writer()
        .with(
            new DefaultPrettyPrinter()
                .withArrayIndenter(lfIndenter)
                .withObjectIndenter(lfIndenter));
  }

  /**
   * Resolves paths via this class's compiled location, not the working directory: {@code mvn
   * exec:java} runs from wherever {@code mvn} was invoked.
   */
  static Path moduleRoot() throws URISyntaxException {
    return Path.of(
            GenerateElementTemplate.class
                .getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .toURI())
        // .../target/test-classes -> .../target -> module root
        .getParent()
        .getParent();
  }

  static Path templateOutputPath() throws URISyntaxException {
    return moduleRoot().resolve("element-templates").resolve("intercom-connector.json");
  }

  static Path specPath() throws URISyntaxException {
    return moduleRoot().resolve("src/test/resources/intercom-openapi.json");
  }

  static Path overlayPath() throws URISyntaxException {
    return moduleRoot().resolve("src/test/resources/intercom-openapi-overlay.json");
  }

  static ElementTemplate generate() throws IOException, URISyntaxException {
    var source = generationSource();
    var generator = new OpenApiOutboundTemplateGenerator(false);

    List<String> unsupported =
        generator.operations(source).stream()
            .filter(op -> !op.supported())
            .map(RestTemplateGenerator.Operation::id)
            .toList();
    if (!unsupported.isEmpty()) {
      throw new IllegalStateException(
          "The OpenAPI generator no longer supports the curated operations " + unsupported);
    }

    var configuration =
        new GeneratorConfiguration(
            ConnectorMode.NORMAL,
            TEMPLATE_ID,
            "Intercom Outbound Connector",
            TEMPLATE_VERSION,
            null,
            Map.of());
    return curate(generator.generate(source, configuration).getFirst());
  }

  /**
   * The pinned spec with the curated operations, in the OpenAPI generator's CLI form: the spec
   * content first, then the operation IDs. External references are never resolved.
   */
  static OpenApiGenerationSource generationSource() throws IOException, URISyntaxException {
    List<String> parameters = new ArrayList<>();
    parameters.add(new ObjectMapper().writeValueAsString(patchedSpec()));
    parameters.addAll(OPERATION_IDS);
    parameters.add("--no-resolve-refs");
    return new OpenApiGenerationSource(parameters);
  }

  /** The pinned spec with the overlay applied. */
  static JsonNode patchedSpec() throws IOException, URISyntaxException {
    ObjectMapper mapper = new ObjectMapper();
    JsonNode spec = mapper.readTree(Files.readString(specPath()));
    JsonNode overlay = mapper.readTree(Files.readString(overlayPath()));
    return OpenApiOverlay.apply(spec, overlay);
  }

  /**
   * Turns the OpenAPI generator's output into the shipped template. Each change fixes something the
   * raw output gets wrong for Intercom and that an OpenAPI Overlay cannot fix:
   *
   * <ul>
   *   <li>Operation names: the raw dropdown shows {@code POST /contacts}.
   *   <li>Region: the raw output has a server dropdown with the spec's server descriptions. The
   *       credential holds the region's host as its base URL, and the task sends only the operation
   *       path as {@code relativeUrl}. Without a credential, the task asks for the region below the
   *       inline token and sends the full {@code url}.
   *   <li>Authentication: a reusable Intercom credential, with the access token entered on the task
   *       as the fallback. The REST connector's own credential input is mapped to null.
   *   <li>Headers: every call sends {@code Accept: application/json}, which Intercom requires, and
   *       the pinned {@code Intercom-Version}.
   *   <li>Parameters: the raw path parameters use spec examples as values. They get labels,
   *       placeholders and help text. The query parameters are dropped, except the message format
   *       of Get conversation, which becomes a dropdown.
   *   <li>Request bodies: most raw bodies are an empty {@code =}, and Create ticket's only asks for
   *       {@code skip_notifications}. Each operation gets named fields, FEEL contexts for search
   *       queries and attributes, and a hidden body that leaves out the fields that are empty.
   *   <li>Retries default to 0: creating contacts and tickets, sending messages, replying and
   *       adding notes are not idempotent.
   * </ul>
   */
  static ElementTemplate curate(ElementTemplate raw) {
    List<Property> generated = new ArrayList<>();
    List<Property> authentication = new ArrayList<>();
    Property region = null;
    for (Property property : raw.properties()) {
      if ("authentication".equals(property.getGroup())) {
        authentication.add(property);
        continue;
      }
      if ("baseUrl".equals(property.getId())) {
        region = region(property);
        continue;
      }
      Property curated = curateProperty(property);
      if (curated != null) {
        generated.add(curated);
      }
    }
    if (region == null) {
      throw new IllegalStateException("The OpenAPI generator no longer emits baseUrl");
    }

    return ElementTemplateBuilder.from(raw)
        .removeProperties(p -> true)
        .removePropertyGroups(g -> true)
        .removeConfigurationTemplates(ct -> true)
        .configurationTemplates(List.of(credentialType()))
        .propertyGroups(
            List.of(
                PropertyGroup.builder().id("operation").label("Operation").build(),
                PropertyGroup.builder().id("authentication").label("Authentication").build(),
                PropertyGroup.builder().id("parameters").label("Parameters").build(),
                PropertyGroup.builder().id("url").label("URL").build(),
                PropertyGroup.builder().id("output").label("Output mapping").build(),
                PropertyGroup.builder().id("error").label("Error handling").build(),
                PropertyGroup.builder().id("retries").label("Retries").build()))
        .properties(authenticationProperties(authentication, region))
        // Zeebe applies input mappings in order. The hidden bodies and query parameters read the
        // fields, and the URL reads the base URL and the path, so those come first within their
        // groups.
        .properties(generated)
        .properties(inputProperties())
        .properties(derivedInputs())
        .properties(credentialUrlProperties())
        .name("Intercom Outbound Connector")
        .description("Manage Intercom contacts, conversations, messages and tickets")
        .keywords(
            new String[] {
              "Intercom",
              "customer support",
              "conversation",
              "ticket",
              "contact",
              "message",
              "helpdesk"
            })
        .category(ElementTemplateCategory.CONNECTORS)
        .documentationRef(DOCUMENTATION_URL)
        .engines(new Engines("^8.11"))
        .icon(
            ElementTemplateIcon.from(
                "intercom-icon.svg", GenerateElementTemplate.class.getClassLoader()))
        .steps(steps())
        .presets(presets())
        .reorderPropertiesByGroup(
            List.of(
                "operation", "authentication", "parameters", "url", "output", "error", "retries"))
        .build();
  }

  /** Returns the curated property, or null to drop it. */
  private static Property curateProperty(Property property) {
    String id = property.getId();
    if (OPERATION_PROPERTY_ID.equals(id)) {
      return ((DropdownProperty) property)
          .toBuilder()
              .choices(
                  OPERATIONS.stream().map(op -> new DropdownChoice(op.name(), op.id())).toList())
              .label("Operation")
              .value(OPERATIONS.getFirst().id())
              .build();
    }
    if ("url".equals(id)) {
      return property.toBuilder().condition(NO_CREDENTIAL).build();
    }
    if ("retryCount".equals(id)) {
      return property.toBuilder()
          .value("0")
          .description(null)
          .tooltip(
              "Number of retries. Defaults to 0: a retried request to create a contact or ticket,"
                  + " send a message, reply or add a note would do it twice.")
          .build();
    }
    if ("requestBody".equals(property.getGroup())) {
      // Replaced by the named fields and hidden bodies below.
      return null;
    }
    if (id == null || !id.contains("_")) {
      return property;
    }
    String operation = operationOf(property);
    if (id.startsWith(operation + "_query_") || id.equals(operation + "_$queryParameters")) {
      // Replaced by derivedInputs(), after the fields they read.
      return null;
    }
    if (id.equals(operation + "_$headers")) {
      return property.toBuilder().value(HEADERS).build();
    }
    if (id.startsWith(operation + "_path_")) {
      String suffix = id.substring(operation.length() + 1);
      Parameter parameter = PATH_PARAMETERS.get(suffix);
      if (parameter == null) {
        throw new IllegalStateException("No label for the generated parameter " + id);
      }
      return property.toBuilder()
          .label(parameter.label())
          .tooltip(parameter.tooltip())
          .description(null)
          .value(null)
          .placeholder(parameter.placeholder())
          .constraints(required())
          .build();
    }
    if (id.equals(operation + "_$path")) {
      return property.toBuilder().value(stringPathParameters((String) property.getValue())).build();
    }
    if (id.equals(operation + "_$method")) {
      return property;
    }
    throw new IllegalStateException("Unexpected generated property " + id);
  }

  /**
   * Wraps each path parameter of the generated path in {@code string()}. The generator joins the
   * path with {@code +}, and in FEEL a string plus a number is null: a process that holds an ID as
   * a number, such as an all-digit conversation ID, would lose the whole URL. Seen live: a
   * conversation ID from a number variable gave a null URL.
   */
  static String stringPathParameters(String path) {
    String result = path;
    for (String key : PATH_PARAMETERS.keySet()) {
      String name = key.substring("path_".length());
      result = result.replaceAll("\\+" + name + "(?=\\+|$)", "+string(" + name + ")");
    }
    if (result.matches(".*\\+(?!string\\(|\")[a-z_]+.*")) {
      throw new IllegalStateException("Path parameter without string(): " + result);
    }
    return result;
  }

  private static String operationOf(Property property) {
    if (property.getCondition() instanceof Equals equals
        && OPERATION_PROPERTY_ID.equals(equals.property())) {
      return String.valueOf(equals.equals());
    }
    throw new IllegalStateException(
        "Property " + property.getId() + " is not conditioned on a single operation");
  }

  /**
   * The region for the inline token, below it in the Authentication group: a credential holds its
   * own region. The raw dropdown lists the spec's servers, which must be the hosts in {@link
   * #REGIONS}.
   */
  private static Property region(Property raw) {
    List<String> hosts =
        ((DropdownProperty) raw).getChoices().stream().map(DropdownChoice::value).toList();
    if (!hosts.equals(List.copyOf(REGIONS.values()))) {
      throw new IllegalStateException("The spec's servers changed: " + hosts);
    }
    return regionDropdown()
        .id("baseUrl")
        .group("authentication")
        .binding(new ZeebeInput("baseUrl"))
        .condition(NO_CREDENTIAL)
        .build();
  }

  private static DropdownProperty.DropdownPropertyBuilder regionDropdown() {
    var builder = DropdownProperty.builder();
    builder
        .choices(
            REGIONS.entrySet().stream()
                .map(region -> new DropdownChoice(region.getKey(), region.getValue()))
                .toList())
        .label("Region")
        .tooltip(REGION_TOOLTIP)
        .value(REGIONS.values().iterator().next());
    return builder;
  }

  /**
   * The reusable credential chooser, then the inline token and the region as a fallback. The
   * generator's inline properties (the bearer type as hidden constants, and the token itself) and
   * the region are hidden once a credential is chosen: the credential holds both.
   */
  private static List<Property> authenticationProperties(
      List<Property> generated, Property region) {
    List<Property> result = new ArrayList<>();
    result.add(
        ConfigurationProperty.builder()
            .configurationTemplate(CREDENTIAL_ID)
            .id(CREDENTIAL_CHOOSER_ID)
            .label("Authentication credential")
            .tooltip(
                "Choose a reusable Intercom credential, which holds the region and the access"
                    + " token, or enter both below.")
            // Not optional: an empty optional chooser creates no input mapping, so a process
            // variable named serviceAuthenticationConfiguration would replace the inline token.
            // A non-optional chooser always maps its input, to null when no credential is chosen.
            .optional(false)
            .group("authentication")
            .binding(new ZeebeInput(CREDENTIAL_CHOOSER_ID))
            .build());

    for (Property property : generated) {
      if (property.getCondition() != null) {
        throw new IllegalStateException(
            "Unexpected conditional authentication property "
                + property.getId()
                + ": the spec should offer bearer authentication only");
      }
      var builder = property.toBuilder().condition(NO_CREDENTIAL);
      if ("authentication.token".equals(property.getId())) {
        builder.label("Access token").tooltip(TOKEN_TOOLTIP).value(null).secret(true);
      }
      result.add(builder.build());
    }
    result.add(region);
    // The REST connector's own credential input wins over the Intercom credential and the inline
    // token. Map it to null, so a process variable of that name cannot send another credential.
    result.add(
        HiddenProperty.builder()
            .id(REST_CREDENTIAL_INPUT)
            .group("authentication")
            .value("=null")
            .binding(new ZeebeInput(REST_CREDENTIAL_INPUT))
            .build());
    return result;
  }

  /**
   * One credential type for Intercom only, so the chooser offers only Intercom credentials. It
   * fixes bearer authentication with a hidden constant and saves into {@code
   * ServiceAuthenticationConfiguration}, like the other single-service http-json connectors. The
   * region dropdown saves the region's API host as the base URL, so nobody types a host.
   */
  static ConfigurationTemplate credentialType() {
    return new ConfigurationTemplate(
        CREDENTIAL_ID,
        "CREDENTIAL",
        1L,
        "Intercom Authentication",
        List.of(
            HiddenProperty.builder()
                .id("authentication.type")
                .group("authentication")
                .value("bearer")
                .binding(new ConfigurationTemplateProperty("authentication.type"))
                .build(),
            regionDropdown()
                .id("baseUrl")
                .group("authentication")
                .binding(new ConfigurationTemplateProperty("baseUrl"))
                .build(),
            StringProperty.builder()
                .id("authentication.token")
                .label("Access token")
                .tooltip(TOKEN_TOOLTIP)
                .group("authentication")
                .binding(new ConfigurationTemplateProperty("authentication.token"))
                .constraints(required())
                .secret(true)
                // Credential values are literals or secret references, never FEEL.
                .feel(FeelMode.disabled)
                .build()));
  }

  /**
   * The URL once a credential is chosen. The credential holds the region's host, so the task sends
   * only the operation path as {@code relativeUrl}, and the REST connector joins the two. {@code
   * url} is mapped to null: the REST connector prefers it over the credential, so a process
   * variable named {@code url} would otherwise replace the host.
   */
  private static List<Property> credentialUrlProperties() {
    return List.of(
        HiddenProperty.builder()
            .id("relativeUrl")
            .group("url")
            .value("=operationPath")
            .binding(new ZeebeInput("relativeUrl"))
            .condition(CREDENTIAL_CHOSEN)
            .build(),
        HiddenProperty.builder()
            .id("urlFromCredential")
            .group("url")
            .value("=null")
            .binding(new ZeebeInput("url"))
            .condition(CREDENTIAL_CHOSEN)
            .build());
  }

  /**
   * The fields of the request bodies and query parameters. None is optional in the template's
   * sense: an optional field left empty creates no input mapping, so the body would read a process
   * variable of the same name. A non-optional field always maps its input, to null when it is
   * empty. Fields that only some choices of a dropdown show are read only for those choices, for
   * the same reason.
   */
  private static List<Property> inputProperties() {
    List<Property> properties = new ArrayList<>();

    properties.add(
        dropdown(
                CREATE_CONTACT,
                "role",
                "Role",
                "A user is a customer with an account and needs an email or an external ID. A lead"
                    + " is a prospect and needs neither. If a user with the same email or external"
                    + " ID exists, Intercom answers HTTP 409 and the error message holds that"
                    + " contact's ID.",
                List.of(new DropdownChoice("User", "user"), new DropdownChoice("Lead", "lead")))
            .build());
    properties.addAll(contactFields(CREATE_CONTACT));

    properties.add(
        searchQuery(
            SEARCH_CONTACTS,
            "{field: \"email\", operator: \"=\", value: customerEmail}",
            "/contacts/searchcontacts",
            // Seen live: = on email, external_id and id found a new contact at once, and every
            // other search found it only minutes later.
            " Intercom's search index can lag by a few minutes, so a contact created or changed"
                + " just before may be missing. Exact matches (<code>=</code>) on"
                + " <code>email</code>, <code>external_id</code> or <code>id</code> find it at"
                + " once. To read one contact, search by <code>id</code> or"
                + " <code>external_id</code>."));
    properties.addAll(pagination(SEARCH_CONTACTS));
    // Seen live: Intercom HTML-escapes names and emails in responses by default, and a value sent
    // back escaped is stored as text (&amp;). escape_identity=false, documented on Search
    // contacts, returns them as stored. Both are useful, so the builder picks; the default keeps
    // data that can be sent back unchanged.
    properties.add(
        dropdown(
                SEARCH_CONTACTS,
                "escapeIdentity",
                "Names and emails",
                "<b>As stored</b> returns names and emails exactly as saved, so they can be sent"
                    + " back to Intercom or to another system unchanged. <b>HTML-escaped</b> is"
                    + " Intercom's default: it returns <code>&amp;</code> as <code>&amp;amp;</code>,"
                    + " ready to put into an HTML message body. Do not send an escaped value back:"
                    + " Intercom stores it as text.",
                List.of(
                    new DropdownChoice("As stored", "false"),
                    new DropdownChoice("HTML-escaped", "true")))
            .build());

    properties.addAll(contactFields(UPDATE_CONTACT));

    properties.add(
        text(ADD_CONTACT_NOTE, "noteText", "Note", "Text of the note. Some HTML is accepted.")
            .constraints(required())
            .build());
    properties.add(
        field(
                ADD_CONTACT_NOTE,
                "adminId",
                "Author admin ID",
                // Seen live: without it, the note's author is the token's admin (GET /me).
                "Optional ID of the admin shown as the note's author. Defaults to the admin the"
                    + " access token belongs to.")
            .placeholder(ADMIN_ID_PLACEHOLDER)
            .build());

    properties.add(
        dropdown(
                SEND_MESSAGE,
                "messageType",
                "Message type",
                "An in-app message shows in the Intercom Messenger. An email is sent to the"
                    + " contact's email address.",
                List.of(
                    new DropdownChoice("In-app", "in_app"), new DropdownChoice("Email", "email")))
            .build());
    properties.add(adminId(SEND_MESSAGE, "Sender admin ID", "ID of the admin who sends it."));
    properties.add(
        field(
                SEND_MESSAGE,
                "recipientId",
                "Recipient contact ID",
                "Intercom ID of the contact to send the message to, a user or a lead.")
            .placeholder(CONTACT_ID_PLACEHOLDER)
            .constraints(required())
            .build());
    PropertyCondition email =
        new AllMatch(
            new Equals(OPERATION_PROPERTY_ID, SEND_MESSAGE),
            new Equals(SEND_MESSAGE + "_messageType", "email"));
    properties.add(
        field(SEND_MESSAGE, "subject", "Subject", "Subject of the email.")
            .condition(email)
            .constraints(required())
            .build());
    properties.add(
        dropdown(
                SEND_MESSAGE,
                "emailTemplate",
                "Email style",
                "Plain sends a plain email. Personal shows the sender's name and avatar.",
                List.of(
                    new DropdownChoice("Plain", "plain"),
                    new DropdownChoice("Personal", "personal")))
            .condition(email)
            .build());
    properties.add(
        text(SEND_MESSAGE, "messageText", "Message", "The message, as HTML or plain text.")
            .constraints(required())
            .build());

    properties.add(
        dropdown(
                GET_CONVERSATION,
                "displayAs",
                "Message format",
                // The spec: without page, the response holds the 500 most recent conversation
                // parts. The template sends no page, so older parts are not returned.
                "Plain text returns the messages without HTML, for example to pass them to an AI"
                    + " agent. Links are kept as <code>label (url)</code>. The response holds the"
                    + " 500 most recent conversation parts; older ones are left out.",
                List.of(
                    new DropdownChoice("HTML", "html"),
                    new DropdownChoice("Plain text", "plaintext")))
            .build());

    properties.add(
        searchQuery(
            SEARCH_CONVERSATIONS,
            "{operator: \"AND\", value: [\n"
                + "  {field: \"contact_ids\", operator: \"=\", value: contactId},\n"
                + "  {field: \"state\", operator: \"=\", value: \"open\"}\n"
                + "]}",
            "/conversations/searchconversations",
            ""));
    properties.addAll(pagination(SEARCH_CONVERSATIONS));

    properties.add(
        dropdown(
                REPLY_TO_CONVERSATION,
                "replyType",
                "Reply type",
                "A reply is sent to the customer. An internal note is visible to admins only.",
                List.of(
                    new DropdownChoice("Reply to customer", "comment"),
                    new DropdownChoice("Internal note", "note")))
            .build());
    properties.add(
        adminId(REPLY_TO_CONVERSATION, "Admin ID", "ID of the admin who writes the reply."));
    properties.add(
        text(REPLY_TO_CONVERSATION, "replyText", "Reply", "The reply, as HTML or plain text.")
            .constraints(required())
            .build());

    properties.add(
        dropdown(
                MANAGE_CONVERSATION,
                "action",
                "Action",
                "Assign the conversation, close it, snooze it until a given time, or open it"
                    + " again.",
                List.of(
                    new DropdownChoice("Assign", "assignment"),
                    new DropdownChoice("Close", "close"),
                    new DropdownChoice("Snooze", "snoozed"),
                    new DropdownChoice("Open", "open")))
            .build());
    properties.add(
        adminId(MANAGE_CONVERSATION, "Admin ID", "ID of the admin who performs the action."));
    PropertyCondition assign =
        new AllMatch(
            new Equals(OPERATION_PROPERTY_ID, MANAGE_CONVERSATION),
            new Equals(MANAGE_CONVERSATION + "_action", "assignment"));
    properties.add(
        field(
                MANAGE_CONVERSATION,
                "assigneeId",
                "Assignee ID",
                // Seen live: Intercom tells admin from team by the ID, whatever the type: a team
                // ID sent with type admin assigned the team. Assigning a team set the admin
                // assignee to 0, assigning an admin kept the team, and 0 cleared both.
                "ID of an admin or a team: Intercom tells which from the ID. Assigning a team"
                    + " removes the assigned admin; assigning an admin keeps the team. Use 0 to"
                    + " unassign both.")
            .placeholder("814860")
            .condition(assign)
            .constraints(required())
            .build());
    properties.add(
        number(
                MANAGE_CONVERSATION,
                "snoozedUntil",
                "Snooze until",
                // Seen live: a FEEL date-time is sent as a date string, and Intercom answers 422
                // "snoozed_until must be a valid epoch time". The example is checked by
                // GenerateElementTemplateTest.
                "When the conversation opens again, as a Unix timestamp in seconds, for example"
                    + " 1767225600. For one day from now, use <code>"
                    + SNOOZE_EXAMPLE_HTML
                    + "</code>.")
            .condition(
                new AllMatch(
                    new Equals(OPERATION_PROPERTY_ID, MANAGE_CONVERSATION),
                    new Equals(MANAGE_CONVERSATION + "_action", "snoozed")))
            .constraints(required())
            .build());
    properties.add(
        text(
                MANAGE_CONVERSATION,
                "messageText",
                "Message",
                "Optional message to leave in the conversation, as HTML or plain text.")
            .condition(
                new AllMatch(
                    new Equals(OPERATION_PROPERTY_ID, MANAGE_CONVERSATION),
                    new OneOf(MANAGE_CONVERSATION + "_action", List.of("assignment", "close"))))
            .build());

    properties.add(
        field(
                CREATE_TICKET,
                "ticketTypeId",
                "Ticket type ID",
                "ID of the ticket type. List the ticket types and their IDs with Intercom's <code>GET"
                    + " /ticket_types</code>.")
            .placeholder("1234")
            .constraints(required())
            .build());
    properties.add(
        feelField(
                CREATE_TICKET,
                "contacts",
                "Contacts",
                "The contact the ticket is about, as a FEEL list with one item: <code>{id:"
                    + " ...}</code>, <code>{external_id: ...}</code> or <code>{email: ...}</code>."
                    + " An email that Intercom does not know creates a contact. Required for"
                    + " Customer and Back-office tickets. Leave empty for Tracker tickets.")
            .placeholder("[{email: customerEmail}]")
            .build());
    properties.add(ticketAttributes(CREATE_TICKET));

    properties.add(
        field(
                UPDATE_TICKET,
                "ticketStateId",
                "Ticket state ID",
                // Seen live: setting the current state again answers 400 "Cannot transition ticket
                // to the same state".
                "Optional ID of the new ticket state. The ticket type lists its states. Setting the"
                    + " state the ticket already has fails.")
            .placeholder("7493")
            .build());
    properties.add(ticketAttributes(UPDATE_TICKET));
    properties.add(
        field(
                UPDATE_TICKET,
                "assigneeId",
                "Assignee ID",
                // Seen live: a team ID assigned the team and cleared the admin, with no type field;
                // assigning the admin then kept the team.
                "Optional ID of an admin or a team: Intercom tells which from the ID. Assigning a"
                    + " team removes the assigned admin; assigning an admin keeps the team. Use 0 to"
                    + " unassign both.")
            .placeholder("814860")
            .build());
    properties.add(
        field(
                UPDATE_TICKET,
                "adminId",
                "Admin ID",
                "Optional ID of the admin who makes the change. Intercom runs workflows and"
                    + " attributes the change to this admin.")
            .placeholder(ADMIN_ID_PLACEHOLDER)
            .build());
    return properties;
  }

  /**
   * The request bodies and query parameters, which read the fields above. Empty fields are left out
   * of the body instead of being sent as null. Only the top level is filtered: inside custom and
   * ticket attributes, null is how a value is cleared.
   */
  private static List<Property> derivedInputs() {
    List<Property> properties = new ArrayList<>();
    for (Operation operation : OPERATIONS) {
      properties.add(
          HiddenProperty.builder()
              .id(operation.id() + "_$queryParameters")
              .group("parameters")
              .value(
                  GET_CONVERSATION.equals(operation.id())
                      ? "=if displayAs = \"plaintext\" then {display_as: \"plaintext\"} else {}"
                      : SEARCH_CONTACTS.equals(operation.id())
                          ? "={escape_identity: escapeIdentity}"
                          : "={}")
              .binding(new ZeebeInput("queryParameters"))
              .condition(new Equals(OPERATION_PROPERTY_ID, operation.id()))
              .build());
    }
    String contact =
        "email: email, external_id: externalId, name: name, phone: phone,"
            + " custom_attributes: customAttributes";
    // Intercom ignores an external ID for a lead without an error and assigns its own, so the field
    // is hidden for leads. It is then not mapped, so the body must not read a process variable.
    String createContact =
        "role: role, email: email,"
            + " external_id: if role = \"user\" then externalId else null,"
            + " name: name, phone: phone, custom_attributes: customAttributes";
    String pagination =
        "pagination: if perPage = null and startingAfter = null then null else"
            + " context(get entries({per_page: perPage, starting_after: startingAfter})"
            + "[value != null])";
    properties.add(body(CREATE_CONTACT, withoutNulls(createContact)));
    properties.add(body(SEARCH_CONTACTS, withoutNulls("query: query, " + pagination)));
    properties.add(body(UPDATE_CONTACT, withoutNulls(contact)));
    properties.add(
        body(ADD_CONTACT_NOTE, withoutNulls("body: noteText, admin_id: " + asString("adminId"))));
    properties.add(
        body(
            SEND_MESSAGE,
            withoutNulls(
                "message_type: messageType,"
                    // Seen live: Intercom accepts the sender ID as a string, so a non-number
                    // reaches
                    // it instead of being dropped. It finds the recipient by ID alone, whatever the
                    // role: a lead addressed as "user" got the message. The spec requires to.type.
                    + " from: {type: \"admin\", id: "
                    + asString("adminId")
                    + "}, to: {type: \"user\", id: recipientId},"
                    + " subject: if messageType = \"email\" then subject else null,"
                    + " template: if messageType = \"email\" then emailTemplate else null,"
                    + " body: messageText")));
    properties.add(body(SEARCH_CONVERSATIONS, withoutNulls("query: query, " + pagination)));
    properties.add(
        body(
            REPLY_TO_CONVERSATION,
            "={message_type: replyType, type: \"admin\", admin_id: "
                + asString("adminId")
                + ", body: replyText}"));
    properties.add(
        body(
            MANAGE_CONVERSATION,
            withoutNulls(
                "message_type: action,"
                    // The spec requires type for an assignment and a close. Intercom ignores it
                    // for an assignment (seen live), so the template always sends admin.
                    + " type: if action = \"assignment\" or action = \"close\" then \"admin\""
                    + " else null,"
                    + " admin_id: "
                    + asString("adminId")
                    + ", assignee_id: if action = \"assignment\" then "
                    + asString("assigneeId")
                    + " else null,"
                    + " snoozed_until: if action = \"snoozed\" then snoozedUntil else null,"
                    + " body: if action = \"assignment\" or action = \"close\" then messageText"
                    + " else null")));
    properties.add(
        body(
            CREATE_TICKET,
            withoutNulls(
                "ticket_type_id: "
                    + asString("ticketTypeId")
                    + ", contacts: contacts, ticket_attributes: ticketAttributes")));
    properties.add(
        body(
            UPDATE_TICKET,
            withoutNulls(
                "ticket_state_id: "
                    + asString("ticketStateId")
                    + ", ticket_attributes: ticketAttributes, assignee_id: "
                    + asString("assigneeId")
                    + ", admin_id: "
                    + asNumber("adminId"))));
    return properties;
  }

  /**
   * A FEEL expression for an ID or count field as a string: the field holds a string when typed and
   * may hold a number when it reads a process variable.
   */
  static String asString(String field) {
    return "(if " + field + " = null then null else string(" + field + "))";
  }

  /** A FEEL expression for a field as a number, for the fields that the spec types as integers. */
  static String asNumber(String field) {
    // A value that is not a number is sent as it is, so Intercom rejects it instead of the field
    // being dropped without an error. Seen live on Update ticket: admin_id "abc" was dropped, and
    // sent as it is Intercom answers 400 "Invalid admin_id provided. Id must be an integer."
    String number = "number(string(" + field + "))";
    return "(if "
        + field
        + " = null then null else if "
        + number
        + " = null then "
        + field
        + " else "
        + number
        + ")";
  }

  private static String withoutNulls(String entries) {
    return "=context(get entries({" + entries + "})[value != null])";
  }

  private static Property body(String operation, String value) {
    return HiddenProperty.builder()
        .id(operation + "_body")
        .group("parameters")
        .value(value)
        .binding(new ZeebeInput("body"))
        .condition(new Equals(OPERATION_PROPERTY_ID, operation))
        .build();
  }

  private static List<Property> contactFields(String operation) {
    String keepNote =
        UPDATE_CONTACT.equals(operation) ? " Leave empty to keep the current value." : "";
    // Seen live: Create and Update contact return names and emails HTML-escaped, and the spec
    // documents no way to turn that off for them.
    String escapedNote =
        " The response returns it HTML-escaped (<code>&amp;</code> as <code>&amp;amp;</code>):"
            + " do not send that value back, as Intercom stores it as text.";
    // Intercom rejects a user with neither: either_email_or_user_id_present validation failed.
    String userNote =
        CREATE_CONTACT.equals(operation) ? " A user needs an email or an external ID." : "";
    // Seen live on Update contact: another user's email is accepted, and a lead's external ID is
    // ignored without an error. The task does not know the role, so the field cannot be hidden.
    String emailNote =
        UPDATE_CONTACT.equals(operation)
            ? " Intercom does not check that the email is unique: another user may already have"
                + " it."
            : "";
    String leadNote =
        UPDATE_CONTACT.equals(operation)
            ? " Users only: Intercom ignores it for a lead, without an error."
            : "";
    return List.of(
        field(
                operation,
                "email",
                "Email",
                "Email address of the contact." + userNote + emailNote + keepNote + escapedNote)
            .placeholder("ada@example.com")
            .build(),
        field(
                operation,
                "externalId",
                "External ID",
                "Your own unique ID for the contact, for example the customer ID in your CRM."
                    + userNote
                    + leadNote
                    + keepNote)
            .condition(
                CREATE_CONTACT.equals(operation)
                    // Leads cannot have one: Intercom ignores it and assigns its own.
                    ? new AllMatch(
                        new Equals(OPERATION_PROPERTY_ID, CREATE_CONTACT),
                        new Equals(CREATE_CONTACT + "_role", "user"))
                    : new Equals(OPERATION_PROPERTY_ID, operation))
            .build(),
        field(operation, "name", "Name", "Full name of the contact." + keepNote + escapedNote)
            .build(),
        field(operation, "phone", "Phone", "Phone number of the contact." + keepNote).build(),
        feelField(operation, "customAttributes", "Custom attributes", CUSTOM_ATTRIBUTES_TOOLTIP)
            .placeholder("{onboarding_status: \"completed\", plan: plan}")
            .build());
  }

  private static Property searchQuery(
      String operation, String placeholder, String reference, String note) {
    return feelField(
            operation,
            "query",
            "Query",
            "The search query as a FEEL context: a filter with <code>field</code>,"
                + " <code>operator</code> and <code>value</code>, or <code>operator:"
                + " \"AND\"</code> or <code>\"OR\"</code> with a list of filters as"
                + " <code>value</code>. See the <a href='"
                + API_REFERENCE_URL
                + reference
                + "' target='_blank'>API reference</a> for the fields and operators."
                + note)
        .placeholder(placeholder)
        .constraints(required())
        .build();
  }

  private static List<Property> pagination(String operation) {
    return List.of(
        number(
                operation,
                "perPage",
                "Results per page",
                "Optional number of results per page, up to 150. Defaults to 50.")
            .build(),
        field(
                operation,
                "startingAfter",
                "Start cursor",
                "Leave empty for the first page. For the next page, use"
                    + " <code>pages.next.starting_after</code> of the previous response.")
            .build());
  }

  private static Property adminId(String operation, String label, String tooltip) {
    return field(
            operation,
            "adminId",
            label,
            tooltip + " Find admin IDs in Intercom's <code>GET /admins</code>.")
        .placeholder(ADMIN_ID_PLACEHOLDER)
        .constraints(required())
        .build();
  }

  private static Property ticketAttributes(String operation) {
    return feelField(
            operation,
            "ticketAttributes",
            "Ticket attributes",
            // Seen live: a list attribute took both the option's label and its ID, and an unknown
            // value returned 200 with the attribute left empty.
            "Optional ticket attributes as a FEEL context, keyed by attribute name. Set the title"
                + " and description as <code>_default_title_</code> and"
                + " <code>_default_description_</code>. A list attribute takes the label or the ID"
                + " of an option. Intercom ignores a value that matches neither, without an"
                + " error.")
        .placeholder(
            // string(): in FEEL a string plus a number is null, and a null title in Update
            // ticket clears the existing one.
            TICKET_ATTRIBUTES_EXAMPLE)
        .build();
  }

  private static DropdownProperty.DropdownPropertyBuilder dropdown(
      String operation, String name, String label, String tooltip, List<DropdownChoice> choices) {
    var builder = DropdownProperty.builder();
    builder
        .choices(choices)
        .id(operation + "_" + name)
        .label(label)
        .tooltip(tooltip)
        .value(choices.getFirst().value())
        .group("parameters")
        .binding(new ZeebeInput(name))
        .condition(new Equals(OPERATION_PROPERTY_ID, operation));
    return builder;
  }

  /** A multi-line text field, for messages and notes. */
  private static TextProperty.TextPropertyBuilder text(
      String operation, String name, String label, String tooltip) {
    var builder = TextProperty.builder();
    builder
        .id(operation + "_" + name)
        .label(label)
        .tooltip(tooltip)
        .group("parameters")
        .binding(new ZeebeInput(name))
        .feel(FeelMode.optional)
        .optional(false)
        .condition(new Equals(OPERATION_PROPERTY_ID, operation));
    return builder;
  }

  /** A multi-line FEEL field, for nested contexts and lists such as search queries. */
  private static TextProperty.TextPropertyBuilder feelField(
      String operation, String name, String label, String tooltip) {
    var builder = TextProperty.builder();
    builder
        .id(operation + "_" + name)
        .label(label)
        .tooltip(tooltip)
        .group("parameters")
        .binding(new ZeebeInput(name))
        .feel(FeelMode.required)
        .optional(false)
        .condition(new Equals(OPERATION_PROPERTY_ID, operation));
    return builder;
  }

  /**
   * A number field. Modeler accepts only a number, or a FEEL expression with the FEEL toggle, and
   * maps it as a FEEL number. The body sends the value as it is: a FEEL expression that gives a
   * non-number reaches Intercom, which rejects it, instead of being dropped.
   */
  private static NumberProperty.NumberPropertyBuilder number(
      String operation, String name, String label, String tooltip) {
    var builder = NumberProperty.builder();
    builder
        .id(operation + "_" + name)
        .label(label)
        .tooltip(tooltip)
        .group("parameters")
        .binding(new ZeebeInput(name))
        .feel(FeelMode.optional)
        .optional(false)
        .condition(new Equals(OPERATION_PROPERTY_ID, operation));
    return builder;
  }

  private static StringProperty.StringPropertyBuilder field(
      String operation, String name, String label, String tooltip) {
    var builder = StringProperty.builder();
    builder
        .id(operation + "_" + name)
        .label(label)
        .tooltip(tooltip)
        .group("parameters")
        .binding(new ZeebeInput(name))
        .feel(FeelMode.optional)
        .optional(false)
        .condition(new Equals(OPERATION_PROPERTY_ID, operation));
    return builder;
  }

  private static PropertyConstraints required() {
    return PropertyConstraints.builder().notEmpty(true).build();
  }

  private static Map<String, String> regions() {
    Map<String, String> regions = new LinkedHashMap<>();
    regions.put("US", "https://api.intercom.io");
    regions.put("Europe", "https://api.eu.intercom.io");
    regions.put("Australia", "https://api.au.intercom.io");
    return regions;
  }

  private static List<Step> steps() {
    return OPERATIONS.stream()
        .<Step>map(op -> new LeafStep(op.name(), op.description(), op.keywords(), op.id()))
        .toList();
  }

  private static List<Preset> presets() {
    return OPERATIONS.stream()
        .map(op -> new Preset(op.id(), Map.of(OPERATION_PROPERTY_ID, op.id())))
        .toList();
  }

  /**
   * A curated operation.
   *
   * @param id the spec's operationId
   * @param name the dropdown and step name
   * @param description the step description
   * @param keywords step search keywords
   */
  record Operation(String id, String name, String description, List<String> keywords) {}

  /**
   * Curation of a generated path parameter.
   *
   * @param label the field label
   * @param tooltip the tooltip
   * @param placeholder the placeholder
   */
  record Parameter(String label, String tooltip, String placeholder) {}
}
