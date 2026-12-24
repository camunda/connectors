/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.incidentio;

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
 * Generates the incident.io element template from incident.io's published OpenAPI spec.
 *
 * <p>The connector is template-only: it runs as {@code io.camunda:http-json:1} and has no runtime
 * code. The template is built in three steps:
 *
 * <ol>
 *   <li>{@code incident-io-openapi.json} is a pinned, trimmed copy of the operations below from
 *       incident.io's spec (see {@link RefreshOpenApiSpec}). {@code
 *       incident-io-openapi-overlay.json} applies Camunda's spec changes as an OpenAPI Overlay:
 *       readable operation IDs.
 *   <li>The OpenAPI generator (congen's {@code openapi-outbound}) turns the curated operations into
 *       an element template.
 *   <li>{@link #curate(ElementTemplate)} fixes what the raw output gets wrong for incident.io.
 * </ol>
 *
 * <p>Run manually after changing the spec, the overlay or this class, and commit the regenerated
 * {@code element-templates/incident-io-connector.json}: {@code mvn -pl connectors/incident-io
 * test-compile exec:java -Dexec.mainClass=io.camunda.connector.incidentio.GenerateElementTemplate
 * -Dexec.classpathScope=test}
 */
public class GenerateElementTemplate {

  static final String CREATE_INCIDENT = "create-incident";
  static final String GET_INCIDENT = "get-incident";
  static final String LIST_INCIDENTS = "list-incidents";
  static final String UPDATE_INCIDENT = "update-incident";
  static final String POST_INCIDENT_UPDATE = "post-incident-update";
  static final String ATTACH_RESOURCE = "attach-resource";
  static final String CREATE_ESCALATION = "create-escalation";
  static final String GET_ESCALATION = "get-escalation";
  static final String CREATE_FOLLOW_UP = "create-follow-up";
  static final String FIND_USERS = "find-users";
  static final String LIST_SEVERITIES = "list-severities";
  static final String LIST_INCIDENT_STATUSES = "list-incident-statuses";

  /**
   * The curated operations, in the order the operation dropdown lists them. Up to 20 is a ceiling,
   * not a target: an operation is listed only if processes use it.
   */
  static final List<Operation> OPERATIONS =
      List.of(
          new Operation(
              CREATE_INCIDENT,
              "Incidents V2#Create",
              "Create incident",
              "Declare an incident in incident.io",
              List.of("create incident", "declare incident", "report incident", "outage")),
          new Operation(
              GET_INCIDENT,
              "Incidents V2#Show",
              "Get incident",
              "Read an incident.io incident, for example to branch on its status or severity",
              List.of("get incident", "read incident", "incident status", "incident severity")),
          new Operation(
              LIST_INCIDENTS,
              "Incidents V2#List",
              "List incidents",
              "Find incident.io incidents by status, severity or date",
              List.of("list incidents", "find incidents", "open incidents", "search", "filter")),
          new Operation(
              UPDATE_INCIDENT,
              "Incidents V2#Edit",
              "Update incident",
              "Change the severity, status or other fields of an incident.io incident",
              List.of("update incident", "edit incident", "change severity", "close incident")),
          new Operation(
              POST_INCIDENT_UPDATE,
              "Incident Updates V2#Create",
              "Post incident update",
              "Share progress on an incident.io incident, optionally with a new status or severity",
              List.of("incident update", "share progress", "status update", "message")),
          new Operation(
              ATTACH_RESOURCE,
              "Incident Attachments V1#Create",
              "Attach external resource",
              "Link a ticket, pull request or URL to an incident.io incident",
              List.of("attachment", "attach link", "link ticket", "pull request", "URL")),
          new Operation(
              CREATE_ESCALATION,
              "Escalations V3#Create",
              "Create escalation",
              "Page on-call responders with incident.io",
              List.of("escalate", "page", "on-call", "responders", "alert")),
          new Operation(
              GET_ESCALATION,
              "Escalations V3#Show",
              "Get escalation",
              "Check whether an incident.io page was acknowledged",
              List.of("get escalation", "escalation status", "acknowledged", "on-call")),
          new Operation(
              CREATE_FOLLOW_UP,
              "Follow-ups V3#Create",
              "Create follow-up",
              "Record work to do after an incident.io incident",
              List.of("follow-up", "action item", "post-incident", "task")),
          new Operation(
              FIND_USERS,
              "Users V2#List",
              "Find users",
              "Turn an email address into an incident.io user ID",
              List.of("find user", "user ID", "email", "lookup")),
          new Operation(
              LIST_SEVERITIES,
              "Severities V1#List",
              "List severities",
              "Turn an incident.io severity name into its ID",
              List.of("severities", "severity ID", "lookup")),
          new Operation(
              LIST_INCIDENT_STATUSES,
              "Incident Statuses V1#List",
              "List incident statuses",
              "Turn an incident.io status name into its ID",
              List.of("statuses", "status ID", "lookup")));

  static final Set<String> OPERATION_IDS =
      OPERATIONS.stream().map(Operation::id).collect(Collectors.toCollection(LinkedHashSet::new));

  /** The operation IDs in incident.io's own spec. The overlay replaces them. */
  static final Set<String> SPEC_OPERATION_IDS =
      OPERATIONS.stream()
          .map(Operation::specId)
          .collect(Collectors.toCollection(LinkedHashSet::new));

  /**
   * The operations that create something and take no idempotency key, so a repeated request may
   * create a duplicate.
   */
  static final List<String> NOT_IDEMPOTENT = List.of(ATTACH_RESOURCE, CREATE_FOLLOW_UP);

  static final String TEMPLATE_ID = "io.camunda.connectors.IncidentIo.v1";
  static final long TEMPLATE_VERSION = 1L;

  static final String CREDENTIAL_ID = "io.camunda.connectors:incident-io-authentication:1";
  static final String CREDENTIAL_CHOOSER_ID = "serviceAuthenticationConfiguration";

  /**
   * The REST connector's credential input, which takes precedence over all other authentication.
   */
  static final String REST_CREDENTIAL_INPUT = "authenticationConfiguration";

  static final String BASE_URL = "https://api.incident.io";

  static final String ARBITRARY_URL = "arbitrary_url";

  /** The attachment types of the spec with the labels of the dropdown, the plain link first. */
  static final List<DropdownChoice> RESOURCE_TYPES =
      List.of(
          new DropdownChoice("Any URL", ARBITRARY_URL),
          new DropdownChoice("Atlassian Statuspage incident", "atlassian_statuspage_incident"),
          new DropdownChoice("Datadog monitor alert", "datadog_monitor_alert"),
          new DropdownChoice("GitHub pull request", "github_pull_request"),
          new DropdownChoice("GitLab merge request", "gitlab_merge_request"),
          new DropdownChoice("Google Calendar event", "google_calendar_event"),
          new DropdownChoice("Jira issue", "jira_issue"),
          new DropdownChoice("Jira Service Management alert", "jsm_alert"),
          new DropdownChoice("Opsgenie alert", "opsgenie_alert"),
          new DropdownChoice("Outlook Calendar event", "outlook_calendar_event"),
          new DropdownChoice("PagerDuty incident", "pager_duty_incident"),
          new DropdownChoice("Pylon issue", "pylon_issue"),
          new DropdownChoice("Salesforce case", "salesforce_case"),
          new DropdownChoice("Sentry issue", "sentry_issue"),
          new DropdownChoice("Slack file", "slack_file"),
          new DropdownChoice("Statuspage incident", "statuspage_incident"),
          new DropdownChoice("Zendesk ticket", "zendesk_ticket"));

  /**
   * The code points that a filter value in the query string must not contain as they are, {@code %}
   * first: the query syntax characters {@code % & + #}, the brackets, and every code point that
   * {@link java.net.URI#create(String)} rejects in a query. The runtime's host validation parses
   * the URL with it before the request, and rejects the whole URL as an unknown host when it holds
   * a raw space, for example. {@code GenerateElementTemplateTest} checks the list against {@code
   * URI.create} for every code point.
   */
  static final List<Integer> URL_ESCAPED_CODE_POINTS = urlEscapedCodePoints();

  /**
   * The path of List incidents with its query string. A filter repeats once per value and has an
   * operator in brackets in its name, for example {@code status[one_of]=<id>}. The REST connector's
   * query parameter map cannot repeat a parameter, so the whole query string is part of the path,
   * with the brackets encoded. {@code filter_mode=all} is incident.io's default. Sending it always
   * means that every other parameter can start with {@code &}, and none is sent when it is empty.
   *
   * <p>{@code flatten([x])} accepts a list and a single value alike. An empty field sets no filter.
   * A list that is empty or holds null comes from a lookup that found nothing. It fails the task,
   * because dropping the filter would return all incidents.
   */
  static final String LIST_INCIDENTS_PATH =
      "=if some f in [statusIds, statusCategories, severityIds] satisfies f != null and"
          + " (flatten([f]) = [] or list contains(flatten([f]), null)) then "
          + failure(
              "List incidents: a status, status category or severity filter is an empty list or"
                  + " contains null. Leave the field empty to not filter by it")
          + " else \"/v2/incidents?filter_mode=all\" + string join(for p in concatenate("
          + String.join(
              ", ",
              queryPairs("status%5Bone_of%5D", "statusIds"),
              queryPairs("status_category%5Bone_of%5D", "statusCategories"),
              queryPairs("severity%5Bone_of%5D", "severityIds"),
              queryPairs("created_at%5Bgte%5D", "createdFrom"),
              queryPairs("created_at%5Blte%5D", "createdTo"),
              queryPairs("page_size", "pageSize"),
              queryPairs("after", "after"))
          + ") return \"&\" + p.name + \"=\" + "
          + urlEncoded("string(p.value)")
          + ")";

  private static final String OPERATION_PROPERTY_ID = "operationId";
  private static final String RESOURCE_TYPE_PROPERTY_ID = ATTACH_RESOURCE + "_resourceType";
  private static final String REFERENCE_TYPE_PROPERTY_ID = ATTACH_RESOURCE + "_referenceType";
  private static final String TARGET_PROPERTY_ID = CREATE_ESCALATION + "_escalationTarget";

  private static final String DOCUMENTATION_URL =
      "https://docs.camunda.io/docs/8.11/components/connectors/out-of-the-box-connectors/incident-io/";

  private static final PropertyCondition NO_CREDENTIAL = new IsEmpty(CREDENTIAL_CHOOSER_ID, true);

  private static final String API_KEY_TOOLTIP =
      "An incident.io <a href='https://app.incident.io/settings/api-keys' target='_blank'>API"
          + " key</a>. Each key has its own permissions, chosen when it is created, and it needs"
          + " those of every operation you use. For example, <b>Update incident</b> needs"
          + " <code>incidents.view</code> and one scope per property it changes, such as"
          + " <code>incidents.update_severity</code>.";

  private static final String ID_PLACEHOLDER = "01FDAG4SAP5TYPT98WGR2N7W91";

  private static final String INCIDENT_ID_TOOLTIP =
      "Full ID of the incident, not its number. <b>Create incident</b>, <b>Get incident</b> and"
          + " <b>List incidents</b> return it as <code>id</code>.";

  private static final String SEVERITY_NOTE =
      " Use <b>List severities</b> to turn a severity name into its ID.";

  private static final String STATUS_NOTE =
      " Use <b>List incident statuses</b> to turn a status name into its ID.";

  private static final String USER_NOTE =
      " Use <b>Find users</b> to turn an email address into a user ID.";

  private static final String CUSTOM_FIELDS_PLACEHOLDER =
      "[{custom_field_id: \"01FCNDV6P870EA6S7TK1DSYDG0\", values: [{value_text: string(orderId)}]}]";

  private static final String CUSTOM_FIELDS_TOOLTIP =
      "Optional custom field values as a FEEL list. The key inside <code>values</code> depends on"
          + " the type of the field: <code>value_text</code>, <code>value_link</code>,"
          + " <code>value_numeric</code>, <code>value_option_id</code> or"
          + " <code>value_catalog_entry_id</code>. An empty <code>values</code> list unsets the"
          + " field.";

  /** Labels, placeholders and tooltips of the path parameter, keyed by operation. */
  private static final Map<String, Parameter> PATH_PARAMETERS =
      Map.of(
          GET_INCIDENT,
          new Parameter(
              "Incident ID or number",
              "Full ID of the incident, or the number from its reference: 123 for INC-123."),
          UPDATE_INCIDENT,
          new Parameter("Incident ID", INCIDENT_ID_TOOLTIP),
          GET_ESCALATION,
          new Parameter(
              "Escalation ID",
              "ID of the escalation. <b>Create escalation</b> returns it as"
                  + " <code>escalation.id</code>. The <code>escalation.status</code> of the response"
                  + " is <code>acked</code> once someone has acknowledged the page."));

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
    return moduleRoot().resolve("element-templates").resolve("incident-io-connector.json");
  }

  static Path specPath() throws URISyntaxException {
    return moduleRoot().resolve("src/test/resources/incident-io-openapi.json");
  }

  static Path overlayPath() throws URISyntaxException {
    return moduleRoot().resolve("src/test/resources/incident-io-openapi-overlay.json");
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
            "incident.io Outbound Connector",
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
   * raw output gets wrong for incident.io and that an OpenAPI Overlay cannot fix:
   *
   * <ul>
   *   <li>Operation names: the raw dropdown shows {@code POST /v2/incidents}.
   *   <li>Base URL: the raw output asks for it. It is fixed and hidden.
   *   <li>Authentication: a reusable incident.io credential, with the API key entered on the task
   *       as the fallback. The REST connector's own credential input is mapped to null.
   *   <li>Parameters: the raw path and query parameters are prefilled with the spec's examples. The
   *       path parameters get labels, placeholders and help text. The query parameters of List
   *       incidents become fields for the common filters, see {@link #LIST_INCIDENTS_PATH}.
   *   <li>Request bodies: each operation gets named fields and a hidden body that leaves out the
   *       fields that are empty. Where incident.io accepts one of two fields, a dropdown picks it.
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
                PropertyGroup.builder().id("output").label("Output mapping").build(),
                PropertyGroup.builder().id("error").label("Error handling").build(),
                PropertyGroup.builder().id("retries").label("Retries").build()))
        .properties(authenticationProperties())
        // Zeebe applies input mappings in order. The derived properties read the fields, and the
        // URL
        // reads the base URL, so those come first within their groups.
        .properties(generated)
        .properties(inputProperties())
        .properties(derivedProperties())
        .name("incident.io Outbound Connector")
        .description("Declare, update and find incident.io incidents, and page on-call responders")
        .keywords(
            new String[] {
              "incident.io",
              "incident",
              "incident management",
              "on-call",
              "escalation",
              "page",
              "follow-up"
            })
        .category(ElementTemplateCategory.CONNECTORS)
        .documentationRef(DOCUMENTATION_URL)
        .engines(new Engines("^8.11"))
        .icon(
            ElementTemplateIcon.from(
                "incident-io-icon.svg", GenerateElementTemplate.class.getClassLoader()))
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
    if ("authentication".equals(property.getGroup())
        // Replaced by named fields and the hidden bodies.
        || "requestBody".equals(property.getGroup())) {
      return null;
    }
    if ("baseUrl".equals(id)) {
      // Fixed: incident.io has one API host. Hidden, so a process variable cannot replace it.
      return HiddenProperty.builder()
          .id("baseUrl")
          .group("url")
          .value(BASE_URL)
          .binding(new ZeebeInput("baseUrl"))
          .build();
    }
    if (id == null || !id.contains("_")) {
      return property;
    }
    String operation = operationOf(property);
    if (id.startsWith(operation + "_query_")) {
      return null;
    }
    if (id.equals(operation + "_$headers")) {
      return property.toBuilder().value("={}").build();
    }
    if (id.equals(operation + "_$queryParameters")) {
      // The one of Find users comes after the field it reads, see derivedProperties().
      return FIND_USERS.equals(operation) ? null : property.toBuilder().value("={}").build();
    }
    if (id.equals(operation + "_$path")) {
      return switch (operation) {
        // Replaced by paths that come after the fields they read, see derivedProperties().
        case LIST_INCIDENTS, FIND_USERS -> null;
        case GET_INCIDENT ->
            property.toBuilder()
                .value(pathWithId("\"/v2/incidents/\" + string(id)", "Incident ID"))
                .build();
        case UPDATE_INCIDENT ->
            property.toBuilder()
                .value(
                    pathWithId(
                        "\"/v2/incidents/\" + string(id) + \"/actions/edit\"", "Incident ID"))
                .build();
        case GET_ESCALATION ->
            property.toBuilder()
                .value(pathWithId("\"/v3/escalations/\" + string(id)", "Escalation ID"))
                .build();
        default -> property;
      };
    }
    if (id.equals(operation + "_path_id")) {
      Parameter parameter = PATH_PARAMETERS.get(operation);
      return property.toBuilder()
          .label(parameter.label())
          .tooltip(parameter.tooltip())
          .description(null)
          .value(null)
          .placeholder(ID_PLACEHOLDER)
          .build();
    }
    if (id.equals(operation + "_$method")) {
      return property;
    }
    throw new IllegalStateException("The generated property " + id + " is not curated");
  }

  /**
   * The path if the ID is safe to put into it. Otherwise the task fails before the request. An ID
   * from process data that is empty or holds {@code /}, {@code ..} or {@code ?} would call another
   * endpoint. {@code string(id)} is for incident numbers: text plus a number is null in FEEL.
   */
  private static String pathWithId(String path, String field) {
    return "=if matches(string(id), \"^[A-Za-z0-9_-]+$\") then "
        + path
        + " else "
        + failure(field + " is empty or has characters other than letters, digits, _ and -");
  }

  /**
   * A FEEL expression that always fails with the message. Zeebe then raises an incident with it on
   * the task while it applies the input mappings, before it creates a job.
   */
  private static String failure(String message) {
    return "assert(null, false, \"" + message + "\")";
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
                "Number of retries. Defaults to 0: incident.io has no idempotency key for this"
                    + " operation, so a repeated request may create a duplicate. Even with 0, the"
                    + " request is sent once more if incident.io answers 429 or 503.")
            .condition(new OneOf(OPERATION_PROPERTY_ID, NOT_IDEMPOTENT))
            .build());
  }

  /**
   * The reusable credential chooser, then the API key entered on the task as a fallback, hidden
   * once a credential is chosen.
   */
  private static List<Property> authenticationProperties() {
    return List.of(
        ConfigurationProperty.builder()
            .configurationTemplate(CREDENTIAL_ID)
            .id(CREDENTIAL_CHOOSER_ID)
            .label("Authentication credential")
            .tooltip("Choose a reusable incident.io credential, or enter an API key below.")
            // Not optional: an empty optional chooser creates no input mapping, so a process
            // variable named serviceAuthenticationConfiguration would replace the inline API key.
            // A non-optional chooser always maps its input, to null when no credential is chosen.
            .optional(false)
            .group("authentication")
            .binding(new ZeebeInput(CREDENTIAL_CHOOSER_ID))
            .build(),
        HiddenProperty.builder()
            .id("authentication.type")
            .group("authentication")
            .value("bearer")
            .binding(new ZeebeInput("authentication.type"))
            .condition(NO_CREDENTIAL)
            .build(),
        StringProperty.builder()
            .id("authentication.token")
            .label("API key")
            .tooltip(API_KEY_TOOLTIP)
            .group("authentication")
            .binding(new ZeebeInput("authentication.token"))
            .feel(FeelMode.optional)
            .constraints(required())
            .secret(true)
            .condition(NO_CREDENTIAL)
            .build(),
        // The REST connector's own credential input wins over the incident.io credential and the
        // inline API key. Map it to null, so a process variable of that name cannot send another
        // credential.
        HiddenProperty.builder()
            .id(REST_CREDENTIAL_INPUT)
            .group("authentication")
            .value("=null")
            .binding(new ZeebeInput(REST_CREDENTIAL_INPUT))
            .build());
  }

  /**
   * One credential type for incident.io only, so the chooser offers only incident.io credentials.
   * It fixes bearer authentication with a hidden constant and saves into {@code
   * ServiceAuthenticationConfiguration}, like the other single-service http-json connectors.
   * incident.io has one API host, so the credential holds no base URL.
   */
  static ConfigurationTemplate credentialType() {
    return new ConfigurationTemplate(
        CREDENTIAL_ID,
        "CREDENTIAL",
        1L,
        "incident.io Authentication",
        List.of(
            HiddenProperty.builder()
                .id("authentication.type")
                .group("authentication")
                .value("bearer")
                .binding(new ConfigurationTemplateProperty("authentication.type"))
                .build(),
            StringProperty.builder()
                .id("authentication.token")
                .label("API key")
                .tooltip(API_KEY_TOOLTIP)
                .group("authentication")
                .binding(new ConfigurationTemplateProperty("authentication.token"))
                .constraints(required())
                .secret(true)
                // Credential values are literals or secret references, never FEEL.
                .feel(FeelMode.disabled)
                .build()));
  }

  /**
   * The fields that the request bodies and the List incidents path read. None is optional in the
   * template's sense: an optional field left empty creates no input mapping, so the body would read
   * a process variable of the same name. A non-optional field always maps its input, to null when
   * it is empty.
   */
  private static List<Property> inputProperties() {
    List<Property> properties = new ArrayList<>();
    properties.addAll(createIncidentFields());
    properties.addAll(listIncidentsFields());
    properties.addAll(updateIncidentFields());
    properties.addAll(postIncidentUpdateFields());
    properties.addAll(attachResourceFields());
    properties.addAll(createEscalationFields());
    properties.addAll(createFollowUpFields());
    properties.add(
        text(
                FIND_USERS,
                "email",
                "Email",
                "Email address of the user. The response holds the match"
                    + " in the <code>users</code> list, which is empty if nobody has this address.")
            .placeholder("ada@example.com")
            .constraints(required())
            .build());
    return properties;
  }

  private static List<Property> createIncidentFields() {
    return List.of(
        idempotencyKey(CREATE_INCIDENT, "incident"),
        text(CREATE_INCIDENT, "name", "Name", "Short explanation of what is wrong.")
            .placeholder("Checkout is failing")
            .build(),
        multiline(CREATE_INCIDENT, "summary", "Summary", "Detailed description of the incident.")
            .build(),
        text(
                CREATE_INCIDENT,
                "severityId",
                "Severity ID",
                "Severity of the incident. incident.io rejects the request if the incident needs"
                    + " one and it is empty."
                    + SEVERITY_NOTE)
            .placeholder(ID_PLACEHOLDER)
            .build(),
        text(
                CREATE_INCIDENT,
                "incidentStatusId",
                "Status ID",
                "Optional status to create the incident in." + STATUS_NOTE)
            .placeholder(ID_PLACEHOLDER)
            .build(),
        text(
                CREATE_INCIDENT,
                "incidentTypeId",
                "Incident type ID",
                "Incident type to create the incident as, if your account uses incident types.")
            .placeholder(ID_PLACEHOLDER)
            .build(),
        dropdown(
                CREATE_INCIDENT,
                "visibility",
                "Visibility",
                "Public incidents are open to everyone in your workspace. Private incidents are"
                    + " invite-only.",
                new DropdownChoice("Public", "public"),
                new DropdownChoice("Private", "private"))
            .build(),
        dropdown(
                CREATE_INCIDENT,
                "mode",
                "Mode",
                "Use <b>Test</b> to try out a process. A retrospective incident is not announced"
                    + " in Slack.",
                new DropdownChoice("Standard", "standard"),
                new DropdownChoice("Retrospective", "retrospective"),
                new DropdownChoice("Test", "test"),
                new DropdownChoice("Tutorial", "tutorial"))
            .build(),
        feel(CREATE_INCIDENT, "customFieldEntries", "Custom fields", CUSTOM_FIELDS_TOOLTIP)
            .placeholder(CUSTOM_FIELDS_PLACEHOLDER)
            .build());
  }

  private static List<Property> listIncidentsFields() {
    String filterNote =
        " Leave empty for no filter. An expression that gives null sets no filter either, but the"
            + " task fails if the list is empty or holds null.";
    return List.of(
        feel(
                LIST_INCIDENTS,
                "statusCategories",
                "Status categories",
                "Return incidents in any of these categories, as a FEEL list: <code>triage</code>,"
                    + " <code>live</code> (shown as Active), <code>learning</code> (shown as"
                    + " Post-incident), <code>paused</code>, <code>closed</code>,"
                    + " <code>declined</code>, <code>canceled</code> or <code>merged</code>."
                    + filterNote)
            .placeholder("[\"triage\", \"live\"]")
            .build(),
        feel(
                LIST_INCIDENTS,
                "statusIds",
                "Status IDs",
                "Return incidents in any of these statuses, as a FEEL list."
                    + STATUS_NOTE
                    + filterNote)
            .placeholder("[\"" + ID_PLACEHOLDER + "\"]")
            .build(),
        feel(
                LIST_INCIDENTS,
                "severityIds",
                "Severity IDs",
                "Return incidents with any of these severities, as a FEEL list."
                    + SEVERITY_NOTE
                    + filterNote)
            .placeholder("[\"" + ID_PLACEHOLDER + "\"]")
            .build(),
        text(
                LIST_INCIDENTS,
                "createdFrom",
                "Created on or after",
                "Date as YYYY-MM-DD, or a FEEL date such as <code>today() -"
                    + " duration(\"P7D\")</code>.")
            .placeholder("2026-01-01")
            .build(),
        text(
                LIST_INCIDENTS,
                "createdTo",
                "Created on or before",
                "Date as YYYY-MM-DD, or a FEEL date. It stands for the start of that day: to include"
                    + " the whole day, use the next one, for example <code>today() +"
                    + " duration(\"P1D\")</code>.")
            .placeholder("2026-02-01")
            .build(),
        text(
                LIST_INCIDENTS,
                "pageSize",
                "Page size",
                "Number of incidents to return, from 1 to 250. The newest incidents come first."
                    + " Test and tutorial incidents are left out.")
            .placeholder("25")
            .build(),
        text(
                LIST_INCIDENTS,
                "after",
                "Start after",
                "Leave empty for the first page. For the next page, use the"
                    + " <code>pagination_meta.after</code> of the previous response.")
            .placeholder(ID_PLACEHOLDER)
            .build());
  }

  private static List<Property> updateIncidentFields() {
    return List.of(
        text(UPDATE_INCIDENT, "name", "Name", "New name. Leave empty to keep the current one.")
            .build(),
        multiline(
                UPDATE_INCIDENT,
                "summary",
                "Summary",
                "New summary. Leave empty to keep the current one.")
            .build(),
        text(
                UPDATE_INCIDENT,
                "severityId",
                "Severity ID",
                "New severity. Leave empty to keep the current one." + SEVERITY_NOTE)
            .placeholder(ID_PLACEHOLDER)
            .build(),
        text(
                UPDATE_INCIDENT,
                "incidentStatusId",
                "Status ID",
                "New status. Leave empty to keep the current one." + STATUS_NOTE)
            .placeholder(ID_PLACEHOLDER)
            .build(),
        feel(UPDATE_INCIDENT, "customFieldEntries", "Custom fields", CUSTOM_FIELDS_TOOLTIP)
            .placeholder(CUSTOM_FIELDS_PLACEHOLDER)
            .build(),
        dropdown(
                UPDATE_INCIDENT,
                "notifyIncidentChannel",
                "Notify incident channel",
                "Whether to tell responders about the change in the incident's Slack channel.",
                new DropdownChoice("Yes", "true"),
                new DropdownChoice("No", "false"))
            .build());
  }

  private static List<Property> postIncidentUpdateFields() {
    return List.of(
        incidentId(POST_INCIDENT_UPDATE),
        idempotencyKey(POST_INCIDENT_UPDATE, "update"),
        multiline(
                POST_INCIDENT_UPDATE,
                "message",
                "Message",
                "What to tell people, as Markdown. Set at least one of message, new status and new"
                    + " severity.")
            .build(),
        text(
                POST_INCIDENT_UPDATE,
                "toIncidentStatusId",
                "New status ID",
                "Move the incident to this status. Leave empty to keep the current one."
                    + STATUS_NOTE)
            .placeholder(ID_PLACEHOLDER)
            .build(),
        text(
                POST_INCIDENT_UPDATE,
                "toSeverityId",
                "New severity ID",
                "Change the incident to this severity. Leave empty to keep the current one."
                    + SEVERITY_NOTE)
            .placeholder(ID_PLACEHOLDER)
            .build());
  }

  private static List<Property> attachResourceFields() {
    PropertyCondition arbitraryUrl =
        allOf(ATTACH_RESOURCE, new Equals(RESOURCE_TYPE_PROPERTY_ID, ARBITRARY_URL));
    PropertyCondition integration =
        allOf(
            ATTACH_RESOURCE,
            new OneOf(
                RESOURCE_TYPE_PROPERTY_ID,
                RESOURCE_TYPES.stream()
                    .map(DropdownChoice::value)
                    .filter(type -> !ARBITRARY_URL.equals(type))
                    .toList()));
    return List.of(
        incidentId(ATTACH_RESOURCE),
        dropdown(
                ATTACH_RESOURCE,
                "resourceType",
                "Resource type",
                "What to attach. Every type except <b>Any URL</b> needs the matching integration"
                    + " to be installed in incident.io.",
                RESOURCE_TYPES.toArray(DropdownChoice[]::new))
            .build(),
        text(ATTACH_RESOURCE, "resourceUrl", "URL", "The link to attach.")
            .placeholder("https://example.com/orders/123")
            .constraints(required())
            .condition(arbitraryUrl)
            .build(),
        text(ATTACH_RESOURCE, "title", "Title", "Optional title to show for the link.")
            .condition(arbitraryUrl)
            .build(),
        text(
                ATTACH_RESOURCE,
                "emoji",
                "Emoji",
                "Optional emoji to show for the link: its shortcode without colons.")
            .placeholder("rocket")
            .condition(arbitraryUrl)
            .build(),
        dropdown(
                ATTACH_RESOURCE,
                "referenceType",
                "Identify by",
                "incident.io finds the resource by its URL or by its ID in the external system.",
                new DropdownChoice("URL", "url"),
                new DropdownChoice("External ID", "external_id"))
            .condition(integration)
            .build(),
        text(ATTACH_RESOURCE, "resourceUrl", "Resource URL", "URL of the resource.")
            .id(ATTACH_RESOURCE + "_integrationUrl")
            .placeholder("https://github.com/company/repo/pull/123")
            .constraints(required())
            .condition(allOf(ATTACH_RESOURCE, new Equals(REFERENCE_TYPE_PROPERTY_ID, "url")))
            .build(),
        text(
                ATTACH_RESOURCE,
                "externalId",
                "External ID",
                "ID of the resource in the external system.")
            .constraints(required())
            .condition(
                allOf(ATTACH_RESOURCE, new Equals(REFERENCE_TYPE_PROPERTY_ID, "external_id")))
            .build());
  }

  private static List<Property> createEscalationFields() {
    return List.of(
        idempotencyKey(CREATE_ESCALATION, "page"),
        text(
                CREATE_ESCALATION,
                "title",
                "Title",
                "Title of the escalation. Every notification includes it.")
            .placeholder("Checkout is failing")
            .constraints(required())
            .build(),
        multiline(
                CREATE_ESCALATION,
                "description",
                "Description",
                "Additional details about the escalation.")
            .build(),
        dropdown(
                CREATE_ESCALATION,
                "escalationTarget",
                "Escalate to",
                "Page people according to an escalation path, or page specific users directly.",
                new DropdownChoice("Escalation path", "escalation_path"),
                new DropdownChoice("Users", "users"))
            .build(),
        text(
                CREATE_ESCALATION,
                "escalationPathId",
                "Escalation path ID",
                "ID of the escalation path to follow.")
            .placeholder(ID_PLACEHOLDER)
            .constraints(required())
            .condition(allOf(CREATE_ESCALATION, new Equals(TARGET_PROPERTY_ID, "escalation_path")))
            .build(),
        feel(
                CREATE_ESCALATION,
                "userIds",
                "User IDs",
                "IDs of the users to page, as a FEEL list." + USER_NOTE)
            .placeholder("[\"" + ID_PLACEHOLDER + "\"]")
            .constraints(required())
            .condition(allOf(CREATE_ESCALATION, new Equals(TARGET_PROPERTY_ID, "users")))
            .build(),
        text(
                CREATE_ESCALATION,
                "incidentId",
                "Incident ID",
                "Optional incident to link to the escalation. " + INCIDENT_ID_TOOLTIP)
            .placeholder(ID_PLACEHOLDER)
            .build(),
        text(
                CREATE_ESCALATION,
                "urgencyId",
                "Urgency ID",
                "Urgency to page at. Leave empty for the most urgent one.")
            .placeholder(ID_PLACEHOLDER)
            .build());
  }

  private static List<Property> createFollowUpFields() {
    return List.of(
        incidentId(CREATE_FOLLOW_UP),
        text(CREATE_FOLLOW_UP, "title", "Title", "Title of the follow-up.")
            .placeholder("Add an alert for failed payments")
            .constraints(required())
            .build(),
        multiline(
                CREATE_FOLLOW_UP,
                "description",
                "Description",
                "Description of the follow-up, as Markdown.")
            .build(),
        text(
                CREATE_FOLLOW_UP,
                "assigneeId",
                "Assignee user ID",
                "User to assign the follow-up to." + USER_NOTE)
            .placeholder(ID_PLACEHOLDER)
            .build(),
        text(
                CREATE_FOLLOW_UP,
                "priorityId",
                "Priority ID",
                "ID of the follow-up priority, if your account uses priorities.")
            .placeholder(ID_PLACEHOLDER)
            .build());
  }

  /**
   * The hidden inputs that read the fields: the List incidents path, the Find users request and the
   * request bodies. Empty fields are left out of the body instead of being sent as null.
   *
   * <p>A field that its dropdown hides creates no input mapping, so its name would resolve to a
   * process variable. The bodies therefore read such a field only in the branch in which it is
   * shown.
   */
  private static List<Property> derivedProperties() {
    return List.of(
        hidden(LIST_INCIDENTS, "_$path", "operationPath", LIST_INCIDENTS_PATH),
        // Without an address, incident.io could return all users.
        hidden(
            FIND_USERS,
            "_$path",
            "operationPath",
            "=if string length(email) > 0 then \"/v2/users\" else "
                + failure("Find users needs an email address")),
        hidden(FIND_USERS, "_$queryParameters", "queryParameters", "={email: email}"),
        body(
            CREATE_INCIDENT,
            "="
                + withoutNulls(
                    "idempotency_key: string(idempotencyKey), name: name, summary: summary,"
                        + " severity_id: severityId, incident_status_id: incidentStatusId,"
                        + " incident_type_id: incidentTypeId, visibility: visibility, mode: mode,"
                        + " custom_field_entries: customFieldEntries")),
        body(
            UPDATE_INCIDENT,
            "={incident: "
                + withoutNulls(
                    "name: name, summary: summary, severity_id: severityId,"
                        + " incident_status_id: incidentStatusId,"
                        + " custom_field_entries: customFieldEntries")
                + ", notify_incident_channel: notifyIncidentChannel = \"true\"}"),
        body(
            POST_INCIDENT_UPDATE,
            "="
                + withoutNulls(
                    "incident_id: incidentId, idempotency_key: string(idempotencyKey),"
                        + " message: message, to_incident_status_id: toIncidentStatusId,"
                        + " to_severity_id: toSeverityId")),
        body(
            ATTACH_RESOURCE,
            "={incident_id: incidentId, resource: if resourceType = \""
                + ARBITRARY_URL
                + "\" then "
                + withoutNulls(
                    "resource_type: resourceType, url: resourceUrl, title: title, emoji: emoji")
                + " else if referenceType = \"url\" then"
                + " {resource_type: resourceType, url: resourceUrl}"
                + " else {resource_type: resourceType, external_id: string(externalId)}}"),
        body(
            CREATE_ESCALATION,
            "="
                + withoutNulls(
                    "idempotency_key: string(idempotencyKey), title: title,"
                        + " description: description, escalation_path_id: if escalationTarget ="
                        + " \"escalation_path\" then escalationPathId else null, user_ids: if"
                        + " escalationTarget = \"users\" then flatten([userIds]) else null,"
                        + " incident_id: incidentId, urgency_id: urgencyId")),
        body(
            CREATE_FOLLOW_UP,
            "="
                + withoutNulls(
                    "incident_id: incidentId, title: title, description: description,"
                        + " assignee_id: assigneeId, follow_up_priority_option_id: priorityId")));
  }

  private static String withoutNulls(String entries) {
    return "context(get entries({" + entries + "})[value != null])";
  }

  /** A FEEL list with one name and value per query parameter to send for the field. */
  private static String queryPairs(String parameter, String field) {
    return "for v in flatten(["
        + field
        + "])[item != null] return {name: \""
        + parameter
        + "\", value: v}";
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
   * UTF-8: FEEL has no URL encoding function. The regular expression names each code point as
   * {@code \}{@code uXXXX}, so the expression is plain ASCII: a raw control character would not be
   * valid in the BPMN XML.
   */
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

  private static Property body(String operation, String value) {
    return hidden(operation, "_body", "body", value);
  }

  private static Property hidden(String operation, String idSuffix, String input, String value) {
    return HiddenProperty.builder()
        .id(operation + idSuffix)
        .group("parameters")
        .value(value)
        .binding(new ZeebeInput(input))
        .condition(new Equals(OPERATION_PROPERTY_ID, operation))
        .build();
  }

  private static Property incidentId(String operation) {
    return text(operation, "incidentId", "Incident ID", INCIDENT_ID_TOOLTIP)
        .placeholder(ID_PLACEHOLDER)
        .constraints(required())
        .build();
  }

  /** FEEL only: a constant key would make every process instance after the first a duplicate. */
  private static Property idempotencyKey(String operation, String prefix) {
    return feel(
            operation,
            "idempotencyKey",
            "Idempotency key",
            "incident.io drops a request whose key it has already seen, so a retry creates no"
                + " duplicate. Build the key from a business key that stays the same across"
                + " retries, such as an order ID. A random value would defeat it.")
        .placeholder("\"" + prefix + "-\" + string(orderId)")
        .constraints(required())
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
        .condition(new Equals(OPERATION_PROPERTY_ID, operation));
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
        .condition(new Equals(OPERATION_PROPERTY_ID, operation));
    return builder;
  }

  /** A field that only takes a FEEL expression, for lists and the idempotency key. */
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
        .condition(new Equals(OPERATION_PROPERTY_ID, operation));
    return builder;
  }

  private static PropertyCondition allOf(String operation, PropertyCondition condition) {
    return new AllMatch(new Equals(OPERATION_PROPERTY_ID, operation), condition);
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
   * @param specId the operationId in incident.io's spec
   * @param name the dropdown and step name
   * @param description the step description
   * @param keywords step search keywords
   */
  record Operation(
      String id, String specId, String name, String description, List<String> keywords) {}

  /**
   * Curation of a generated path parameter.
   *
   * @param label the field label
   * @param tooltip the tooltip
   */
  record Parameter(String label, String tooltip) {}
}
