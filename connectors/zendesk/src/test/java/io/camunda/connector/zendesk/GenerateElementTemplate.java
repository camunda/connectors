/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.zendesk;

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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Generates the Zendesk Support element template from Zendesk's published OpenAPI spec.
 *
 * <p>The connector is template-only: it runs as {@code io.camunda:http-json:1} and has no runtime
 * code. The template is built in three steps:
 *
 * <ol>
 *   <li>{@code zendesk-openapi.json} is a pinned, trimmed copy of the operations below from
 *       Zendesk's spec for the Support API (see {@link RefreshOpenApiSpec}). {@code
 *       zendesk-openapi-overlay.json} applies Camunda's spec changes as an OpenAPI Overlay.
 *   <li>The OpenAPI generator (congen's {@code openapi-outbound}) turns the curated operations into
 *       an element template.
 *   <li>{@link #curate(ElementTemplate)} fixes what the raw output gets wrong for Zendesk.
 * </ol>
 *
 * <p>Run manually after changing the spec, the overlay or this class, and commit the regenerated
 * {@code element-templates/zendesk-connector.json}: {@code mvn -pl connectors/zendesk test-compile
 * exec:java -Dexec.mainClass=io.camunda.connector.zendesk.GenerateElementTemplate
 * -Dexec.classpathScope=test}
 */
public class GenerateElementTemplate {

  static final String CREATE_TICKET = "create-ticket";
  static final String GET_TICKET = "get-ticket";
  static final String UPDATE_TICKET = "update-ticket";
  static final String LIST_TICKET_COMMENTS = "list-ticket-comments";
  static final String SEARCH = "search";
  static final String CREATE_OR_UPDATE_USER = "create-or-update-user";
  static final String SEARCH_USERS = "search-users";
  static final String CREATE_OR_UPDATE_ORGANIZATION = "create-or-update-organization";

  /**
   * The curated operations, in the order the operation dropdown lists them. Up to 20 is a ceiling,
   * not a target: an operation is listed only if processes use it.
   */
  static final List<Operation> OPERATIONS =
      List.of(
          new Operation(
              CREATE_TICKET,
              "CreateTicket",
              "Create ticket",
              "Open a support ticket in Zendesk",
              List.of("create ticket", "open ticket", "support case", "complaint", "escalation")),
          new Operation(
              GET_TICKET,
              "ShowTicket",
              "Get ticket",
              "Read a Zendesk ticket, for example to branch on its status",
              List.of("get ticket", "read ticket", "ticket status", "show ticket")),
          new Operation(
              UPDATE_TICKET,
              "UpdateTicket",
              "Update ticket",
              "Change a Zendesk ticket, or add a public reply or an internal note",
              List.of(
                  "update ticket",
                  "reply",
                  "internal note",
                  "add comment",
                  "assign ticket",
                  "solve ticket")),
          new Operation(
              LIST_TICKET_COMMENTS,
              "ListTicketComments",
              "List ticket comments",
              "Read the conversation of a Zendesk ticket",
              List.of("list comments", "ticket comments", "conversation", "replies")),
          new Operation(
              SEARCH,
              "ListSearchResults",
              "Search",
              "Find Zendesk tickets, users or organizations with a search query",
              List.of("search", "find ticket", "find organization", "query")),
          new Operation(
              CREATE_OR_UPDATE_USER,
              "CreateOrUpdateUser",
              "Create or update user",
              "Sync a customer to a Zendesk user",
              List.of("create user", "update user", "upsert user", "sync customer", "end user")),
          new Operation(
              SEARCH_USERS,
              "SearchUsers",
              "Search users",
              "Find a Zendesk user by email address, name or external ID",
              List.of("search users", "find user", "find customer", "user ID", "lookup")),
          new Operation(
              CREATE_OR_UPDATE_ORGANIZATION,
              "CreateOrUpdateOrganization",
              "Create or update organization",
              "Sync a customer account to a Zendesk organization",
              List.of(
                  "create organization",
                  "update organization",
                  "upsert organization",
                  "sync account",
                  "company")));

  static final Set<String> OPERATION_IDS =
      OPERATIONS.stream().map(Operation::id).collect(Collectors.toCollection(LinkedHashSet::new));

  /** The operation IDs in Zendesk's own spec. The overlay replaces them. */
  static final Set<String> SPEC_OPERATION_IDS =
      OPERATIONS.stream()
          .map(Operation::specId)
          .collect(Collectors.toCollection(LinkedHashSet::new));

  /** The operations for which a repeated request may create a second ticket or comment. */
  static final List<String> NOT_IDEMPOTENT = List.of(CREATE_TICKET, UPDATE_TICKET);

  /** The operations that send a request body. */
  static final List<String> WITH_BODY =
      List.of(CREATE_TICKET, UPDATE_TICKET, CREATE_OR_UPDATE_USER, CREATE_OR_UPDATE_ORGANIZATION);

  static final String TEMPLATE_ID = "io.camunda.connectors.Zendesk.v1";
  static final long TEMPLATE_VERSION = 1L;

  static final String CREDENTIAL_ID = "io.camunda.connectors:zendesk-authentication:1";
  static final String CREDENTIAL_CHOOSER_ID = "serviceAuthenticationConfiguration";

  /**
   * The REST connector's credential input, which takes precedence over all other authentication.
   */
  static final String REST_CREDENTIAL_INPUT = "authenticationConfiguration";

  static final String OAUTH = "oauth-client-credentials-flow";
  static final String BASIC = "basic";

  /** The scopes that the spec names for the operations. Only Search needs {@code read}. */
  static final String DEFAULT_SCOPES =
      "tickets:read tickets:write users:read users:write organizations:read organizations:write"
          + " read";

  private static final String OPERATION_PROPERTY_ID = "operationId";
  private static final String AUTHENTICATION_TYPE_ID = "zendeskAuthentication";
  private static final String CREDENTIAL_TYPE_ID = "authenticationType";
  private static final String REQUESTER_TYPE_PROPERTY_ID = CREATE_TICKET + "_requesterType";
  private static final String COMMENT_TYPE_PROPERTY_ID = UPDATE_TICKET + "_commentType";
  private static final String SAFE_UPDATE_PROPERTY_ID = UPDATE_TICKET + "_safeUpdate";
  private static final String SEARCH_BY_PROPERTY_ID = SEARCH_USERS + "_searchBy";

  private static final String DOCUMENTATION_URL =
      "https://docs.camunda.io/docs/8.11/components/connectors/out-of-the-box-connectors/zendesk/";

  private static final PropertyCondition NO_CREDENTIAL = new IsEmpty(CREDENTIAL_CHOOSER_ID, true);
  private static final PropertyCondition CREDENTIAL_CHOSEN =
      new IsEmpty(CREDENTIAL_CHOOSER_ID, false);

  /** One DNS label: anything else in the subdomain could send the credentials to another host. */
  private static final String SUBDOMAIN_PATTERN = "[A-Za-z0-9][A-Za-z0-9-]*";

  /**
   * A whole {@code camunda.secrets.<name>} reference, the only secret syntax the runtime resolves
   * in a credential. On a task, the expression {@code =camunda.secrets.<name>} gives this text
   * while the input mappings are applied: the engine replaces it only when it activates the job.
   */
  private static final String SECRET_REFERENCE_PATTERN = "camunda\\.secrets\\.[A-Za-z0-9_-]+";

  /** A whole connector secret reference, which the runtime resolves in the inputs of a task. */
  private static final String CONNECTOR_SECRET_PATTERN =
      "[{][{]\\s*secrets[.][A-Za-z0-9_-]+\\s*[}][}]";

  private static final String SUBDOMAIN_TOOLTIP =
      "The first part of your Zendesk URL: <code>acme</code> for"
          + " <code>https://acme.zendesk.com</code>.";

  private static final String AUTHENTICATION_TYPE_TOOLTIP =
      "Zendesk recommends OAuth. API tokens are deprecated, and Zendesk plans to remove them as an"
          + " authentication method on April 30, 2027.";

  private static final String CLIENT_ID_TOOLTIP =
      "The <b>Identifier</b> of an OAuth client with the client kind <b>Confidential</b>. Create it"
          + " in Zendesk Admin Center under <b>Apps and integrations</b> > <b>APIs</b> > <b>OAuth"
          + " clients</b>. Requests act as the user the client belongs to, and fail once that user"
          + " is deleted or loses permissions.";

  private static final String CLIENT_SECRET_TOOLTIP =
      "The <b>Secret</b> of the OAuth client. Zendesk shows it in full only once.";

  private static final String SCOPES_TOOLTIP =
      "Space-separated scopes of the access token. The default covers every operation. <b>Search</b>"
          + " needs <code>read</code>, which gives read access to all of Zendesk: remove it if you"
          + " do not use that operation. If the OAuth client has allowed scopes, only use those.";

  private static final String EMAIL_TOOLTIP =
      "Email address of the Zendesk user that the requests act as, without the <code>/token</code>"
          + " suffix.";

  private static final String API_TOKEN_TOOLTIP =
      "An API token from Zendesk Admin Center, under <b>Apps and integrations</b> > <b>APIs</b> >"
          + " <b>API tokens</b>. Zendesk plans to remove API tokens on April 30, 2027.";

  private static final String ID_PLACEHOLDER = "35436";

  private static final String ADDITIONAL_FIELDS_NOTE =
      " They override the fields above. Use <code>null</code> as the value to clear a field.";

  private static final String KEEP_NOTE = " Leave empty to keep the current one.";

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
    return moduleRoot().resolve("element-templates").resolve("zendesk-connector.json");
  }

  static Path specPath() throws URISyntaxException {
    return moduleRoot().resolve("src/test/resources/zendesk-openapi.json");
  }

  static Path overlayPath() throws URISyntaxException {
    return moduleRoot().resolve("src/test/resources/zendesk-openapi-overlay.json");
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
            "Zendesk Support Outbound Connector",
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
   * raw output gets wrong for Zendesk and that an OpenAPI Overlay cannot fix:
   *
   * <ul>
   *   <li>Operation names: the raw dropdown shows {@code POST /api/v2/tickets}.
   *   <li>Base URL: the raw server URL is a template with a subdomain, which the generator copies
   *       literally. The credential holds the subdomain, and the task sends only the operation path
   *       as {@code relativeUrl}. Without a credential, the task asks for the subdomain.
   *   <li>Authentication: a reusable Zendesk credential, with the same fields on the task as the
   *       fallback. The REST connector's own credential input is mapped to null.
   *   <li>Parameters: the raw path and query parameters are prefilled with the spec's examples, and
   *       empty ones are sent. They become fields with labels and help text, and empty ones are
   *       left out.
   *   <li>Request bodies: the ticket alone has around 60 properties, many of them read-only. Each
   *       operation gets a short list of named fields, a field for all others, and a hidden body
   *       that wraps them and leaves out the fields that are empty.
   *   <li>Retries default to 0 for the operations that are not idempotent.
   * </ul>
   */
  static ElementTemplate curate(ElementTemplate raw) {
    List<Property> generated = new ArrayList<>();
    for (Property property : raw.properties()) {
      if ("retryCount".equals(property.getId())) {
        generated.addAll(retries(property));
        continue;
      }
      Property curated = curateProperty(property);
      if (curated != null) {
        generated.add(curated);
      }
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
                PropertyGroup.builder().id("timeout").label("Timeout").build(),
                PropertyGroup.builder().id("output").label("Output mapping").build(),
                PropertyGroup.builder().id("error").label("Error handling").build(),
                PropertyGroup.builder().id("retries").label("Retries").build()))
        .properties(authenticationProperties())
        // Zeebe applies input mappings in order, so the derived properties come after the fields
        // that they read.
        .properties(generated)
        .properties(inputProperties())
        .properties(derivedProperties())
        .properties(credentialUrlProperties())
        .properties(timeoutProperties())
        .name("Zendesk Support Outbound Connector")
        .description("Create, update and find Zendesk Support tickets, users and organizations")
        .keywords(
            new String[] {
              "Zendesk",
              "Zendesk Support",
              "ticket",
              "help desk",
              "customer service",
              "support case",
              "customer"
            })
        .category(ElementTemplateCategory.CONNECTORS)
        .documentationRef(DOCUMENTATION_URL)
        .engines(new Engines("^8.11"))
        .icon(
            ElementTemplateIcon.from(
                "zendesk-icon.svg", GenerateElementTemplate.class.getClassLoader()))
        .steps(steps())
        .presets(presets())
        .reorderPropertiesByGroup(
            List.of(
                "operation",
                "authentication",
                "parameters",
                "url",
                "timeout",
                "output",
                "error",
                "retries"))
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
    if ("authentication".equals(property.getGroup())
        // Replaced by named fields and the hidden bodies.
        || "requestBody".equals(property.getGroup())
        // Replaced by the subdomain, see authenticationProperties().
        || "baseUrl".equals(id)) {
      return null;
    }
    if ("url".equals(id)) {
      return property.toBuilder().condition(NO_CREDENTIAL).build();
    }
    if (id == null || !id.contains("_")) {
      return property;
    }
    String operation = operationOf(property);
    if (id.startsWith(operation + "_query_")
        || id.startsWith(operation + "_header_")
        // Replaced by inputs that come after the fields they read, see derivedProperties().
        || id.equals(operation + "_$path")
        || id.equals(operation + "_$headers")
        || id.equals(operation + "_$queryParameters")
        || id.equals(operation + "_path_ticket_id")) {
      return null;
    }
    if (id.equals(operation + "_$method")) {
      return property;
    }
    throw new IllegalStateException("The generated property " + id + " is not curated");
  }

  private static String operationOf(Property property) {
    if (property.getCondition() instanceof Equals equals
        && OPERATION_PROPERTY_ID.equals(equals.property())) {
      return String.valueOf(equals.equals());
    }
    throw new IllegalStateException(
        "Property " + property.getId() + " is not conditioned on a single operation");
  }

  /** Splits the generated Retries field by whether a repeated request is safe. */
  private static List<Property> retries(Property generated) {
    return List.of(
        generated.toBuilder()
            .condition(
                new OneOf(
                    OPERATION_PROPERTY_ID,
                    OPERATION_IDS.stream().filter(id -> !NOT_IDEMPOTENT.contains(id)).toList()))
            .build(),
        generated.toBuilder()
            .id("retryCountNotIdempotent")
            .value("0")
            .description(null)
            .tooltip(
                "Number of retries. Defaults to 0: a repeated request may create a second ticket or"
                    + " comment. <b>Create ticket</b> is safe to retry with an idempotency key."
                    + " Even with 0, the request is sent once more if Zendesk answers 429 or 503, and"
                    + " <b>Update ticket</b> also if the connection is lost.")
            .condition(new OneOf(OPERATION_PROPERTY_ID, NOT_IDEMPOTENT))
            .build());
  }

  /**
   * The reusable credential chooser, then the subdomain and the OAuth client or API token entered
   * on the task as a fallback, hidden once a credential is chosen.
   */
  private static List<Property> authenticationProperties() {
    return List.of(
        ConfigurationProperty.builder()
            .configurationTemplate(CREDENTIAL_ID)
            .id(CREDENTIAL_CHOOSER_ID)
            .label("Authentication credential")
            .tooltip(
                "Choose a reusable Zendesk credential, which holds the subdomain and the"
                    + " authentication, or enter both below.")
            // Not optional: an empty optional chooser creates no input mapping, so a process
            // variable named serviceAuthenticationConfiguration would replace the inline fields.
            // A non-optional chooser always maps its input, to null when no credential is chosen.
            .optional(false)
            .group("authentication")
            .binding(new ZeebeInput(CREDENTIAL_CHOOSER_ID))
            .build(),
        StringProperty.builder()
            .id("zendeskSubdomain")
            .label("Subdomain")
            .tooltip(SUBDOMAIN_TOOLTIP)
            .placeholder("acme")
            .group("authentication")
            .binding(new ZeebeInput("zendeskSubdomain"))
            .feel(FeelMode.optional)
            .constraints(
                PropertyConstraints.builder()
                    .notEmpty(true)
                    .pattern(
                        new PropertyConstraints.Pattern(
                            "^(=.*|" + SUBDOMAIN_PATTERN + "|" + CONNECTOR_SECRET_PATTERN + ")$",
                            "Enter only the subdomain, without https:// and .zendesk.com."))
                    .build())
            .condition(NO_CREDENTIAL)
            .build(),
        HiddenProperty.builder()
            .id("baseUrl")
            .group("authentication")
            .value(
                "=if matches(string(zendeskSubdomain), \"^("
                    + SUBDOMAIN_PATTERN
                    + "|"
                    + (CONNECTOR_SECRET_PATTERN + "|" + SECRET_REFERENCE_PATTERN)
                        .replace("\\", "\\\\")
                    + ")$\") then \"https://\" + string(zendeskSubdomain) + \".zendesk.com\" else "
                    + failure(
                        "Subdomain is empty or has characters other than letters, digits and -"))
            .binding(new ZeebeInput("baseUrl"))
            .condition(NO_CREDENTIAL)
            .build(),
        DropdownProperty.builder()
            .choices(authenticationTypes())
            .id(AUTHENTICATION_TYPE_ID)
            .label("Authentication")
            .tooltip(AUTHENTICATION_TYPE_TOOLTIP)
            .value(OAUTH)
            .group("authentication")
            .binding(new ZeebeInput(AUTHENTICATION_TYPE_ID))
            .condition(NO_CREDENTIAL)
            .build(),
        inlineText("zendeskEmail", "Email", EMAIL_TOOLTIP, BASIC)
            .placeholder("ada@example.com")
            .build(),
        // Zeebe evaluates all authentication.* mappings as one context at the place of the first
        // one, so the inputs that they read must come before all of them.
        HiddenProperty.builder()
            .id("authentication.type")
            .group("authentication")
            .value("=" + AUTHENTICATION_TYPE_ID)
            .binding(new ZeebeInput("authentication.type"))
            .condition(NO_CREDENTIAL)
            .build(),
        inlineHidden("authentication.oauthTokenEndpoint", "=baseUrl + \"/oauth/tokens\"", OAUTH),
        inlineText("authentication.clientId", "Client ID", CLIENT_ID_TOOLTIP, OAUTH).build(),
        inlineText("authentication.clientSecret", "Client secret", CLIENT_SECRET_TOOLTIP, OAUTH)
            .secret(true)
            .build(),
        inlineText("authentication.scopes", "Scopes", SCOPES_TOOLTIP, OAUTH)
            .value(DEFAULT_SCOPES)
            .build(),
        inlineHidden("authentication.clientAuthentication", "credentialsBody", OAUTH),
        inlineHidden("authentication.username", "=string(zendeskEmail) + \"/token\"", BASIC),
        inlineText("authentication.password", "API token", API_TOKEN_TOOLTIP, BASIC)
            .secret(true)
            .build(),
        // Without this mapping, a process variable named authentication would be read once a
        // credential is chosen.
        HiddenProperty.builder()
            .id("authenticationFromCredential")
            .group("authentication")
            .value("=null")
            .binding(new ZeebeInput("authentication"))
            .condition(CREDENTIAL_CHOSEN)
            .build(),
        // The REST connector's own credential input wins over the Zendesk credential and the inline
        // fields. Map it to null, so a process variable of that name cannot send another
        // credential.
        HiddenProperty.builder()
            .id(REST_CREDENTIAL_INPUT)
            .group("authentication")
            .value("=null")
            .binding(new ZeebeInput(REST_CREDENTIAL_INPUT))
            .build());
  }

  private static List<DropdownChoice> authenticationTypes() {
    return List.of(
        new DropdownChoice("OAuth client credentials", OAUTH),
        new DropdownChoice("API token (deprecated)", BASIC));
  }

  private static StringProperty.StringPropertyBuilder inlineText(
      String id, String label, String tooltip, String type) {
    var builder = StringProperty.builder();
    builder
        .id(id)
        .label(label)
        .tooltip(tooltip)
        .group("authentication")
        .binding(new ZeebeInput(id))
        .feel(FeelMode.optional)
        .constraints(required())
        .condition(new AllMatch(NO_CREDENTIAL, new Equals(AUTHENTICATION_TYPE_ID, type)));
    return builder;
  }

  private static Property inlineHidden(String id, String value, String type) {
    return HiddenProperty.builder()
        .id(id)
        .group("authentication")
        .value(value)
        .binding(new ZeebeInput(id))
        .condition(new AllMatch(NO_CREDENTIAL, new Equals(AUTHENTICATION_TYPE_ID, type)))
        .build();
  }

  /**
   * One credential type for Zendesk only, so the chooser offers only Zendesk credentials. It saves
   * into {@code ServiceAuthenticationConfiguration}, which replaces the {@code ${name}}
   * placeholders in the base URL, the token endpoint and the username.
   */
  static ConfigurationTemplate credentialType() {
    return new ConfigurationTemplate(
        CREDENTIAL_ID,
        "CREDENTIAL",
        1L,
        "Zendesk Authentication",
        List.of(
            StringProperty.builder()
                .id("subdomain")
                .label("Subdomain")
                .tooltip(SUBDOMAIN_TOOLTIP)
                .placeholder("acme")
                .group("authentication")
                .binding(new ConfigurationTemplateProperty("parameters.subdomain"))
                .constraints(
                    PropertyConstraints.builder()
                        .notEmpty(true)
                        .pattern(
                            new PropertyConstraints.Pattern(
                                "^(" + SUBDOMAIN_PATTERN + "|" + SECRET_REFERENCE_PATTERN + ")$",
                                "Enter only the subdomain, without https:// and .zendesk.com, or a"
                                    + " secret reference camunda.secrets.NAME."))
                        .build())
                .feel(FeelMode.disabled)
                .build(),
            HiddenProperty.builder()
                .id("baseUrl")
                .group("authentication")
                .value("https://${subdomain}.zendesk.com")
                .binding(new ConfigurationTemplateProperty("baseUrl"))
                .build(),
            DropdownProperty.builder()
                .choices(authenticationTypes())
                .id(CREDENTIAL_TYPE_ID)
                .label("Authentication")
                .tooltip(AUTHENTICATION_TYPE_TOOLTIP)
                .value(OAUTH)
                .group("authentication")
                .binding(new ConfigurationTemplateProperty("authentication.type"))
                .constraints(required())
                .build(),
            credentialHidden(
                "authentication.oauthTokenEndpoint",
                "https://${subdomain}.zendesk.com/oauth/tokens",
                OAUTH),
            credentialText("authentication.clientId", "Client ID", CLIENT_ID_TOOLTIP, OAUTH)
                .build(),
            credentialText(
                    "authentication.clientSecret", "Client secret", CLIENT_SECRET_TOOLTIP, OAUTH)
                .secret(true)
                .build(),
            credentialText("authentication.scopes", "Scopes", SCOPES_TOOLTIP, OAUTH)
                .value(DEFAULT_SCOPES)
                .build(),
            credentialHidden("authentication.clientAuthentication", "credentialsBody", OAUTH),
            credentialText("parameters.email", "Email", EMAIL_TOOLTIP, BASIC)
                .placeholder("ada@example.com")
                .build(),
            credentialHidden("authentication.username", "${email}/token", BASIC),
            credentialText("authentication.password", "API token", API_TOKEN_TOOLTIP, BASIC)
                .secret(true)
                .build()));
  }

  private static StringProperty.StringPropertyBuilder credentialText(
      String id, String label, String tooltip, String type) {
    var builder = StringProperty.builder();
    builder
        .id(id)
        .label(label)
        .tooltip(tooltip)
        .group("authentication")
        .binding(new ConfigurationTemplateProperty(id))
        .constraints(required())
        // Credential values are literals or secret references, never FEEL.
        .feel(FeelMode.disabled)
        .condition(new Equals(CREDENTIAL_TYPE_ID, type));
    return builder;
  }

  private static Property credentialHidden(String id, String value, String type) {
    return HiddenProperty.builder()
        .id(id)
        .group("authentication")
        .value(value)
        .binding(new ConfigurationTemplateProperty(id))
        .condition(new Equals(CREDENTIAL_TYPE_ID, type))
        .build();
  }

  /**
   * The URL inputs. With a credential, which holds the base URL, the task sends only the operation
   * path as {@code relativeUrl}, and {@code url} is null: the REST connector prefers it over the
   * credential, so a process variable named {@code url} would replace the Zendesk host. Without a
   * credential, it is the other way round.
   */
  private static List<Property> credentialUrlProperties() {
    return List.of(
        urlInput("relativeUrl", "relativeUrl", "=operationPath", CREDENTIAL_CHOSEN),
        urlInput("urlFromCredential", "url", "=null", CREDENTIAL_CHOSEN),
        urlInput("relativeUrlWithoutCredential", "relativeUrl", "=null", NO_CREDENTIAL));
  }

  private static Property urlInput(
      String id, String input, String value, PropertyCondition condition) {
    return HiddenProperty.builder()
        .id(id)
        .group("url")
        .value(value)
        .binding(new ZeebeInput(input))
        .condition(condition)
        .build();
  }

  /**
   * The connection and read timeouts of the REST connector, with its defaults. Zendesk's business
   * rules run while a ticket is created, which can take long.
   */
  private static List<Property> timeoutProperties() {
    return List.of(
        timeoutProperty(
            "connectionTimeoutInSeconds",
            "Connection timeout in seconds",
            "Time to establish the connection. Use 0 for an infinite timeout."),
        timeoutProperty(
            "readTimeoutInSeconds",
            "Read timeout in seconds",
            "Time to wait for the response. Increase it if complex triggers make <b>Create"
                + " ticket</b> slow: after a timeout, the ticket may exist although the task fails."
                + " Use 0 for an infinite timeout."));
  }

  private static Property timeoutProperty(String id, String label, String tooltip) {
    return NumberProperty.builder()
        .id(id)
        .label(label)
        .tooltip(tooltip)
        .value(20)
        .optional(false)
        .constraints(
            PropertyConstraints.builder()
                .notEmpty(true)
                .pattern(new PropertyConstraints.Pattern("^\\d+$", "Must be a number"))
                .build())
        .feel(FeelMode.staticFeel)
        .group("timeout")
        .binding(new ZeebeInput(id))
        .build();
  }

  /**
   * The fields that the paths, query parameters and request bodies read. None is optional in the
   * template's sense: an optional field left empty creates no input mapping, so the body would read
   * a process variable of the same name. A non-optional field always maps its input, to null when
   * it is empty.
   */
  private static List<Property> inputProperties() {
    List<Property> properties = new ArrayList<>();
    properties.addAll(createTicketFields());
    properties.add(ticketId(GET_TICKET));
    properties.addAll(updateTicketFields());
    properties.addAll(listTicketCommentsFields());
    properties.addAll(searchFields());
    properties.addAll(createOrUpdateUserFields());
    properties.addAll(searchUsersFields());
    properties.addAll(createOrUpdateOrganizationFields());
    return properties;
  }

  private static List<Property> createTicketFields() {
    List<Property> properties = new ArrayList<>();
    properties.addAll(
        List.of(
            text(CREATE_TICKET, "subject", "Subject", "Subject of the ticket.")
                .placeholder("Printer offline")
                .build(),
            multiline(
                    CREATE_TICKET,
                    "comment",
                    "Description",
                    "The first comment of the ticket, which is its description.")
                .constraints(required())
                .build(),
            commentFormat(CREATE_TICKET, equalTo(CREATE_TICKET)),
            dropdown(
                    CREATE_TICKET,
                    "commentType",
                    "Visibility",
                    "Whether the requester sees the description. Later comments keep this"
                        + " visibility unless they set their own.",
                    new DropdownChoice("Public", "public"),
                    new DropdownChoice("Internal note", "internal"))
                .build(),
            dropdown(
                    CREATE_TICKET,
                    "requesterType",
                    "Requester",
                    "The customer who asks for support. Zendesk's triggers usually send the"
                        + " requester an email about a new public ticket.",
                    new DropdownChoice("By email address", "email"),
                    new DropdownChoice("By user ID", "id"),
                    new DropdownChoice("User of the credential", "apiUser"))
                .build(),
            text(
                    CREATE_TICKET,
                    "requesterEmail",
                    "Requester email",
                    "Email address of the requester. If no user has it, Zendesk creates one,"
                        + " depending on your account settings.")
                .placeholder("jane@example.com")
                .constraints(required())
                .condition(allOf(CREATE_TICKET, new Equals(REQUESTER_TYPE_PROPERTY_ID, "email")))
                .build(),
            text(
                    CREATE_TICKET,
                    "requesterName",
                    "Requester name",
                    "Name of the requester. Zendesk needs it to create a new user.")
                .placeholder("Jane Doe")
                .condition(allOf(CREATE_TICKET, new Equals(REQUESTER_TYPE_PROPERTY_ID, "email")))
                .build(),
            text(
                    CREATE_TICKET,
                    "requesterId",
                    "Requester ID",
                    "User ID of the requester. <b>Search users</b> and <b>Create or update user</b>"
                        + " return it as <code>id</code>.")
                .placeholder(ID_PLACEHOLDER)
                .constraints(required())
                .condition(allOf(CREATE_TICKET, new Equals(REQUESTER_TYPE_PROPERTY_ID, "id")))
                .build()));
    properties.addAll(
        ticketFields(
            CREATE_TICKET,
            "",
            "Status of the new ticket: <code>new</code>, <code>open</code>, <code>pending</code>,"
                + " <code>hold</code>, <code>solved</code> or <code>closed</code>. Leave empty for"
                + " Zendesk's default.",
            "Tags of the ticket as a FEEL list."));
    properties.add(
        feel(
                CREATE_TICKET,
                "idempotencyKey",
                "Idempotency key",
                "Optional. Zendesk returns the existing ticket if a request repeats a key with the"
                    + " same content within two hours. Use a new value for each new ticket, also in"
                    + " each iteration of a loop, and the same value only for retries of that"
                    + " ticket. The same key with different content fails with"
                    + " <code>400</code>.")
            .placeholder("\"ticket-\" + string(orderId)")
            .build());
    return properties;
  }

  private static List<Property> updateTicketFields() {
    List<Property> properties = new ArrayList<>();
    PropertyCondition withComment =
        allOf(UPDATE_TICKET, new OneOf(COMMENT_TYPE_PROPERTY_ID, List.of("public", "internal")));
    properties.addAll(
        List.of(
            ticketId(UPDATE_TICKET),
            dropdown(
                    UPDATE_TICKET,
                    "commentType",
                    "Comment",
                    "Add a comment to the ticket. A public reply is visible to the requester, and"
                        + " Zendesk's triggers usually send it by email. Only agents see an internal"
                        + " note.",
                    new DropdownChoice("No comment", "none"),
                    new DropdownChoice("Public reply", "public"),
                    new DropdownChoice("Internal note", "internal"))
                .build(),
            multiline(UPDATE_TICKET, "comment", "Comment text", "Text of the comment.")
                .constraints(required())
                .condition(withComment)
                .build(),
            commentFormat(UPDATE_TICKET, withComment),
            text(UPDATE_TICKET, "subject", "Subject", "New subject." + KEEP_NOTE).build()));
    properties.addAll(
        ticketFields(
            UPDATE_TICKET,
            KEEP_NOTE,
            "New status: <code>open</code>, <code>pending</code>, <code>hold</code>,"
                + " <code>solved</code> or <code>closed</code>."
                + KEEP_NOTE
                + " <code>open</code> reopens a solved ticket. A closed ticket cannot be changed or"
                + " reopened.",
            "New tags as a FEEL list. They replace all current tags, and an empty list removes"
                + " them. Leave empty to keep the current ones."));
    properties.add(
        dropdown(
                UPDATE_TICKET,
                "safeUpdate",
                "Prevent overwriting",
                "Whether to reject the update with <code>409</code> if somebody changed the ticket"
                    + " after your process read it.",
                new DropdownChoice("No", "false"),
                new DropdownChoice("Yes", "true"))
            .build());
    properties.add(
        text(
                UPDATE_TICKET,
                "updatedStamp",
                "Last known update",
                "The <code>updated_at</code> of the ticket when your process read it, for example"
                    + " with <b>Get ticket</b>.")
            .placeholder("2026-01-31T16:53:51Z")
            .constraints(required())
            .condition(allOf(UPDATE_TICKET, new Equals(SAFE_UPDATE_PROPERTY_ID, "true")))
            .build());
    return properties;
  }

  /** The fields that Create ticket and Update ticket have in common. */
  private static List<Property> ticketFields(
      String operation, String keepNote, String statusTooltip, String tagsTooltip) {
    return List.of(
        text(operation, "status", "Status", statusTooltip).placeholder("open").build(),
        text(
                operation,
                "priority",
                "Priority",
                "<code>low</code>, <code>normal</code>, <code>high</code> or <code>urgent</code>."
                    + keepNote)
            .placeholder("normal")
            .build(),
        text(
                operation,
                "type",
                "Type",
                "<code>question</code>, <code>incident</code>, <code>problem</code> or"
                    + " <code>task</code>."
                    + keepNote)
            .placeholder("question")
            .build(),
        text(
                operation,
                "assigneeId",
                "Assignee ID",
                "User ID of the agent to assign the ticket to." + keepNote)
            .placeholder(ID_PLACEHOLDER)
            .build(),
        text(
                operation,
                "assigneeEmail",
                "Assignee email",
                "Email address of the agent to assign the ticket to, instead of the assignee ID.")
            .placeholder("agent@example.com")
            .build(),
        text(
                operation,
                "groupId",
                "Group ID",
                "ID of the group to assign the ticket to." + keepNote)
            .placeholder(ID_PLACEHOLDER)
            .build(),
        text(
                operation,
                "organizationId",
                "Organization ID",
                "ID of an organization that the requester belongs to." + keepNote)
            .placeholder(ID_PLACEHOLDER)
            .build(),
        text(
                operation,
                "externalId",
                "External ID",
                "ID of the ticket in your own records. <b>Search</b> finds the ticket with"
                    + " <code>type:ticket external_id:ORDER-4711</code>."
                    + keepNote)
            .placeholder("ORDER-4711")
            .build(),
        feel(operation, "tags", "Tags", tagsTooltip).placeholder("[\"vip\", \"billing\"]").build(),
        feel(
                operation,
                "customFields",
                "Custom fields",
                "Values of custom ticket fields as a FEEL list. Find the field IDs in Zendesk Admin"
                    + " Center under <b>Objects and rules</b> > <b>Tickets</b> > <b>Fields</b>.")
            .placeholder("[{id: 27642, value: \"745\"}]")
            .build(),
        additionalFields(
            operation,
            "ticket",
            "https://developer.zendesk.com/api-reference/ticketing/tickets/tickets/#json-format",
            "{ticket_form_id: 47, brand_id: 123}"));
  }

  private static List<Property> listTicketCommentsFields() {
    return List.of(
        ticketId(LIST_TICKET_COMMENTS),
        dropdown(
                LIST_TICKET_COMMENTS,
                "sort",
                "Sort order",
                "Order of the comments by creation date. The oldest comment is the description of"
                    + " the ticket.",
                new DropdownChoice("Oldest first", "created_at"),
                new DropdownChoice("Newest first", "-created_at"))
            .build(),
        text(
                LIST_TICKET_COMMENTS,
                "pageSize",
                "Page size",
                "Number of comments to return, up to 100. Defaults to 100.")
            .placeholder("100")
            .build(),
        text(
                LIST_TICKET_COMMENTS,
                "pageAfter",
                "Start after",
                "Leave empty for the first page. If <code>meta.has_more</code> of the response is"
                    + " <code>true</code>, use its <code>meta.after_cursor</code> for the next"
                    + " page.")
            .build());
  }

  private static List<Property> searchFields() {
    return List.of(
        text(
                SEARCH,
                "query",
                "Query",
                "Query in the <a"
                    + " href='https://support.zendesk.com/hc/en-us/articles/4408886879258'"
                    + " target='_blank'>Zendesk search syntax</a>, for example <code>type:ticket"
                    + " status:open requester:jane@example.com</code> or <code>type:organization"
                    + " external_id:ACME-1</code>. New and changed records can take a few minutes to"
                    + " appear in the results.")
            .placeholder("type:ticket status:open")
            .constraints(required())
            .build(),
        dropdown(
                SEARCH,
                "sortBy",
                "Sort by",
                "Order of the results.",
                new DropdownChoice("Relevance", "relevance"),
                new DropdownChoice("Created", "created_at"),
                new DropdownChoice("Updated", "updated_at"),
                new DropdownChoice("Priority", "priority"),
                new DropdownChoice("Status", "status"),
                new DropdownChoice("Ticket type", "ticket_type"))
            .build(),
        dropdown(
                SEARCH,
                "sortOrder",
                "Sort order",
                "Direction of the order. Not used when you sort by relevance.",
                new DropdownChoice("Descending", "desc"),
                new DropdownChoice("Ascending", "asc"))
            .build(),
        page(SEARCH, "A query returns at most 1,000 results over all pages."),
        perPage(SEARCH));
  }

  private static List<Property> createOrUpdateUserFields() {
    return List.of(
        text(
                CREATE_OR_UPDATE_USER,
                "email",
                "Email",
                "Email address of the user. Set it, the external ID or both: Zendesk updates the"
                    + " user that matches and otherwise creates one. If the external ID matches a"
                    + " user with another address, this one is added as a secondary address.")
            .placeholder("jane@example.com")
            .build(),
        text(
                CREATE_OR_UPDATE_USER,
                "externalId",
                "External ID",
                "ID of the user in your own records, such as a CRM. Upper and lower case do not"
                    + " matter for the match.")
            .placeholder("CUSTOMER-4711")
            .build(),
        text(
                CREATE_OR_UPDATE_USER,
                "name",
                "Name",
                "Name of the user. Zendesk needs it to create a user." + KEEP_NOTE)
            .placeholder("Jane Doe")
            .build(),
        text(CREATE_OR_UPDATE_USER, "phone", "Phone", "Phone number of the user." + KEEP_NOTE)
            .placeholder("+15551234567")
            .build(),
        text(
                CREATE_OR_UPDATE_USER,
                "organizationId",
                "Organization ID",
                "ID of the organization the user belongs to. <b>Create or update organization</b>"
                    + " returns it as <code>organization.id</code>."
                    + KEEP_NOTE)
            .placeholder(ID_PLACEHOLDER)
            .build(),
        feel(
                CREATE_OR_UPDATE_USER,
                "tags",
                "Tags",
                "Tags of the user as a FEEL list. They replace all current tags, and an empty list"
                    + " removes them.")
            .placeholder("[\"vip\"]")
            .build(),
        feel(
                CREATE_OR_UPDATE_USER,
                "userFields",
                "User fields",
                "Values of custom user fields as a FEEL context with the field keys.")
            .placeholder("{plan: \"gold\"}")
            .build(),
        dropdown(
                CREATE_OR_UPDATE_USER,
                "skipVerifyEmail",
                "Verification email",
                "Zendesk sends new users an email to verify their address, depending on your account"
                    + " settings. Skip it when you sync customers who did not ask for an account.",
                new DropdownChoice("Send", "false"),
                new DropdownChoice("Skip", "true"))
            .build(),
        additionalFields(
            CREATE_OR_UPDATE_USER,
            "user",
            "https://developer.zendesk.com/api-reference/ticketing/users/users/#json-format",
            "{notes: \"Prefers phone calls\", locale: \"en-US\"}"));
  }

  private static List<Property> searchUsersFields() {
    return List.of(
        dropdown(
                SEARCH_USERS,
                "searchBy",
                "Search by",
                "Find users with a query, or the user with an external ID.",
                new DropdownChoice("Query", "query"),
                new DropdownChoice("External ID", "externalId"))
            .build(),
        text(
                SEARCH_USERS,
                "query",
                "Query",
                "Part of the name, an email address, or a query in the <a"
                    + " href='https://support.zendesk.com/hc/en-us/articles/4408886879258'"
                    + " target='_blank'>Zendesk search syntax</a>. The response holds the matches in"
                    + " the <code>users</code> list, which is empty if nobody matches.")
            .placeholder("jane@example.com")
            .constraints(required())
            .condition(allOf(SEARCH_USERS, new Equals(SEARCH_BY_PROPERTY_ID, "query")))
            .build(),
        text(SEARCH_USERS, "externalId", "External ID", "ID of the user in your own records.")
            .placeholder("CUSTOMER-4711")
            .constraints(required())
            .condition(allOf(SEARCH_USERS, new Equals(SEARCH_BY_PROPERTY_ID, "externalId")))
            .build(),
        text(
                SEARCH_USERS,
                "brandId",
                "Brand ID",
                "Only for accounts with brand separation: <code>all</code>, the ID of a brand, or"
                    + " <code>0</code> for users without a brand. Leave empty for the default of"
                    + " your account. If that default is <code>error</code>, Zendesk answers"
                    + " <code>400</code> without a value here.")
            .placeholder("all")
            .build(),
        page(SEARCH_USERS, "A query returns at most 10,000 users over all pages."),
        perPage(SEARCH_USERS));
  }

  private static List<Property> createOrUpdateOrganizationFields() {
    return List.of(
        text(
                CREATE_OR_UPDATE_ORGANIZATION,
                "externalId",
                "External ID",
                "ID of the organization in your own records, such as a CRM. Set it, the organization"
                    + " ID or both: Zendesk updates the organization that matches and otherwise"
                    + " creates one. The name is not used to find a match.")
            .placeholder("ACME-1")
            .build(),
        text(
                CREATE_OR_UPDATE_ORGANIZATION,
                "organizationId",
                "Organization ID",
                "Zendesk's ID of an existing organization. It is matched before the external ID.")
            .placeholder(ID_PLACEHOLDER)
            .build(),
        text(
                CREATE_OR_UPDATE_ORGANIZATION,
                "name",
                "Name",
                "Unique name of the organization. Zendesk needs it to create an organization."
                    + KEEP_NOTE)
            .placeholder("Acme Inc.")
            .build(),
        feel(
                CREATE_OR_UPDATE_ORGANIZATION,
                "domainNames",
                "Domain names",
                "Email domains of the organization as a FEEL list. They replace all current domain"
                    + " names, and an empty list removes them.")
            .placeholder("[\"example.com\"]")
            .build(),
        multiline(
                CREATE_OR_UPDATE_ORGANIZATION,
                "details",
                "Details",
                "Details about the organization, such as the address." + KEEP_NOTE)
            .build(),
        multiline(
                CREATE_OR_UPDATE_ORGANIZATION,
                "notes",
                "Notes",
                "Notes about the organization. Leave empty to keep the current ones. <b>Exception:</b>"
                    + " if the Zendesk user of the credential may not edit organizations, an empty"
                    + " field can clear the notes.")
            .build(),
        feel(
                CREATE_OR_UPDATE_ORGANIZATION,
                "tags",
                "Tags",
                "Tags of the organization as a FEEL list. They replace all current tags, and an"
                    + " empty list removes them.")
            .placeholder("[\"enterprise\"]")
            .build(),
        feel(
                CREATE_OR_UPDATE_ORGANIZATION,
                "organizationFields",
                "Organization fields",
                "Values of custom organization fields as a FEEL context with the field keys. Zendesk"
                    + " ignores unknown keys.")
            .placeholder("{plan: \"gold\"}")
            .build(),
        additionalFields(
            CREATE_OR_UPDATE_ORGANIZATION,
            "organization",
            "https://developer.zendesk.com/api-reference/ticketing/organizations/organizations/#json-format",
            "{ticket_restriction: \"organization\"}"));
  }

  /**
   * The hidden inputs that read the fields: path, headers, query parameters and request body of
   * each operation. Every operation maps all four, because an input without a mapping reads a
   * process variable of the same name.
   *
   * <p>A field that its dropdown hides creates no input mapping, so its name would resolve to a
   * process variable. The expressions therefore read such a field only in the branch in which it is
   * shown.
   */
  private static List<Property> derivedProperties() {
    String accept = "Accept: \"application/json\"";
    List<Property> properties = new ArrayList<>();
    for (String operation : OPERATION_IDS) {
      properties.add(hidden(operation, "_$path", "operationPath", path(operation)));
      properties.add(
          hidden(
              operation,
              "_$headers",
              "headers",
              CREATE_TICKET.equals(operation)
                  ? "=" + withoutEmpty(accept + ", \"Idempotency-Key\": string(idempotencyKey)")
                  : "={" + accept + "}"));
      properties.add(
          hidden(operation, "_$queryParameters", "queryParameters", queryParameters(operation)));
      properties.add(hidden(operation, "_body", "body", body(operation)));
    }
    return properties;
  }

  private static String path(String operation) {
    return switch (operation) {
      case CREATE_TICKET -> "/api/v2/tickets";
      case GET_TICKET, UPDATE_TICKET -> ticketPath("");
      case LIST_TICKET_COMMENTS -> ticketPath(" + \"/comments\"");
      case SEARCH ->
          "=if "
              + isEmpty("query")
              + " then "
              + failure("Search needs a query")
              + " else \"/api/v2/search\"";
      case CREATE_OR_UPDATE_USER -> "/api/v2/users/create_or_update";
      case SEARCH_USERS ->
          "=if "
              + isEmpty("(if searchBy = \"externalId\" then externalId else query)")
              + " then "
              + failure("Search users needs a query or an external ID")
              + " else \"/api/v2/users/search\"";
      case CREATE_OR_UPDATE_ORGANIZATION -> "/api/v2/organizations/create_or_update";
      default -> throw new IllegalStateException("No path for " + operation);
    };
  }

  private static String queryParameters(String operation) {
    return switch (operation) {
      // Without page[size], Zendesk uses the offset pagination and returns no cursor.
      case LIST_TICKET_COMMENTS ->
          "="
              + withoutEmpty(
                  "sort: sort, \"page[size]\": if "
                      + isEmpty("pageSize")
                      + " then 100 else pageSize, \"page[after]\": pageAfter");
      case SEARCH ->
          "="
              + withoutEmpty(
                  "query: query, sort_by: if sortBy = \"relevance\" then null else sortBy,"
                      + " sort_order: if sortBy = \"relevance\" then null else sortOrder,"
                      + " page: page, per_page: perPage");
      case SEARCH_USERS ->
          "="
              + withoutEmpty(
                  "query: if searchBy = \"externalId\" then null else query,"
                      + " external_id: if searchBy = \"externalId\" then externalId else null,"
                      + " brand_id: brandId,"
                      + " page: page, per_page: perPage");
      default -> "={}";
    };
  }

  private static String body(String operation) {
    String ticketFields =
        "status: status, priority: priority, type: type, assignee_id: "
            + id("assigneeId", "Assignee ID")
            + ", assignee_email: assigneeEmail, group_id: "
            + id("groupId", "Group ID")
            + ", organization_id: "
            + id("organizationId", "Organization ID")
            + ", external_id: string(externalId), tags: "
            + list("tags", "Tags", "string(v)")
            + ", custom_fields: "
            + list("customFields", "Custom fields", "v");
    return switch (operation) {
      case CREATE_TICKET ->
          wrapped(
              "ticket",
              "subject: string(subject), comment: "
                  + comment("Create ticket needs a description")
                  + ", requester: if requesterType = \"email\" then (if "
                  + isEmpty("requesterEmail")
                  + " then "
                  + failure("Requester email is empty")
                  + " else "
                  + withoutEmpty("name: string(requesterName), email: requesterEmail")
                  + ") else null, requester_id: if requesterType = \"id\" then (if "
                  + isEmpty("requesterId")
                  + " then "
                  + failure("Requester ID is empty")
                  + " else "
                  + id("requesterId", "Requester ID")
                  + ") else null, "
                  + ticketFields);
      case UPDATE_TICKET ->
          wrapped(
              "ticket",
              "comment: if commentType = \"none\" then null else "
                  + comment("Comment text is empty")
                  + ", subject: string(subject), "
                  + ticketFields
                  + ", safe_update: if safeUpdate = \"true\" then true else null, updated_stamp: if"
                  + " safeUpdate = \"true\" then (if "
                  + isEmpty("updatedStamp")
                  + " then "
                  + failure("Last known update is empty")
                  + " else string(updatedStamp)) else null");
      case CREATE_OR_UPDATE_USER ->
          identified(
              "Create or update user needs an email address or an external ID",
              List.of("id", "email", "external_id"),
              wrapped(
                  "user",
                  "email: email, external_id: string(externalId), name: string(name), phone:"
                      + " string(phone), organization_id: "
                      + id("organizationId", "Organization ID")
                      + ", tags: "
                      + list("tags", "Tags", "string(v)")
                      + ", user_fields: "
                      + context("userFields", "User fields", "null")
                      + ", skip_verify_email: skipVerifyEmail = \"true\""));
      case CREATE_OR_UPDATE_ORGANIZATION ->
          identified(
              "Create or update organization needs an external ID or an organization ID",
              List.of("id", "external_id"),
              wrapped(
                  "organization",
                  "id: "
                      + id("organizationId", "Organization ID")
                      + ", external_id: string(externalId), name: string(name), domain_names: "
                      + list("domainNames", "Domain names", "string(v)")
                      + ", details: string(details), notes: string(notes), tags: "
                      + list("tags", "Tags", "string(v)")
                      + ", organization_fields: "
                      + context("organizationFields", "Organization fields", "null")));
      default -> "=null";
    };
  }

  /**
   * The path of a ticket if the ID is a number. Otherwise the task fails before the request. An ID
   * from process data that is empty or holds {@code /} or {@code ?} would call another endpoint.
   * {@code string(ticketId)} is for numbers: text plus a number is null in FEEL.
   */
  private static String ticketPath(String suffix) {
    return "=if matches(string(ticketId), \"^[0-9]+$\") then \"/api/v2/tickets/\" +"
        + " string(ticketId)"
        + suffix
        + " else "
        + failure("Ticket ID is empty or not a number");
  }

  /**
   * The request body: the fields that are set, then the additional fields, in Zendesk's wrapper.
   */
  private static String wrapped(String wrapper, String entries) {
    return "={"
        + wrapper
        + ": context merge(["
        + withoutEmpty(entries)
        + ", "
        + context("additionalFields", "Additional fields", "{}")
        + "])}";
  }

  /**
   * The request body if its object has one of the keys that Zendesk matches existing records on.
   * Otherwise the task fails, because each request would create another record. This checks the
   * final object, as the additional fields can set or clear a key.
   */
  private static String identified(String message, List<String> keys, String body) {
    return "={request: "
        + body.substring(1)
        + ", object: get entries(request)[1].value, checked: if "
        + keys.stream().map(key -> isEmpty("object." + key)).collect(Collectors.joining(" and "))
        + " then "
        + failure(message)
        + " else request}.checked";
  }

  /** The comment object, which fails the task if the text is empty. */
  private static String comment(String emptyMessage) {
    return "(if "
        + isEmpty("comment")
        + " then "
        + failure(emptyMessage)
        + " else if commentFormat = \"html\" then {html_body: string(comment), public: commentType ="
        + " \"public\"} else {body: string(comment), public: commentType = \"public\"})";
  }

  /** The ID as a number, null if the field is empty. Any other value fails the task. */
  private static String id(String field, String label) {
    return "(if "
        + isEmpty(field)
        + " then null else if matches(string("
        + field
        + "), \"^[0-9]+$\") then number(string("
        + field
        + ")) else "
        + failure(label + " is not a number")
        + ")";
  }

  /**
   * The field as a list, null if it is empty. A single value works like a list of one. A list that
   * holds null or an empty text comes from a lookup that found nothing, and fails the task.
   */
  private static String list(String field, String label, String item) {
    return "(if "
        + isEmpty(field)
        + " then null else if some v in flatten(["
        + field
        + "]) satisfies "
        + isEmpty("v")
        + " then "
        + failure(label + " contains an empty value")
        + " else for v in flatten(["
        + field
        + "]) return "
        + item
        + ")";
  }

  /** The field if it is a context, or the default if it is empty. Other values fail the task. */
  private static String context(String field, String label, String defaultValue) {
    return "(if "
        + isEmpty(field)
        + " then "
        + defaultValue
        + " else if "
        + field
        + " instance of context then "
        + field
        + " else "
        + failure(label + " is not a FEEL context")
        + ")";
  }

  /**
   * Whether the field is null or an empty text. It can have any type, so its text is compared: a
   * list or number compared to a text is null in FEEL.
   */
  private static String isEmpty(String value) {
    return "(" + value + " = null or string(" + value + ") = \"\")";
  }

  /** The entries without those that are null or an empty text. An empty list stays. */
  private static String withoutEmpty(String entries) {
    return "context(get entries({" + entries + "})[value != null and string(value) != \"\"])";
  }

  /**
   * A FEEL expression that always fails with the message. Zeebe then raises an incident with it on
   * the task while it applies the input mappings, before it creates a job.
   */
  private static String failure(String message) {
    return "assert(null, false, \"" + message + "\")";
  }

  private static Property hidden(String operation, String idSuffix, String input, String value) {
    return HiddenProperty.builder()
        .id(operation + idSuffix)
        .group("parameters")
        .value(value)
        .binding(new ZeebeInput(input))
        .condition(equalTo(operation))
        .build();
  }

  private static Property ticketId(String operation) {
    return text(
            operation,
            "ticketId",
            "Ticket ID",
            "Number of the ticket. <b>Create ticket</b> returns it as <code>ticket.id</code>.")
        .placeholder(ID_PLACEHOLDER)
        .constraints(required())
        .build();
  }

  private static Property commentFormat(String operation, PropertyCondition condition) {
    return dropdown(
            operation,
            "commentFormat",
            "Format",
            "Zendesk renders Markdown in plain text only if the author is an agent, and removes"
                + " HTML tags from it.",
            new DropdownChoice("Plain text", "text"),
            new DropdownChoice("HTML", "html"))
        .condition(condition)
        .build();
  }

  private static Property additionalFields(
      String operation, String object, String referenceUrl, String placeholder) {
    return feel(
            operation,
            "additionalFields",
            "Additional fields",
            "Other fields of the <a href='"
                + referenceUrl
                + "' target='_blank'>"
                + object
                + "</a> as a FEEL context."
                + ADDITIONAL_FIELDS_NOTE)
        .placeholder(placeholder)
        .build();
  }

  private static Property page(String operation, String limitNote) {
    return text(operation, "page", "Page", "Page to return. Defaults to 1. " + limitNote)
        .placeholder("1")
        .build();
  }

  private static Property perPage(String operation) {
    return text(
            operation,
            "perPage",
            "Page size",
            "Number of results per page, up to 100. Defaults to 100.")
        .placeholder("100")
        .build();
  }

  private static StringProperty.StringPropertyBuilder text(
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
        .condition(equalTo(operation));
    return builder;
  }

  private static TextProperty.TextPropertyBuilder multiline(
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
        .condition(equalTo(operation));
    return builder;
  }

  /** A field that only takes a FEEL expression, for lists, contexts and the idempotency key. */
  private static TextProperty.TextPropertyBuilder feel(
      String operation, String name, String label, String tooltip) {
    var builder = multiline(operation, name, label, tooltip);
    builder.feel(FeelMode.required);
    return builder;
  }

  /** A dropdown that defaults to its first choice. */
  private static DropdownProperty.DropdownPropertyBuilder dropdown(
      String operation, String name, String label, String tooltip, DropdownChoice... choices) {
    var builder = DropdownProperty.builder().choices(List.of(choices));
    builder
        .id(operation + "_" + name)
        .label(label)
        .tooltip(tooltip)
        .value(choices[0].value())
        .group("parameters")
        .binding(new ZeebeInput(name))
        .condition(equalTo(operation));
    return builder;
  }

  private static PropertyCondition equalTo(String operation) {
    return new Equals(OPERATION_PROPERTY_ID, operation);
  }

  private static PropertyCondition allOf(String operation, PropertyCondition condition) {
    return new AllMatch(equalTo(operation), condition);
  }

  private static PropertyConstraints required() {
    return PropertyConstraints.builder().notEmpty(true).build();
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
   * @param id the operationId that the overlay sets
   * @param specId the operationId in Zendesk's spec
   * @param name the dropdown and step name
   * @param description the step description
   * @param keywords step search keywords
   */
  record Operation(
      String id, String specId, String name, String description, List<String> keywords) {}
}
