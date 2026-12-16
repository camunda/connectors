/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.pagerduty;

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
import io.camunda.connector.generator.dsl.Preset;
import io.camunda.connector.generator.dsl.Property;
import io.camunda.connector.generator.dsl.PropertyBinding.ConfigurationTemplateProperty;
import io.camunda.connector.generator.dsl.PropertyBinding.ZeebeInput;
import io.camunda.connector.generator.dsl.PropertyCondition;
import io.camunda.connector.generator.dsl.PropertyCondition.Equals;
import io.camunda.connector.generator.dsl.PropertyCondition.IsEmpty;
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
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Generates the PagerDuty element template from PagerDuty's published OpenAPI spec for the REST API
 * v2.
 *
 * <p>The connector is template-only: it runs as {@code io.camunda:http-json:1} and has no runtime
 * code. The template is built in three steps:
 *
 * <ol>
 *   <li>{@code pagerduty-openapi.json} is a pinned, trimmed copy of the operations below from
 *       PagerDuty's spec (see {@link RefreshOpenApiSpec}). {@code pagerduty-openapi-overlay.json}
 *       applies Camunda's spec changes as an OpenAPI Overlay: no header fields.
 *   <li>The OpenAPI generator (congen's {@code openapi-outbound}) turns the curated operations into
 *       an element template.
 *   <li>{@link #curate(ElementTemplate)} fixes what the raw output gets wrong for PagerDuty.
 * </ol>
 *
 * <p>Run manually after changing the spec, the overlay or this class, and commit the regenerated
 * {@code element-templates/pagerduty-connector.json}: {@code mvn -pl connectors/pagerduty
 * test-compile exec:java -Dexec.mainClass=io.camunda.connector.pagerduty.GenerateElementTemplate
 * -Dexec.classpathScope=test}
 */
public class GenerateElementTemplate {

  static final String CREATE_INCIDENT = "createIncident";
  static final String GET_INCIDENT = "getIncident";
  static final String LIST_INCIDENTS = "listIncidents";
  static final String UPDATE_INCIDENT = "updateIncident";
  static final String ADD_NOTE = "createIncidentNote";
  static final String POST_STATUS_UPDATE = "createIncidentStatusUpdate";
  static final String REQUEST_RESPONDERS = "createIncidentResponderRequest";
  static final String LIST_ON_CALLS = "listOnCalls";

  /**
   * The curated operations, in the order the operation dropdown lists them. Up to 20 is a ceiling,
   * not a target: an operation is listed only if processes use it.
   */
  static final List<Operation> OPERATIONS =
      List.of(
          new Operation(
              CREATE_INCIDENT,
              "Create incident",
              "Open a PagerDuty incident on a service",
              List.of("create incident", "open incident", "trigger", "page", "alert", "outage")),
          new Operation(
              GET_INCIDENT,
              "Get incident",
              "Read a PagerDuty incident, for example to branch on its status",
              List.of("get incident", "incident status", "read incident")),
          new Operation(
              LIST_INCIDENTS,
              "List incidents",
              "Find PagerDuty incidents by status, service or team",
              List.of("list incidents", "find incidents", "open incidents", "search")),
          new Operation(
              UPDATE_INCIDENT,
              "Update incident",
              "Acknowledge, resolve or reassign a PagerDuty incident",
              List.of("acknowledge", "resolve", "reassign", "escalate", "update incident")),
          new Operation(
              ADD_NOTE,
              "Add incident note",
              "Log a process step on a PagerDuty incident's timeline",
              List.of("note", "log", "timeline", "comment")),
          new Operation(
              POST_STATUS_UPDATE,
              "Post status update",
              "Tell the stakeholders of a PagerDuty incident about progress",
              List.of("status update", "stakeholders", "notify", "communication")),
          new Operation(
              REQUEST_RESPONDERS,
              "Request responders",
              "Ask more users or escalation policies to join a PagerDuty incident",
              List.of("responders", "add responders", "page", "escalate", "help")),
          new Operation(
              LIST_ON_CALLS,
              "List on-calls",
              "Find who is on call for a PagerDuty schedule or escalation policy",
              List.of("on-call", "on call", "who is on call", "schedule", "rota")));

  static final Set<String> OPERATION_IDS =
      OPERATIONS.stream().map(Operation::id).collect(Collectors.toCollection(LinkedHashSet::new));

  /** The operations that PagerDuty requires a {@code From} header for. */
  static final Set<String> FROM_OPERATIONS =
      Set.of(CREATE_INCIDENT, UPDATE_INCIDENT, ADD_NOTE, POST_STATUS_UPDATE);

  static final String TEMPLATE_ID = "io.camunda.connectors.PagerDuty.v1";
  static final long TEMPLATE_VERSION = 1L;

  static final String CREDENTIAL_ID = "io.camunda.connectors:pagerduty-authentication:1";
  static final String CREDENTIAL_CHOOSER_ID = "serviceAuthenticationConfiguration";

  /**
   * The REST connector's credential input, which takes precedence over all other authentication.
   */
  static final String REST_CREDENTIAL_INPUT = "authenticationConfiguration";

  static final String US_BASE_URL = "https://api.pagerduty.com";
  static final String EU_BASE_URL = "https://api.eu.pagerduty.com";

  static final String ACCEPT = "application/vnd.pagerduty+json;version=2";
  static final String CONTENT_TYPE = "application/json";

  /**
   * The code points that a value in a query string must not contain as they are, {@code %} first:
   * the query syntax characters {@code % & + #}, the brackets, and every code point that {@link
   * java.net.URI#create(String)} rejects in a query. The runtime's host validation parses the URL
   * with it before the request, and rejects the whole URL as an unknown host if it fails. {@code
   * URI.create} rejects the space, the quote, {@code < > \ ^ ` { | }}, the ASCII and C1 control
   * characters, DEL, and the Unicode space separators. {@code GenerateElementTemplateTest} checks
   * the list against {@code URI.create} for every code point.
   */
  static final List<Integer> URL_ESCAPED_CODE_POINTS = urlEscapedCodePoints();

  /**
   * The list filters of each list operation: the query parameter, which PagerDuty expects once per
   * value, and the input that holds the FEEL list. The REST connector's query parameter map cannot
   * repeat a parameter, so the list filters are appended to the path, see {@link #listQuery(List)}.
   */
  static final Map<String, List<ListFilter>> LIST_FILTERS =
      Map.of(
          LIST_INCIDENTS,
          List.of(
              new ListFilter("statuses[]", "statuses"),
              new ListFilter("service_ids[]", "serviceIds"),
              new ListFilter("team_ids[]", "teamIds")),
          LIST_ON_CALLS,
          List.of(
              new ListFilter("schedule_ids[]", "scheduleIds"),
              new ListFilter("escalation_policy_ids[]", "escalationPolicyIds"),
              new ListFilter("user_ids[]", "userIds")));

  private static final String OPERATION_PROPERTY_ID = "operationId";
  private static final String DOCUMENTATION_URL =
      "https://docs.camunda.io/docs/8.11/components/connectors/out-of-the-box-connectors/pagerduty/";

  private static final PropertyCondition NO_CREDENTIAL = new IsEmpty(CREDENTIAL_CHOOSER_ID, true);
  private static final PropertyCondition CREDENTIAL_CHOSEN =
      new IsEmpty(CREDENTIAL_CHOOSER_ID, false);

  private static final String API_KEY_TOOLTIP =
      "A PagerDuty REST API key, as <code>Token token=</code> followed by the key. PagerDuty"
          + " expects this whole value in the Authorization header, and the connector sends it"
          + " as entered. Create a <a"
          + " href='https://support.pagerduty.com/main/docs/api-access-keys'"
          + " target='_blank'>general access key or a user token</a> in PagerDuty.";

  private static final String REGION_TOOLTIP =
      "Where the PagerDuty account is hosted. Use EU only for accounts in the EU service region,"
          + " which sign in on a .eu.pagerduty.com address.";

  /**
   * The inline API key: {@code Token token=} and the key, a secret placeholder that holds the whole
   * value, or a FEEL expression.
   */
  private static final PropertyConstraints.Pattern API_KEY_PATTERN =
      new PropertyConstraints.Pattern(
          "^(=.*|\\{\\{secrets\\..+\\}\\}|Token token=.+)$",
          "Enter Token token= followed by the API key.");

  /**
   * The credential's API key: {@code Token token=} and the key or a secret reference. Hub resolves
   * a reference after the {@code =}, so the secret holds only the key. A bare reference is
   * rejected: it would send the key without the prefix.
   */
  private static final PropertyConstraints.Pattern CREDENTIAL_API_KEY_PATTERN =
      new PropertyConstraints.Pattern(
          "^Token token=.+$",
          "Enter Token token= followed by the API key, or Token token=camunda.secrets.NAME.");

  /** A PagerDuty object ID, such as PWIXJZS, or an incident number. */
  private static final PropertyConstraints.Pattern ID_PATTERN =
      new PropertyConstraints.Pattern(
          "^(=.*|[A-Za-z0-9]+)$", "Enter a PagerDuty ID: letters and digits only.");

  private static final PropertyConstraints.Pattern EMAIL_PATTERN =
      new PropertyConstraints.Pattern(
          "^(=.*|[^\\s@]+@[^\\s@]+)$", "Enter the email address of a PagerDuty user.");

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
    return moduleRoot().resolve("element-templates").resolve("pagerduty-connector.json");
  }

  static Path specPath() throws URISyntaxException {
    return moduleRoot().resolve("src/test/resources/pagerduty-openapi.json");
  }

  static Path overlayPath() throws URISyntaxException {
    return moduleRoot().resolve("src/test/resources/pagerduty-openapi-overlay.json");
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
            "PagerDuty Outbound Connector",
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
   * raw output gets wrong for PagerDuty and that an OpenAPI Overlay cannot fix:
   *
   * <ul>
   *   <li>Operation names: the raw dropdown shows {@code POST /incidents}.
   *   <li>Region: the raw output asks for the base URL. The credential holds it as a region
   *       dropdown, and the task sends only the operation path as {@code relativeUrl}. Without a
   *       credential, the task asks for the region and sends the full {@code url}.
   *   <li>Authentication: a reusable PagerDuty credential, with the API key entered on the task as
   *       the fallback. The REST connector's own credential input is mapped to null.
   *   <li>Headers: every call sends the {@code Accept} and {@code Content-Type} headers the spec
   *       requires, and the operations that need it the {@code From} email from a task field.
   *   <li>Parameters: the raw path parameters have the value {@code string}. They get labels,
   *       placeholders, help text and an ID pattern. The raw query parameters are invalid FEEL
   *       ({@code {service_ids[]: service_ids__}}) and are replaced: the list filters are FEEL
   *       lists appended to the path, and the other filters are always mapped, empty as null.
   *   <li>Request bodies: the raw bodies are an empty {@code =} or example values. Each operation
   *       gets named fields and a hidden body that leaves out the fields that are empty.
   *   <li>Retries default to 0: creating incidents, notes, status updates and responder requests
   *       are not idempotent.
   * </ul>
   */
  static ElementTemplate curate(ElementTemplate raw) {
    List<Property> generated = new ArrayList<>();
    for (Property property : raw.properties()) {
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
                PropertyGroup.builder().id("output").label("Output mapping").build(),
                PropertyGroup.builder().id("error").label("Error handling").build(),
                PropertyGroup.builder().id("retries").label("Retries").build()))
        .properties(authenticationProperties())
        // Zeebe applies input mappings in order. The hidden bodies, headers, query parameters and
        // paths read the fields, and the URL reads the base URL and the path, so those come first
        // within their groups. The generated properties hold the incident ID and the paths that
        // read it.
        .properties(generated)
        .properties(inputProperties())
        .properties(derivedInputs())
        .properties(urlProperties())
        .name("PagerDuty Outbound Connector")
        .description("Create, update and find PagerDuty incidents, and find who is on call")
        .keywords(
            new String[] {
              "PagerDuty", "incident", "on-call", "alert", "page", "IT operations", "responder"
            })
        .category(ElementTemplateCategory.CONNECTORS)
        .documentationRef(DOCUMENTATION_URL)
        .engines(new Engines("^8.11"))
        .icon(
            ElementTemplateIcon.from(
                "pagerduty-icon.svg", GenerateElementTemplate.class.getClassLoader()))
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
    if ("authentication".equals(property.getGroup())) {
      return null;
    }
    if ("baseUrl".equals(id) || "url".equals(id)) {
      // Replaced by urlProperties(): the base URL comes from the region.
      if ("baseUrl".equals(id) && !US_BASE_URL.equals(property.getValue())) {
        throw new IllegalStateException("The spec's server changed: " + property.getValue());
      }
      return null;
    }
    if ("retryCount".equals(id)) {
      return property.toBuilder()
          .value("0")
          .description(null)
          .tooltip(
              "Number of retries. Defaults to 0: a retried request to create an incident, a note, a"
                  + " status update or a responder request would do it twice.")
          .build();
    }
    if (id == null || !id.contains("_")) {
      return property;
    }
    String operation = operationOf(property);
    if (id.startsWith(operation + "_query_")
        || id.startsWith(operation + "_body")
        || id.equals(operation + "_$body")
        || id.equals(operation + "_$headers")
        || id.equals(operation + "_$queryParameters")) {
      // Replaced by inputProperties() and derivedInputs().
      return null;
    }
    if (id.equals(operation + "_$path") && LIST_FILTERS.containsKey(operation)) {
      // Replaced by a path with the list filters, after the fields it reads.
      String expected = LIST_INCIDENTS.equals(operation) ? "=\"/incidents\"" : "=\"/oncalls\"";
      if (!expected.equals(property.getValue())) {
        throw new IllegalStateException(
            "The OpenAPI generator's path for " + operation + " changed: " + property.getValue());
      }
      return null;
    }
    if (id.equals(operation + "_$path")) {
      // An incident number from a FEEL expression is a number, and FEEL cannot add a number to a
      // string, so the path converts the ID. The field pattern only checks typed IDs, so an ID from
      // FEEL is encoded too: a slash, dot, ? or # in it cannot reach another path or the query.
      String value = String.valueOf(property.getValue());
      boolean hasId = value.contains("+id");
      if (hasId
          ? value.indexOf("+id") != value.lastIndexOf("+id")
          : !"=\"/incidents\"".equals(value)) {
        throw new IllegalStateException(
            "The OpenAPI generator's path for " + operation + " changed: " + value);
      }
      return property.toBuilder()
          .value(value.replace("+id", "+" + pathSegment("string(id)")))
          .build();
    }
    if (id.equals(operation + "_path_id")) {
      return property.toBuilder()
          .label("Incident ID")
          .tooltip(
              "ID of the incident, such as <code>Q2LMA8KXL3DEQ5</code>. Create incident and List"
                  + " incidents return it as <code>id</code>.")
          .description(null)
          .value(null)
          .placeholder("Q2LMA8KXL3DEQ5")
          .constraints(PropertyConstraints.builder().notEmpty(true).pattern(ID_PATTERN).build())
          .build();
    }
    if (id.startsWith(operation + "_path_")) {
      throw new IllegalStateException("No label for the generated parameter " + id);
    }
    return property;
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
   * The reusable credential chooser, then the API key and region entered on the task as a fallback,
   * hidden once a credential is chosen.
   */
  private static List<Property> authenticationProperties() {
    List<Property> properties = new ArrayList<>();
    properties.add(
        ConfigurationProperty.builder()
            .configurationTemplate(CREDENTIAL_ID)
            .id(CREDENTIAL_CHOOSER_ID)
            .label("Authentication credential")
            .tooltip("Choose a reusable PagerDuty credential, or enter an API key below.")
            // Not optional: an empty optional chooser creates no input mapping, so a process
            // variable named serviceAuthenticationConfiguration would replace the inline key.
            // A non-optional chooser always maps its input, to null when no credential is chosen.
            .optional(false)
            .group("authentication")
            .binding(new ZeebeInput(CREDENTIAL_CHOOSER_ID))
            .build());
    for (Property constant : apiKeyConstants()) {
      properties.add(
          HiddenProperty.builder()
              .id(constant.getId())
              .group("authentication")
              .value(constant.getValue())
              .binding(new ZeebeInput(constant.getId()))
              .condition(NO_CREDENTIAL)
              .build());
    }
    properties.add(
        StringProperty.builder()
            .id("authentication.value")
            .label("API key")
            .tooltip(
                API_KEY_TOOLTIP
                    + " To use a secret that holds the key, enter"
                    + " <code>=\"Token token=\" + camunda.secrets.NAME</code>.")
            .placeholder("Token token=YOUR_API_KEY")
            .group("authentication")
            .binding(new ZeebeInput("authentication.value"))
            .feel(FeelMode.optional)
            .constraints(
                PropertyConstraints.builder().notEmpty(true).pattern(API_KEY_PATTERN).build())
            .secret(true)
            .condition(NO_CREDENTIAL)
            .build());
    properties.add(
        DropdownProperty.builder()
            .choices(List.of(new DropdownChoice("US", "us"), new DropdownChoice("EU", "eu")))
            .id("region")
            .label("Service region")
            .tooltip(REGION_TOOLTIP)
            .value("us")
            .group("authentication")
            .binding(new ZeebeInput("region"))
            .condition(NO_CREDENTIAL)
            .build());
    // With a credential, the inline authentication is not used, but the REST connector still reads
    // it. Map it to null, so a process variable of that name cannot fail the request.
    properties.add(
        HiddenProperty.builder()
            .id("authenticationWithCredential")
            .group("authentication")
            .value("=null")
            .binding(new ZeebeInput("authentication"))
            .condition(CREDENTIAL_CHOSEN)
            .build());
    // The REST connector's own credential input wins over the PagerDuty credential and the inline
    // key. Map it to null, so a process variable of that name cannot send another credential.
    properties.add(
        HiddenProperty.builder()
            .id(REST_CREDENTIAL_INPUT)
            .group("authentication")
            .value("=null")
            .binding(new ZeebeInput(REST_CREDENTIAL_INPUT))
            .build());
    return properties;
  }

  /** The REST connector's API key authentication, sent in the Authorization header. */
  private static List<Property> apiKeyConstants() {
    return List.of(
        HiddenProperty.builder().id("authentication.type").value("apiKey").build(),
        HiddenProperty.builder().id("authentication.apiKeyLocation").value("headers").build(),
        HiddenProperty.builder().id("authentication.name").value("Authorization").build());
  }

  /**
   * One credential type for PagerDuty only, so the chooser offers only PagerDuty credentials. It
   * fixes API key authentication in the Authorization header with hidden constants and saves into
   * {@code ServiceAuthenticationConfiguration}, like the other single-service http-json connectors.
   * It holds the region as the base URL, so the task sends only the operation path.
   */
  static ConfigurationTemplate credentialType() {
    List<Property> properties = new ArrayList<>();
    for (Property constant : apiKeyConstants()) {
      properties.add(
          HiddenProperty.builder()
              .id(constant.getId())
              .group("authentication")
              .value(constant.getValue())
              .binding(new ConfigurationTemplateProperty(constant.getId()))
              .build());
    }
    properties.add(
        StringProperty.builder()
            .id("authentication.value")
            .label("API key")
            .tooltip(
                API_KEY_TOOLTIP
                    + " To use a secret that holds the key, enter"
                    + " <code>Token token=camunda.secrets.NAME</code>.")
            .placeholder("Token token=camunda.secrets.PAGERDUTY_API_KEY")
            .group("authentication")
            .binding(new ConfigurationTemplateProperty("authentication.value"))
            .constraints(
                PropertyConstraints.builder()
                    .notEmpty(true)
                    .pattern(CREDENTIAL_API_KEY_PATTERN)
                    .build())
            .secret(true)
            // Credential values are literals or secret references, never FEEL.
            .feel(FeelMode.disabled)
            .build());
    properties.add(
        DropdownProperty.builder()
            .choices(
                List.of(
                    new DropdownChoice("US", US_BASE_URL), new DropdownChoice("EU", EU_BASE_URL)))
            .id("baseUrl")
            .label("Service region")
            .tooltip(REGION_TOOLTIP)
            .value(US_BASE_URL)
            .group("authentication")
            .binding(new ConfigurationTemplateProperty("baseUrl"))
            .build());
    return new ConfigurationTemplate(
        CREDENTIAL_ID, "CREDENTIAL", 1L, "PagerDuty Authentication", properties);
  }

  /**
   * The fields of each operation, after the generated incident ID and before the hidden inputs that
   * read them. None is optional in the template's sense: an optional field left empty creates no
   * input mapping, so a hidden input would read a process variable of the same name. A non-optional
   * field always maps its input, to null when it is empty.
   */
  private static List<Property> inputProperties() {
    List<Property> properties = new ArrayList<>();
    for (Operation operation : OPERATIONS) {
      if (FROM_OPERATIONS.contains(operation.id())) {
        properties.add(
            field(
                    operation.id(),
                    "fromEmail",
                    "From",
                    "Email address of a PagerDuty user on the account. PagerDuty records the"
                        + " change as made by this user.")
                .placeholder("oncall-bot@example.com")
                .constraints(
                    PropertyConstraints.builder().notEmpty(true).pattern(EMAIL_PATTERN).build())
                .build());
      }
    }

    properties.add(
        id(
            CREATE_INCIDENT,
            "serviceId",
            "Service ID",
            "ID of the PagerDuty service the incident is for. It is the last part of the service's"
                + " URL in PagerDuty.",
            "PWIXJZS"));
    properties.add(
        field(
                CREATE_INCIDENT,
                "title",
                "Title",
                "A short description of the incident. Responders see it in notifications.")
            .placeholder("Order processing is failing")
            .constraints(required())
            .build());
    properties.add(
        DropdownProperty.builder()
            .choices(
                List.of(
                    new DropdownChoice("Service default", "default"),
                    new DropdownChoice("High", "high"),
                    new DropdownChoice("Low", "low")))
            .id(CREATE_INCIDENT + "_urgency")
            .label("Urgency")
            .tooltip(
                "High urgency notifies responders right away. Service default uses the service's"
                    + " urgency rules.")
            .value("default")
            .group("parameters")
            .binding(new ZeebeInput("urgency"))
            .condition(new Equals(OPERATION_PROPERTY_ID, CREATE_INCIDENT))
            .build());
    properties.add(
        text(
                CREATE_INCIDENT,
                "details",
                "Details",
                "Optional details for responders, shown in the incident's description.")
            .build());
    properties.add(
        field(
                CREATE_INCIDENT,
                "incidentKey",
                "Incident key",
                "Optional key that identifies the incident. While an incident with the same key is"
                    + " open on the service, PagerDuty rejects a new one, so a repeated request"
                    + " does not open a duplicate.")
            .placeholder("order-4711")
            .build());
    properties.add(
        field(
                CREATE_INCIDENT,
                "priorityId",
                "Priority ID",
                "Optional ID of a priority, if the account has priorities enabled. Enter the ID,"
                    + " such as P53ZZH5, not the priority name, such as P1.")
            .placeholder("P53ZZH5")
            .build());
    properties.add(
        field(
                CREATE_INCIDENT,
                "escalationPolicyId",
                "Escalation policy ID",
                "Optional escalation policy to assign instead of the service's. Leave empty when"
                    + " Assignees is set.")
            .placeholder("PT20YPA")
            .build());
    properties.add(
        list(
            CREATE_INCIDENT,
            "assigneeIds",
            "Assignees",
            "Optional user IDs to assign the incident to, as a FEEL list. Leave empty when"
                + " Escalation policy ID is set.",
            "[\"PXPGF42\"]"));

    properties.add(
        DropdownProperty.builder()
            .choices(
                List.of(
                    new DropdownChoice("Unchanged", "unchanged"),
                    new DropdownChoice("Acknowledged", "acknowledged"),
                    new DropdownChoice("Resolved", "resolved")))
            .id(UPDATE_INCIDENT + "_status")
            .label("Status")
            .tooltip(
                "The new status. Acknowledged stops the escalation and reopens a resolved incident."
                    + " The service's acknowledgement timeout can return it to Triggered. Resolved"
                    + " closes the incident.")
            .value("unchanged")
            .group("parameters")
            .binding(new ZeebeInput("status"))
            .condition(new Equals(OPERATION_PROPERTY_ID, UPDATE_INCIDENT))
            .build());
    properties.add(
        text(
                UPDATE_INCIDENT,
                "resolution",
                "Resolution",
                "Optional resolution note, added to the incident's log when it is resolved.")
            .build());
    properties.add(
        list(
            UPDATE_INCIDENT,
            "assigneeIds",
            "Reassign to users",
            "Optional user IDs to reassign the incident to, as a FEEL list. Leave empty to keep the"
                + " assignees.",
            "[\"PXPGF42\"]"));
    properties.add(
        field(
                UPDATE_INCIDENT,
                "escalationPolicyId",
                "Reassign to escalation policy",
                "Optional ID of an escalation policy to reassign the incident to.")
            .placeholder("PT20YPA")
            .build());

    properties.add(
        text(ADD_NOTE, "note", "Note", "The note to add to the incident's timeline.")
            .constraints(required())
            .build());

    properties.add(
        text(
                POST_STATUS_UPDATE,
                "message",
                "Message",
                "The status update for the incident's stakeholders.")
            .constraints(required())
            .build());
    properties.add(
        field(
                POST_STATUS_UPDATE,
                "subject",
                "Email subject",
                "Optional subject of a custom HTML email. Set it together with HTML message.")
            .build());
    properties.add(
        text(
                POST_STATUS_UPDATE,
                "htmlMessage",
                "HTML message",
                "Optional HTML body of a custom email to the stakeholders. Set it together with"
                    + " Email subject.")
            .build());

    properties.add(
        id(
            REQUEST_RESPONDERS,
            "requesterId",
            "Requester ID",
            "ID of the PagerDuty user who asks for help. PagerDuty shows the request as theirs.",
            "PL1JMK5"));
    properties.add(
        text(
                REQUEST_RESPONDERS,
                "message",
                "Message",
                "The message the responders receive, for example where to join.")
            .constraints(required())
            .build());
    properties.add(
        list(
            REQUEST_RESPONDERS,
            "responderUserIds",
            "Users",
            "IDs of the users to ask, as a FEEL list. Set this, Escalation policies, or both.",
            "[\"PJ25ZYX\"]"));
    properties.add(
        list(
            REQUEST_RESPONDERS,
            "responderEscalationPolicyIds",
            "Escalation policies",
            "IDs of the escalation policies to ask, as a FEEL list. Set this, Users, or both.",
            "[\"PT20YPA\"]"));

    properties.add(
        list(
            LIST_INCIDENTS,
            "statuses",
            "Statuses",
            "Optional statuses to return, as a FEEL list of <code>triggered</code>,"
                + " <code>acknowledged</code> and <code>resolved</code>. Leave empty for all.",
            "[\"triggered\", \"acknowledged\"]"));
    properties.add(
        list(
            LIST_INCIDENTS,
            "serviceIds",
            "Service IDs",
            "Optional IDs of the services whose incidents to return, as a FEEL list.",
            "[\"PWIXJZS\"]"));
    properties.add(
        list(
            LIST_INCIDENTS,
            "teamIds",
            "Team IDs",
            "Optional IDs of the teams whose incidents to return, as a FEEL list.",
            "[\"PQ9K7I8\"]"));
    properties.add(
        field(
                LIST_INCIDENTS,
                "incidentKey",
                "Incident key",
                "Optional incident key, to find the incident that Create incident opened with it.")
            .build());
    properties.add(
        DropdownProperty.builder()
            .choices(
                List.of(
                    new DropdownChoice("Since and until", "range"),
                    new DropdownChoice("All dates", "all")))
            .id(LIST_INCIDENTS + "_dateRange")
            .label("Date range")
            .tooltip(
                "PagerDuty returns only the incidents created in the date range, the last month"
                    + " by default. All dates also finds older incidents that are still open.")
            .value("range")
            .group("parameters")
            .binding(new ZeebeInput("dateRange"))
            .condition(new Equals(OPERATION_PROPERTY_ID, LIST_INCIDENTS))
            .build());
    properties.add(
        dateTime(
            LIST_INCIDENTS,
            "since",
            "Since",
            "Optional start of the date range, at most 6 months before Until. Defaults to one month"
                + " before Until. Ignored for All dates."));
    properties.add(
        dateTime(
            LIST_INCIDENTS,
            "until",
            "Until",
            "Optional end of the date range. Defaults to now. Ignored for All dates."));
    properties.addAll(paging(LIST_INCIDENTS));

    properties.add(
        list(
            LIST_ON_CALLS,
            "scheduleIds",
            "Schedule IDs",
            "Optional IDs of the schedules whose on-calls to return, as a FEEL list. Add"
                + " <code>null</code> to also return on-calls that escalation rules target"
                + " directly, outside any schedule.",
            "[\"PI7DH85\"]"));
    properties.add(
        list(
            LIST_ON_CALLS,
            "escalationPolicyIds",
            "Escalation policy IDs",
            "Optional IDs of the escalation policies whose on-calls to return, as a FEEL list.",
            "[\"PT20YPA\"]"));
    properties.add(
        list(
            LIST_ON_CALLS,
            "userIds",
            "User IDs",
            "Optional IDs of the users whose on-calls to return, as a FEEL list.",
            "[\"PXPGF42\"]"));
    properties.add(
        dateTime(
            LIST_ON_CALLS,
            "since",
            "Since",
            "Optional start of the time range. Defaults to now: leave Since and Until empty to"
                + " find who is on call now. For a time in the future, also set Until."));
    properties.add(
        dateTime(
            LIST_ON_CALLS,
            "until",
            "Until",
            "Optional end of the time range. Defaults to now, so set it whenever Since is in the"
                + " future: PagerDuty rejects an Until before Since."));
    properties.add(
        DropdownProperty.builder()
            .choices(List.of(new DropdownChoice("No", "false"), new DropdownChoice("Yes", "true")))
            .id(LIST_ON_CALLS + "_earliest")
            .label("Earliest only")
            .tooltip(
                "Yes returns only the earliest on-call of each user for each escalation policy"
                    + " and level in the time range.")
            .value("false")
            .group("parameters")
            .binding(new ZeebeInput("earliest"))
            .condition(new Equals(OPERATION_PROPERTY_ID, LIST_ON_CALLS))
            .build());
    properties.addAll(paging(LIST_ON_CALLS));
    return properties;
  }

  /**
   * The hidden headers, query parameters, bodies and list paths of each operation. Empty fields are
   * left out instead of being sent as null.
   */
  private static List<Property> derivedInputs() {
    List<Property> properties = new ArrayList<>();
    for (Operation operation : OPERATIONS) {
      properties.add(hidden(operation.id(), "_$headers", "headers", headers(operation.id())));
    }

    properties.add(
        hidden(
            CREATE_INCIDENT,
            "_body",
            "body",
            "={incident: "
                + withoutNulls(
                    "type: \"incident\", title: title,"
                        + " service: {id: serviceId, type: \"service_reference\"},"
                        + " urgency: if urgency = \"default\" then null else urgency,"
                        + " body: if details = null then null"
                        + " else {type: \"incident_body\", details: details},"
                        + " incident_key: incidentKey,"
                        + " priority: "
                        + reference("priorityId", "priority_reference")
                        + ", escalation_policy: "
                        + reference("escalationPolicyId", "escalation_policy_reference")
                        + ", assignments: "
                        + assignments())
                + "}"));
    properties.add(
        hidden(
            UPDATE_INCIDENT,
            "_body",
            "body",
            "={incident: "
                + withoutNulls(
                    "type: \"incident_reference\","
                        + " status: if status = \"unchanged\" then null else status,"
                        + " resolution: resolution,"
                        + " escalation_policy: "
                        + reference("escalationPolicyId", "escalation_policy_reference")
                        + ", assignments: "
                        + assignments())
                + "}"));
    properties.add(hidden(ADD_NOTE, "_body", "body", "={note: {content: note}}"));
    properties.add(
        hidden(
            POST_STATUS_UPDATE,
            "_body",
            "body",
            "=" + withoutNulls("message: message, subject: subject, html_message: htmlMessage")));
    properties.add(
        hidden(
            REQUEST_RESPONDERS,
            "_body",
            "body",
            "={requester_id: requesterId, message: message, responder_request_targets:"
                + " concatenate("
                + targets("responderUserIds", "user_reference")
                + ", "
                + targets("responderEscalationPolicyIds", "escalation_policy_reference")
                + ")}"));

    for (Operation operation : OPERATIONS) {
      String query =
          switch (operation.id()) {
            case LIST_INCIDENTS ->
                withoutNulls(
                    "date_range: if dateRange = \"all\" then \"all\" else null,"
                        + " incident_key: incidentKey, since: since, until: until,"
                        + " limit: limit, offset: offset");
            case LIST_ON_CALLS ->
                withoutNulls(
                    "since: since, until: until,"
                        + " earliest: if earliest = \"true\" then \"true\" else null,"
                        + " limit: limit, offset: offset");
            default -> "{}";
          };
      properties.add(hidden(operation.id(), "_$queryParameters", "queryParameters", "=" + query));
    }

    properties.add(
        hidden(
            LIST_INCIDENTS,
            "_$path",
            "operationPath",
            "=\"/incidents\" + " + listQuery(LIST_FILTERS.get(LIST_INCIDENTS))));
    properties.add(
        hidden(
            LIST_ON_CALLS,
            "_$path",
            "operationPath",
            "=\"/oncalls\" + " + listQuery(LIST_FILTERS.get(LIST_ON_CALLS))));
    return properties;
  }

  /**
   * The base URL and the URL. Without a credential, the region picks the base URL and the task
   * sends the full {@code url}. With a credential, the credential holds the base URL, so the task
   * sends only the operation path as {@code relativeUrl}, and the REST connector joins the two.
   * {@code url} is then mapped to null: the REST connector prefers it over the credential, so a
   * process variable named {@code url} would otherwise replace the credential's base URL. Without a
   * credential, {@code relativeUrl} is mapped to null: the REST connector validates it even when
   * {@code url} is set, so a process variable of that name could block the request.
   */
  private static List<Property> urlProperties() {
    return List.of(
        HiddenProperty.builder()
            .id("baseUrl")
            .group("url")
            .value("=if region = \"eu\" then \"" + EU_BASE_URL + "\" else \"" + US_BASE_URL + "\"")
            .binding(new ZeebeInput("baseUrl"))
            .condition(NO_CREDENTIAL)
            .build(),
        HiddenProperty.builder()
            .id("url")
            .group("url")
            .value("= baseUrl + operationPath")
            .binding(new ZeebeInput("url"))
            .condition(NO_CREDENTIAL)
            .build(),
        HiddenProperty.builder()
            .id("relativeUrlWithoutCredential")
            .group("url")
            .value("=null")
            .binding(new ZeebeInput("relativeUrl"))
            .condition(NO_CREDENTIAL)
            .build(),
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

  static String headers(String operation) {
    return "={\"Accept\": \""
        + ACCEPT
        + "\", \"Content-Type\": \""
        + CONTENT_TYPE
        + "\""
        + (FROM_OPERATIONS.contains(operation) ? ", \"From\": fromEmail" : "")
        + "}";
  }

  /**
   * The query string with the list filters, or an empty string. Each filter repeats once per value,
   * with the brackets of its name percent-encoded: they are not valid in a URI query as they are.
   * FEEL has no URL encoding function, so a chain of {@code replace} calls percent-encodes {@link
   * #URL_ESCAPED_CODE_POINTS} as UTF-8. The pairs of all filters are encoded by one chain, so the
   * template holds it once per operation. A null value is sent empty, such as {@code
   * schedule_ids%5B%5D=}: PagerDuty reads that as null, which for List on-calls adds the on-calls
   * of escalation rules that target users directly.
   */
  static String listQuery(List<ListFilter> filters) {
    String pairs =
        filters.stream()
            .map(filter ->
                "for v in (if "
                    + filter.input()
                    + " = null then [] else "
                    + filter.input()
                    + ") return ["
                    + feelString(URLEncoder.encode(filter.parameter(), StandardCharsets.UTF_8))
                    + ", v]")
            .collect(Collectors.joining(", "));
    return "{pairs: concatenate("
        + pairs
        + "), parameters: for p in pairs return p[1] + \"=\" + "
        + urlEncoded("(if p[2] = null then \"\" else string(p[2]))")
        + ", query: if parameters = [] then \"\" else \"?\" + string join(parameters, \"&\")"
        + "}.query";
  }

  private static String reference(String input, String type) {
    return "if " + input + " = null then null else {id: " + input + ", type: \"" + type + "\"}";
  }

  private static String assignments() {
    return "if assigneeIds = null or assigneeIds = [] then null"
        + " else for u in assigneeIds return {assignee: {id: u, type: \"user_reference\"}}";
  }

  private static String targets(String input, String type) {
    return "for t in (if "
        + input
        + " = null then [] else "
        + input
        + ") return {responder_request_target: {id: t, type: \""
        + type
        + "\"}}";
  }

  private static List<Integer> urlEscapedCodePoints() {
    Set<Integer> codePoints = new LinkedHashSet<>();
    // The percent sign comes first: the replacements below contain it.
    for (char c : "%&+#[]".toCharArray()) {
      codePoints.add((int) c);
    }
    int[][] rejectedByUriCreate = {
      {0x00, 0x20},
      {0x22, 0x22},
      {0x3C, 0x3C},
      {0x3E, 0x3E},
      {0x5C, 0x5C},
      {0x5E, 0x5E},
      {0x60, 0x60},
      {0x7B, 0x7D},
      {0x7F, 0xA0},
      {0x1680, 0x1680},
      {0x2000, 0x200A},
      {0x2028, 0x2029},
      {0x202F, 0x202F},
      {0x205F, 0x205F},
      {0x3000, 0x3000}
    };
    for (int[] range : rejectedByUriCreate) {
      for (int codePoint = range[0]; codePoint <= range[1]; codePoint++) {
        codePoints.add(codePoint);
      }
    }
    return List.copyOf(codePoints);
  }

  /**
   * A FEEL expression that percent-encodes {@link #URL_ESCAPED_CODE_POINTS} in {@code value} as
   * UTF-8. The regular expression names each code point as {@code \}{@code uXXXX}, so the
   * expression is plain ASCII: a raw control character would not be valid in the BPMN XML.
   */
  /**
   * Percent-encodes the characters that would end a path segment, start the query or fragment, or
   * climb out of the segment, so a value stays in its segment. {@code %} goes first, so the escapes
   * added after it are kept. Characters a URI cannot hold make the runtime reject the URL.
   */
  static String pathSegment(String value) {
    String expression = value;
    for (char c : new char[] {'%', '/', '?', '#', '.'}) {
      expression =
          "replace("
              + expression
              + ", "
              + feelString(String.format("\\u%04X", (int) c))
              + ", "
              + feelString(String.format("%%%02X", (int) c))
              + ")";
    }
    return expression;
  }

  private static String urlEncoded(String value) {
    String expression = value;
    for (int codePoint : URL_ESCAPED_CODE_POINTS) {
      StringBuilder encoded = new StringBuilder();
      for (byte b : new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8)) {
        encoded.append(String.format("%%%02X", b & 0xFF));
      }
      expression =
          "replace("
              + expression
              + ", "
              + feelString(String.format("\\u%04X", codePoint))
              + ", "
              + feelString(encoded.toString())
              + ")";
    }
    return expression;
  }

  private static String feelString(String value) {
    return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
  }

  private static String withoutNulls(String entries) {
    return "context(get entries({" + entries + "})[value != null])";
  }

  private static Property hidden(String operation, String suffix, String input, String value) {
    return HiddenProperty.builder()
        .id(operation + suffix)
        .group("parameters")
        .value(value)
        .binding(new ZeebeInput(input))
        .condition(new Equals(OPERATION_PROPERTY_ID, operation))
        .build();
  }

  private static List<Property> paging(String operation) {
    return List.of(
        field(
                operation,
                "limit",
                "Limit",
                "Optional number of results per page, up to 100. Defaults to 25.")
            .placeholder("25")
            .build(),
        field(
                operation,
                "offset",
                "Offset",
                "Optional number of results to skip. For the next page, add the limit while the"
                    + " response's <code>more</code> is true.")
            .placeholder("0")
            .build());
  }

  private static Property dateTime(String operation, String name, String label, String tooltip) {
    return field(
            operation,
            name,
            label,
            tooltip + " An ISO 8601 date and time, such as 2026-12-01T09:00:00Z.")
        .placeholder("2026-12-01T09:00:00Z")
        .build();
  }

  /** A required ID field. */
  private static Property id(
      String operation, String name, String label, String tooltip, String placeholder) {
    return field(operation, name, label, tooltip)
        .placeholder(placeholder)
        .constraints(PropertyConstraints.builder().notEmpty(true).pattern(ID_PATTERN).build())
        .build();
  }

  /** A FEEL list field. */
  private static Property list(
      String operation, String name, String label, String tooltip, String placeholder) {
    return StringProperty.builder()
        .id(operation + "_" + name)
        .label(label)
        .tooltip(tooltip)
        .placeholder(placeholder)
        .group("parameters")
        .binding(new ZeebeInput(name))
        .feel(FeelMode.required)
        .optional(false)
        .condition(new Equals(OPERATION_PROPERTY_ID, operation))
        .build();
  }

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
   * A list filter that PagerDuty expects as a repeated query parameter.
   *
   * @param parameter the query parameter, such as {@code statuses[]}
   * @param input the input that holds the FEEL list
   */
  record ListFilter(String parameter, String input) {}
}
