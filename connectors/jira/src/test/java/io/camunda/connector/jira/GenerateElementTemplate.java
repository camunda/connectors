/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.jira;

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
 * Generates the Jira Cloud element template from Atlassian's published OpenAPI spec.
 *
 * <p>The connector is template-only: it runs as {@code io.camunda:http-json:1} and has no runtime
 * code. The template is built in three steps:
 *
 * <ol>
 *   <li>{@code jira-openapi.json} is a pinned, trimmed copy of the operations below from
 *       Atlassian's spec for the Jira Cloud platform REST API v3 (see {@link RefreshOpenApiSpec}).
 *       {@code jira-openapi-overlay.json} applies Camunda's spec changes as an OpenAPI Overlay.
 *   <li>The OpenAPI generator (congen's {@code openapi-outbound}) turns the curated operations into
 *       an element template.
 *   <li>{@link #curate(ElementTemplate)} fixes what the raw output gets wrong for Jira.
 * </ol>
 *
 * <p>Run manually after changing the spec, the overlay or this class, and commit the regenerated
 * {@code element-templates/jira-connector.json}: {@code mvn -pl connectors/jira test-compile
 * exec:java -Dexec.mainClass=io.camunda.connector.jira.GenerateElementTemplate
 * -Dexec.classpathScope=test}
 */
public class GenerateElementTemplate {

  static final String CREATE_ISSUE = "create-issue";
  static final String GET_ISSUE = "get-issue";
  static final String EDIT_ISSUE = "edit-issue";
  static final String SEARCH_ISSUES = "search-issues";
  static final String ADD_COMMENT = "add-comment";
  static final String GET_TRANSITIONS = "get-transitions";
  static final String TRANSITION_ISSUE = "transition-issue";
  static final String ASSIGN_ISSUE = "assign-issue";
  static final String LINK_ISSUES = "link-issues";
  static final String FIND_USERS = "find-users";

  /**
   * The curated operations, in the order the operation dropdown lists them. Up to 20 is a ceiling,
   * not a target: an operation is listed only if processes use it.
   */
  static final List<Operation> OPERATIONS =
      List.of(
          new Operation(
              CREATE_ISSUE,
              "createIssue",
              "Create issue",
              "Open an issue in a Jira project",
              List.of("create issue", "create ticket", "open issue", "task", "bug", "incident")),
          new Operation(
              GET_ISSUE,
              "getIssue",
              "Get issue",
              "Read a Jira issue, for example to branch on its status",
              List.of("get issue", "read issue", "issue status", "show issue")),
          new Operation(
              EDIT_ISSUE,
              "editIssue",
              "Edit issue",
              "Change the summary, description, labels or other fields of a Jira issue",
              List.of("edit issue", "update issue", "change issue", "set field", "labels")),
          new Operation(
              SEARCH_ISSUES,
              "searchAndReconsileIssuesUsingJqlPost",
              "Search issues (JQL)",
              "Find Jira issues by project, status, label or any other field",
              List.of("search issues", "find issue", "JQL", "query", "filter")),
          new Operation(
              ADD_COMMENT,
              "addComment",
              "Add comment",
              "Add a comment to a Jira issue",
              List.of("add comment", "comment", "note", "reply")),
          new Operation(
              GET_TRANSITIONS,
              "getTransitions",
              "Get transitions",
              "Find the ID of the transition that moves a Jira issue to a status",
              List.of("get transitions", "transition ID", "workflow", "next status")),
          new Operation(
              TRANSITION_ISSUE,
              "doTransition",
              "Transition issue",
              "Move a Jira issue to another status of its workflow",
              List.of(
                  "transition issue",
                  "change status",
                  "move issue",
                  "close issue",
                  "resolve issue")),
          new Operation(
              ASSIGN_ISSUE,
              "assignIssue",
              "Assign issue",
              "Hand a Jira issue to a person, or remove its assignee",
              List.of("assign issue", "assignee", "unassign", "hand over")),
          new Operation(
              LINK_ISSUES,
              "linkIssues",
              "Link issues",
              "Relate two Jira issues, for example a change and its incident",
              List.of("link issues", "issue link", "relate", "blocks", "duplicate")),
          new Operation(
              FIND_USERS,
              "findUsers",
              "Find users",
              "Find the account ID of a Jira user by name or email address",
              List.of("find users", "search users", "account ID", "lookup", "email")));

  static final Set<String> OPERATION_IDS =
      OPERATIONS.stream().map(Operation::id).collect(Collectors.toCollection(LinkedHashSet::new));

  /** The operation IDs in Atlassian's spec. The overlay replaces them. */
  static final Set<String> SPEC_OPERATION_IDS =
      OPERATIONS.stream()
          .map(Operation::specId)
          .collect(Collectors.toCollection(LinkedHashSet::new));

  /** The operations for which a repeated request may write twice. */
  static final List<String> NOT_IDEMPOTENT =
      List.of(CREATE_ISSUE, ADD_COMMENT, TRANSITION_ISSUE, LINK_ISSUES);

  /** The operations that send a request body. */
  static final List<String> WITH_BODY =
      List.of(
          CREATE_ISSUE,
          EDIT_ISSUE,
          SEARCH_ISSUES,
          ADD_COMMENT,
          TRANSITION_ISSUE,
          ASSIGN_ISSUE,
          LINK_ISSUES);

  static final String TEMPLATE_ID = "io.camunda.connectors.Jira.v1";
  static final long TEMPLATE_VERSION = 1L;

  static final String CREDENTIAL_ID = "io.camunda.connectors:jira-authentication:1";
  static final String CREDENTIAL_CHOOSER_ID = "serviceAuthenticationConfiguration";

  /**
   * The REST connector's credential input, which takes precedence over all other authentication.
   */
  static final String REST_CREDENTIAL_INPUT = "authenticationConfiguration";

  /** The fields that Search issues returns. Without a list, Jira only returns the issue IDs. */
  static final String DEFAULT_SEARCH_FIELDS = "summary,status,assignee,priority";

  private static final String OPERATION_PROPERTY_ID = "operationId";
  private static final String ASSIGN_TO_PROPERTY_ID = ASSIGN_ISSUE + "_assignTo";

  private static final String DOCUMENTATION_URL =
      "https://docs.camunda.io/docs/8.11/components/connectors/out-of-the-box-connectors/jira/";

  private static final PropertyCondition NO_CREDENTIAL = new IsEmpty(CREDENTIAL_CHOOSER_ID, true);
  private static final PropertyCondition CREDENTIAL_CHOSEN =
      new IsEmpty(CREDENTIAL_CHOOSER_ID, false);

  /**
   * The URL of a Jira site, or the URL that scoped API tokens need: {@code
   * https://api.atlassian.com/ex/jira/<cloudId>}. No other path, query or fragment, because the
   * operation path is appended.
   */
  private static final String SITE_URL_PATTERN = "https://[A-Za-z0-9.-]+(/ex/jira/[A-Za-z0-9-]+)?";

  /**
   * A whole {@code camunda.secrets.<name>} reference, the only secret syntax the runtime resolves
   * in a credential. The site URL of a task cannot be one: the engine only replaces a reference in
   * the input that names it, and the request URL is another input that reads the site URL.
   */
  private static final String SECRET_REFERENCE_PATTERN = "camunda\\.secrets\\.[A-Za-z0-9_-]+";

  /** An issue ID or key. Nothing else may go into a path. */
  private static final String ISSUE_PATTERN = "^[A-Za-z0-9_-]+$";

  /**
   * A whole connector secret reference, which the runtime resolves in the inputs of a task. Its
   * name may have any character but whitespace, as in the runtime, and no braces, so that this
   * matches a single reference only.
   */
  private static final String CONNECTOR_SECRET_PATTERN = "[{][{]\\s*secrets[.][^\\s{}]+\\s*[}][}]";

  private static final String SITE_URL_PLACEHOLDER = "https://acme.atlassian.net";

  private static final String SITE_URL_TOOLTIP =
      "The URL of your Jira Cloud site, without a trailing slash. For an API token with scopes, use"
          + " <code>https://api.atlassian.com/ex/jira/&lt;cloudId&gt;</code> instead. Find the cloud"
          + " ID at <code>https://acme.atlassian.net/_edge/tenant_info</code>.";

  private static final String EMAIL_TOOLTIP =
      "Email address of the Atlassian account that the API token belongs to. Jira records every"
          + " change as this user, and the user's permissions apply.";

  private static final String API_TOKEN_TOOLTIP =
      "Create it in your Atlassian account settings under <a"
          + " href='https://id.atlassian.com/manage-profile/security/api-tokens'"
          + " target='_blank'>API tokens</a>. It expires after at most one year, and then every"
          + " task fails with <code>401</code>. A token with scopes needs"
          + " <code>read:jira-work</code>, <code>write:jira-work</code> and"
          + " <code>read:jira-user</code>.";

  private static final String ISSUE_PLACEHOLDER = "PROJ-123";

  private static final String KEEP_NOTE = " Leave empty to keep the current one.";

  private static final String ADF_LINK =
      "<a href='https://developer.atlassian.com/cloud/jira/platform/apis/document/structure/'"
          + " target='_blank'>Atlassian Document Format</a>";

  private static final String ADF_PLACEHOLDER =
      "{type: \"doc\", version: 1, content: [{type: \"paragraph\", content: [{type: \"text\","
          + " text: \"Approved\", marks: [{type: \"strong\"}]}]}]}";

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
    return moduleRoot().resolve("element-templates").resolve("jira-connector.json");
  }

  static Path specPath() throws URISyntaxException {
    return moduleRoot().resolve("src/test/resources/jira-openapi.json");
  }

  static Path overlayPath() throws URISyntaxException {
    return moduleRoot().resolve("src/test/resources/jira-openapi-overlay.json");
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
            "Jira Cloud Outbound Connector",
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
   * raw output gets wrong for Jira and that an OpenAPI Overlay cannot fix:
   *
   * <ul>
   *   <li>Operation names: the raw dropdown shows {@code POST /rest/api/3/issue}.
   *   <li>Base URL: the raw server URL is an example host. The credential holds the site URL, and
   *       the task sends only the operation path as {@code relativeUrl}. Without a credential, the
   *       task asks for the site URL.
   *   <li>Authentication: a reusable Jira credential, with the same fields on the task as the
   *       fallback. The REST connector's own credential input is mapped to null.
   *   <li>Parameters: the raw path and query parameters are prefilled with the spec's examples, and
   *       empty ones are sent. They become fields with labels and help text, and empty ones are
   *       left out.
   *   <li>Request bodies: the spec declares the fields of an issue as a free-form object. Each
   *       operation gets a short list of named fields and a hidden body that wraps them, turns
   *       plain text into the Atlassian Document Format and leaves out the fields that are empty.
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
        .name("Jira Cloud Outbound Connector")
        .description(
            "Create, update, find and link Jira issues, and move them through the workflow")
        .keywords(
            new String[] {
              "Jira",
              "Jira Cloud",
              "Atlassian",
              "issue",
              "ticket",
              "issue tracking",
              "project management"
            })
        .category(ElementTemplateCategory.CONNECTORS)
        .documentationRef(DOCUMENTATION_URL)
        .engines(new Engines("^8.11"))
        .icon(
            ElementTemplateIcon.from(
                "jira-icon.svg", GenerateElementTemplate.class.getClassLoader()))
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
        // Replaced by the site URL, see authenticationProperties().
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
        || id.equals(operation + "_path_issueIdOrKey")) {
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
                "Number of retries. Defaults to 0: Jira has no idempotency key, so a repeated request"
                    + " may create a second issue or comment, or run a transition twice. Even with"
                    + " 0, the request is sent once more if Jira answers 429 or 503.")
            .condition(new OneOf(OPERATION_PROPERTY_ID, NOT_IDEMPOTENT))
            .build());
  }

  /**
   * The reusable credential chooser, then the site URL and the API token entered on the task as a
   * fallback, hidden once a credential is chosen.
   */
  private static List<Property> authenticationProperties() {
    return List.of(
        ConfigurationProperty.builder()
            .configurationTemplate(CREDENTIAL_ID)
            .id(CREDENTIAL_CHOOSER_ID)
            .label("Authentication credential")
            .tooltip(
                "Choose a reusable Jira credential, which holds the site URL and the API token, or"
                    + " enter both below.")
            // Not optional: an empty optional chooser creates no input mapping, so a process
            // variable named serviceAuthenticationConfiguration would replace the inline fields.
            // A non-optional chooser always maps its input, to null when no credential is chosen.
            .optional(false)
            .group("authentication")
            .binding(new ZeebeInput(CREDENTIAL_CHOOSER_ID))
            .build(),
        StringProperty.builder()
            .id("siteUrl")
            .label("Site URL")
            .tooltip(SITE_URL_TOOLTIP)
            .placeholder(SITE_URL_PLACEHOLDER)
            .group("authentication")
            .binding(new ZeebeInput("siteUrl"))
            .feel(FeelMode.optional)
            .constraints(
                PropertyConstraints.builder()
                    .notEmpty(true)
                    .pattern(
                        new PropertyConstraints.Pattern(
                            "^(=(?!\\s*camunda[.]secrets[.]).*|"
                                + SITE_URL_PATTERN
                                + "|"
                                + CONNECTOR_SECRET_PATTERN
                                + ")$",
                            "Enter a URL like https://acme.atlassian.net without a trailing slash. A"
                                + " camunda.secrets reference does not work here."))
                    .build())
            .condition(NO_CREDENTIAL)
            .build(),
        HiddenProperty.builder()
            .id("baseUrl")
            .group("authentication")
            .value(
                "=if matches(string(siteUrl), \"^("
                    + SITE_URL_PATTERN
                    + "|"
                    + CONNECTOR_SECRET_PATTERN.replace("\\", "\\\\")
                    + ")$\") then string(siteUrl) else "
                    + failure(
                        "Site URL is empty, a camunda.secrets reference, or not a URL like"
                            + " https://acme.atlassian.net without a trailing slash"))
            .binding(new ZeebeInput("baseUrl"))
            .condition(NO_CREDENTIAL)
            .build(),
        HiddenProperty.builder()
            .id("authentication.type")
            .group("authentication")
            .value("basic")
            .binding(new ZeebeInput("authentication.type"))
            .condition(NO_CREDENTIAL)
            .build(),
        inlineText("authentication.username", "Email address", EMAIL_TOOLTIP)
            .placeholder("jane@example.com")
            .build(),
        inlineText("authentication.password", "API token", API_TOKEN_TOOLTIP).secret(true).build(),
        // Without this mapping, a process variable named authentication would be read once a
        // credential is chosen.
        HiddenProperty.builder()
            .id("authenticationFromCredential")
            .group("authentication")
            .value("=null")
            .binding(new ZeebeInput("authentication"))
            .condition(CREDENTIAL_CHOSEN)
            .build(),
        // The REST connector's own credential input wins over the Jira credential and the inline
        // fields. Map it to null, so a process variable of that name cannot send another
        // credential.
        HiddenProperty.builder()
            .id(REST_CREDENTIAL_INPUT)
            .group("authentication")
            .value("=null")
            .binding(new ZeebeInput(REST_CREDENTIAL_INPUT))
            .build());
  }

  private static StringProperty.StringPropertyBuilder inlineText(
      String id, String label, String tooltip) {
    var builder = StringProperty.builder();
    builder
        .id(id)
        .label(label)
        .tooltip(tooltip)
        .group("authentication")
        .binding(new ZeebeInput(id))
        .feel(FeelMode.optional)
        .constraints(required())
        .condition(NO_CREDENTIAL);
    return builder;
  }

  /**
   * One credential type for Jira only, so the chooser offers only Jira credentials. It saves into
   * {@code ServiceAuthenticationConfiguration}.
   *
   * <p>It holds the full site URL as {@code baseUrl}, not only the site name: API tokens with
   * scopes only work through {@code https://api.atlassian.com/ex/jira/<cloudId>}.
   */
  static ConfigurationTemplate credentialType() {
    return new ConfigurationTemplate(
        CREDENTIAL_ID,
        "CREDENTIAL",
        1L,
        "Jira Authentication",
        List.of(
            credentialText("baseUrl", "Site URL", SITE_URL_TOOLTIP)
                .placeholder(SITE_URL_PLACEHOLDER)
                .constraints(
                    PropertyConstraints.builder()
                        .notEmpty(true)
                        .pattern(
                            new PropertyConstraints.Pattern(
                                "^(" + SITE_URL_PATTERN + "|" + SECRET_REFERENCE_PATTERN + ")$",
                                "Enter a URL like https://acme.atlassian.net without a trailing"
                                    + " slash, or a secret reference camunda.secrets.NAME."))
                        .build())
                .build(),
            HiddenProperty.builder()
                .id("authentication.type")
                .group("authentication")
                .value("basic")
                .binding(new ConfigurationTemplateProperty("authentication.type"))
                .build(),
            credentialText("authentication.username", "Email address", EMAIL_TOOLTIP)
                .placeholder("jane@example.com")
                .build(),
            credentialText("authentication.password", "API token", API_TOKEN_TOOLTIP)
                .secret(true)
                .build()));
  }

  private static StringProperty.StringPropertyBuilder credentialText(
      String id, String label, String tooltip) {
    var builder = StringProperty.builder();
    builder
        .id(id)
        .label(label)
        .tooltip(tooltip)
        .group("authentication")
        .binding(new ConfigurationTemplateProperty(id))
        .constraints(required())
        // Credential values are literals or secret references, never FEEL.
        .feel(FeelMode.disabled);
    return builder;
  }

  /**
   * The URL inputs. With a credential, which holds the base URL, the task sends only the operation
   * path as {@code relativeUrl}, and {@code url} is null: the REST connector prefers it over the
   * credential, so a process variable named {@code url} would replace the Jira site. Without a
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
   * The connection and read timeouts of the REST connector, with its defaults. A search can return
   * up to 5,000 issues, which can take long.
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
            "Time to wait for the response. Increase it for searches that return many issues. After a"
                + " timeout of a write, Jira may have saved the change although the task fails. Use"
                + " 0 for an infinite timeout."));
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
    properties.addAll(createIssueFields());
    properties.addAll(getIssueFields());
    properties.addAll(editIssueFields());
    properties.addAll(searchIssuesFields());
    properties.addAll(addCommentFields());
    properties.addAll(getTransitionsFields());
    properties.addAll(transitionIssueFields());
    properties.addAll(assignIssueFields());
    properties.addAll(linkIssuesFields());
    properties.addAll(findUsersFields());
    return properties;
  }

  private static List<Property> createIssueFields() {
    List<Property> properties = new ArrayList<>();
    properties.addAll(
        List.of(
            text(
                    CREATE_ISSUE,
                    "projectKey",
                    "Project key",
                    "Key of the project, which is the first part of its issue keys: <code>PROJ</code>"
                        + " for <code>PROJ-123</code>.")
                .placeholder("PROJ")
                .constraints(required())
                .build(),
            text(
                    CREATE_ISSUE,
                    "issueType",
                    "Issue type",
                    "Name of an issue type of the project, or its ID. A number is sent as the ID.")
                .placeholder("Task")
                .constraints(required())
                .build(),
            text(CREATE_ISSUE, "summary", "Summary", "Title of the issue, on one line.")
                .placeholder("Set up a laptop for Jane Doe")
                .constraints(required())
                .build()));
    properties.addAll(issueFields(CREATE_ISSUE, "", "Labels of the issue as a FEEL list."));
    return properties;
  }

  private static List<Property> getIssueFields() {
    return List.of(
        issue(GET_ISSUE),
        text(
                GET_ISSUE,
                "fields",
                "Fields",
                "Comma-separated fields to return, for example <code>summary,status</code>. Leave"
                    + " empty for all fields. A minus leaves a field out: <code>-comment</code>.")
            .placeholder("summary,status,assignee")
            .build(),
        text(
                GET_ISSUE,
                "expand",
                "Expand",
                "Comma-separated additional information to return: <code>names</code> for the names"
                    + " of custom fields, <code>renderedFields</code> for the description and"
                    + " comments as HTML, or <code>changelog</code>.")
            .placeholder("renderedFields")
            .build());
  }

  private static List<Property> editIssueFields() {
    List<Property> properties = new ArrayList<>();
    properties.add(issue(EDIT_ISSUE));
    properties.add(
        text(EDIT_ISSUE, "summary", "Summary", "New title, on one line." + KEEP_NOTE).build());
    properties.addAll(
        issueFields(
            EDIT_ISSUE,
            KEEP_NOTE,
            "New labels as a FEEL list. They replace all current labels, and an empty list removes"
                + " them. Leave empty to keep the current ones."));
    return properties;
  }

  /** The fields that Create issue and Edit issue have in common. */
  private static List<Property> issueFields(
      String operation, String keepNote, String labelsTooltip) {
    return List.of(
        multiline(
                operation,
                "description",
                "Description",
                "Plain text. Each line becomes a paragraph." + keepNote)
            .build(),
        adfField(operation, "descriptionAdf", "Description (ADF)", "Description"),
        text(
                operation,
                "assigneeId",
                "Assignee account ID",
                "Account ID of the user, not the email address. <b>Find users</b> returns it as"
                    + " <code>accountId</code>."
                    + keepNote)
            .placeholder("5b10ac8d82e05b22cc7d4ef5")
            .build(),
        text(
                operation,
                "priority",
                "Priority",
                "Name of the priority, or its ID. A number is sent as the ID." + keepNote)
            .placeholder("High")
            .build(),
        feel(operation, "labels", "Labels", labelsTooltip + " A label cannot contain spaces.")
            .placeholder("[\"onboarding\", \"it\"]")
            .build(),
        text(operation, "dueDate", "Due date", "Date as <code>YYYY-MM-DD</code>." + keepNote)
            .placeholder("2026-01-31")
            .build(),
        feel(
                operation,
                "additionalFields",
                "Additional fields",
                "Other fields of the issue as a FEEL context, such as custom fields. They override"
                    + " the fields above. Use <code>null</code> as the value to clear a field. <b>Get"
                    + " issue</b> with <code>names</code> in <b>Expand</b> shows the IDs of custom"
                    + " fields. Multi-line text fields need "
                    + ADF_LINK
                    + ".")
            .placeholder("{customfield_10050: \"4711\", parent: {key: \"PROJ-1\"}}")
            .build());
  }

  private static List<Property> searchIssuesFields() {
    return List.of(
        text(
                SEARCH_ISSUES,
                "jql",
                "JQL",
                "Query in the <a"
                    + " href='https://confluence.atlassian.com/x/egORLQ'"
                    + " target='_blank'>Jira Query Language</a>. Jira rejects a query without a"
                    + " restriction, such as only <code>order by created</code>. An issue that was"
                    + " created or changed a moment ago can be missing: see <b>Issues to"
                    + " reconcile</b>.")
            .placeholder("project = PROJ AND status = \"In Progress\"")
            .constraints(required())
            .build(),
        text(
                SEARCH_ISSUES,
                "fields",
                "Fields",
                "Comma-separated fields to return for each issue. <code>*all</code> returns all"
                    + " fields. Leave empty to return only the issue IDs.")
            .value(DEFAULT_SEARCH_FIELDS)
            .placeholder(DEFAULT_SEARCH_FIELDS)
            .build(),
        text(
                SEARCH_ISSUES,
                "maxResults",
                "Page size",
                "Maximum number of issues to return, up to 5,000. Defaults to 50. Jira may return"
                    + " fewer if you request many fields.")
            .placeholder("50")
            .build(),
        text(
                SEARCH_ISSUES,
                "nextPageToken",
                "Next page token",
                "Leave empty for the first page. If <code>isLast</code> of the response is"
                    + " <code>false</code>, use its <code>nextPageToken</code> for the next page.")
            .build(),
        feel(
                SEARCH_ISSUES,
                "reconcileIssues",
                "Issues to reconcile",
                "IDs, not keys, of up to 50 issues that the process has just created or changed, as"
                    + " a FEEL list. Jira then searches their latest state. <b>Create issue</b>"
                    + " returns the ID as <code>id</code>. Use the same list for every page.")
            .placeholder("[10001, 10002]")
            .build());
  }

  private static List<Property> addCommentFields() {
    return List.of(
        issue(ADD_COMMENT),
        multiline(
                ADD_COMMENT,
                "comment",
                "Comment",
                "Plain text. Each line becomes a paragraph. In a Jira Service Management project,"
                    + " customers can see the comment.")
            .build(),
        adfField(ADD_COMMENT, "commentAdf", "Comment (ADF)", "Comment"));
  }

  private static List<Property> getTransitionsFields() {
    return List.of(
        issue(GET_TRANSITIONS),
        dropdown(
                GET_TRANSITIONS,
                "screenFields",
                "Screen fields",
                "Whether to return the fields of each transition's screen. Fields that are required"
                    + " there must be set in <b>Transition issue</b>.",
                new DropdownChoice("Leave out", "false"),
                new DropdownChoice("Return", "true"))
            .build());
  }

  private static List<Property> transitionIssueFields() {
    String screenNote =
        " Jira only saves it if the transition has a screen with a comment field. Otherwise use"
            + " <b>Add comment</b>.";
    return List.of(
        issue(TRANSITION_ISSUE),
        text(
                TRANSITION_ISSUE,
                "transitionId",
                "Transition ID",
                "ID of the transition, not the name of a status. It depends on the workflow and the"
                    + " current status. <b>Get transitions</b> returns it, for example with"
                    + " <code>=response.body.transitions[to.name = \"Done\"][1].id</code>.")
            .placeholder("31")
            .constraints(required())
            .build(),
        feel(
                TRANSITION_ISSUE,
                "transitionFields",
                "Screen fields",
                "Fields of the transition's screen as a FEEL context. Jira rejects fields that are"
                    + " not on the screen, and the transition if a required one is missing.")
            .placeholder("{resolution: {name: \"Done\"}}")
            .build(),
        multiline(
                TRANSITION_ISSUE,
                "comment",
                "Comment",
                "Plain text. Each line becomes a paragraph." + screenNote)
            .build(),
        adfField(TRANSITION_ISSUE, "commentAdf", "Comment (ADF)", "Comment"));
  }

  private static List<Property> assignIssueFields() {
    return List.of(
        issue(ASSIGN_ISSUE),
        dropdown(
                ASSIGN_ISSUE,
                "assignTo",
                "Assign to",
                "The new assignee. <b>Project default</b> follows the setting of the project.",
                new DropdownChoice("User", "user"),
                new DropdownChoice("Project default", "default"),
                new DropdownChoice("Nobody", "nobody"))
            .build(),
        text(
                ASSIGN_ISSUE,
                "accountId",
                "Account ID",
                "Account ID of the user, not the email address. <b>Find users</b> returns it as"
                    + " <code>accountId</code>.")
            .placeholder("5b10ac8d82e05b22cc7d4ef5")
            .constraints(required())
            .condition(allOf(ASSIGN_ISSUE, new Equals(ASSIGN_TO_PROPERTY_ID, "user")))
            .build());
  }

  private static List<Property> linkIssuesFields() {
    return List.of(
        text(
                LINK_ISSUES,
                "linkType",
                "Link type",
                "Name of the link type, or its ID. A number is sent as the ID.")
            .placeholder("Blocks")
            .constraints(required())
            .build(),
        text(
                LINK_ISSUES,
                "inwardIssue",
                "Inward issue",
                "ID or key of the issue that blocks, duplicates or causes the other one. With the"
                    + " type <code>Blocks</code>, this issue shows <b>blocks</b>.")
            .placeholder(ISSUE_PLACEHOLDER)
            .constraints(required())
            .build(),
        text(
                LINK_ISSUES,
                "outwardIssue",
                "Outward issue",
                "ID or key of the other issue. With the type <code>Blocks</code>, this issue shows"
                    + " <b>is blocked by</b>.")
            .placeholder("PROJ-124")
            .constraints(required())
            .build(),
        multiline(
                LINK_ISSUES,
                "comment",
                "Comment",
                "Plain text. Each line becomes a paragraph. Jira adds the comment to one of the two"
                    + " issues only.")
            .build(),
        adfField(LINK_ISSUES, "commentAdf", "Comment (ADF)", "Comment"));
  }

  private static List<Property> findUsersFields() {
    return List.of(
        text(
                FIND_USERS,
                "query",
                "Query",
                "Start of the name or email address. The response is a list with the active users"
                    + " that match. It is also empty if the user of the credential lacks the global"
                    + " permission <b>Browse users and groups</b>. Check that it holds exactly one"
                    + " user before you use an <code>accountId</code>.")
            .placeholder("jane@example.com")
            .constraints(required())
            .build(),
        text(
                FIND_USERS,
                "maxResults",
                "Page size",
                "Maximum number of users to return. Defaults to 50.")
            .placeholder("50")
            .build(),
        text(
                FIND_USERS,
                "startAt",
                "Start at",
                "Number of users to skip, for the next page. Defaults to 0.")
            .placeholder("0")
            .build());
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
    List<Property> properties = new ArrayList<>();
    for (String operation : OPERATION_IDS) {
      properties.add(hidden(operation, "_$path", "operationPath", path(operation)));
      properties.add(hidden(operation, "_$headers", "headers", "={Accept: \"application/json\"}"));
      properties.add(
          hidden(operation, "_$queryParameters", "queryParameters", queryParameters(operation)));
      properties.add(hidden(operation, "_body", "body", body(operation)));
    }
    return properties;
  }

  private static String path(String operation) {
    return switch (operation) {
      case CREATE_ISSUE -> "/rest/api/3/issue";
      case GET_ISSUE, EDIT_ISSUE -> issuePath("");
      case SEARCH_ISSUES -> "/rest/api/3/search/jql";
      case ADD_COMMENT -> issuePath(" + \"/comment\"");
      case GET_TRANSITIONS, TRANSITION_ISSUE -> issuePath(" + \"/transitions\"");
      case ASSIGN_ISSUE -> issuePath(" + \"/assignee\"");
      case LINK_ISSUES -> "/rest/api/3/issueLink";
      case FIND_USERS -> "/rest/api/3/user/search";
      default -> throw new IllegalStateException("No path for " + operation);
    };
  }

  private static String queryParameters(String operation) {
    return switch (operation) {
      case GET_ISSUE ->
          "="
              + withoutEmpty(
                  "fields: "
                      + commaSeparated("fields", "Fields")
                      + ", expand: "
                      + commaSeparated("expand", "Expand"));
      // Without it, Jira answers 204 without a body.
      case EDIT_ISSUE -> "={returnIssue: \"true\"}";
      case GET_TRANSITIONS ->
          "=if screenFields = \"true\" then {expand: \"transitions.fields\"} else {}";
      case FIND_USERS ->
          "="
              + withoutEmpty(
                  "query: "
                      + required("query", "Query", "string(query)")
                      + ", startAt: "
                      + number("startAt", "Start at")
                      + ", maxResults: "
                      + number("maxResults", "Page size"));
      default -> "={}";
    };
  }

  private static String body(String operation) {
    String commonFields =
        "description: "
            + document("description", "Description")
            + ", assignee: if "
            + isEmpty("assigneeId")
            + " then null else {id: string(assigneeId)}, priority: "
            + nameOrId("priority")
            + ", labels: "
            + list("labels", "Labels", "string(v)")
            + ", duedate: string(dueDate)";
    return switch (operation) {
      case CREATE_ISSUE ->
          "={fields: "
              + mergedFields(
                  "project: "
                      + required("projectKey", "Project key", "{key: string(projectKey)}")
                      + ", issuetype: "
                      + required("issueType", "Issue type", nameOrId("issueType"))
                      + ", summary: "
                      + required("summary", "Summary", "string(summary)")
                      + ", "
                      + commonFields)
              + "}";
      // Jira accepts an edit without fields and changes nothing, which would hide a failed lookup.
      case EDIT_ISSUE ->
          "={request: {fields: "
              + mergedFields("summary: string(summary), " + commonFields)
              + "}, checked: if count(get entries(request.fields)) = 0 then "
              + failure("Edit issue needs at least one field to change")
              + " else request}.checked";
      case SEARCH_ISSUES ->
          "="
              + withoutEmpty(
                  "jql: "
                      + required("jql", "JQL", "string(jql)")
                      + ", fields: (if "
                      + isEmpty("fields")
                      + " then null else for f in split("
                      + commaSeparated("fields", "Fields")
                      + ", \",\")[trim(item) != \"\"] return trim(f)), maxResults: "
                      + number("maxResults", "Page size")
                      + ", nextPageToken: nextPageToken, reconcileIssues: "
                      + list(
                          "reconcileIssues",
                          "Issues to reconcile",
                          number("v", "An ID in Issues to reconcile")));
      case ADD_COMMENT ->
          "={content: "
              + document("comment", "Comment")
              + ", request: if content = null then "
              + failure("Add comment needs a comment")
              + " else {body: content}}.request";
      case TRANSITION_ISSUE ->
          "={content: "
              + document("comment", "Comment")
              + ", request: "
              + withoutEmpty(
                  "transition: (if matches(string(transitionId), \"^[0-9]+$\") then {id:"
                      + " string(transitionId)} else "
                      + failure("Transition ID is empty or not a number")
                      + "), fields: "
                      + context("transitionFields", "Screen fields", "null")
                      + ", update: if content = null then null else {comment: [{add: {body:"
                      + " content}}]}")
              + "}.request";
      // null removes the assignee, so an empty account ID must not reach Jira.
      case ASSIGN_ISSUE ->
          "={accountId: if assignTo = \"user\" then "
              + required("accountId", "Account ID", "string(accountId)")
              + " else if assignTo = \"default\" then \"-1\" else null}";
      case LINK_ISSUES ->
          "={content: "
              + document("comment", "Comment")
              + ", request: "
              + withoutEmpty(
                  "type: "
                      + required("linkType", "Link type", nameOrId("linkType"))
                      + ", inwardIssue: "
                      + issueReference("inwardIssue", "Inward issue")
                      + ", outwardIssue: "
                      + issueReference("outwardIssue", "Outward issue")
                      + ", comment: if content = null then null else {body: content}")
              + "}.request";
      default -> "=null";
    };
  }

  /**
   * The path of an issue if the ID or key is safe to put into it. Otherwise the task fails before
   * the request. A value from process data that is empty or holds {@code /} or {@code ?} would call
   * another endpoint. {@code string(issueIdOrKey)} is for numbers: text plus a number is null in
   * FEEL.
   */
  private static String issuePath(String suffix) {
    return "=if matches(string(issueIdOrKey), \""
        + ISSUE_PATTERN
        + "\") then \"/rest/api/3/issue/\" + string(issueIdOrKey)"
        + suffix
        + " else "
        + failure("Issue ID or key is empty or has characters other than letters, digits, _ and -");
  }

  /** The issue as {@code {id}} if it is a number, and as {@code {key}} otherwise. */
  private static String issueReference(String field, String label) {
    return "(if matches(string("
        + field
        + "), \"^[0-9]+$\") then {id: string("
        + field
        + ")} else if matches(string("
        + field
        + "), \""
        + ISSUE_PATTERN
        + "\") then {key: string("
        + field
        + ")} else "
        + failure(label + " is empty or has characters other than letters, digits, _ and -")
        + ")";
  }

  /** The issue fields that are set, then the additional fields, which override them. */
  private static String mergedFields(String entries) {
    return "context merge(["
        + withoutEmpty(entries)
        + ", "
        + context("additionalFields", "Additional fields", "{}")
        + "])";
  }

  /**
   * The Atlassian Document Format of a rich text: the ADF field if it is set, otherwise the plain
   * text with one paragraph per line, or null if both are empty. A text node must not be empty, so
   * an empty line is a paragraph without one.
   */
  private static String document(String field, String label) {
    String adf = field + "Adf";
    return "(if "
        + isEmpty(adf)
        + " then (if "
        + isEmpty(field)
        + " then null else {type: \"doc\", version: 1, content: for line in split(string("
        + field
        + "), \"\\r?\\n\") return {type: \"paragraph\", content: if line = \"\" then [] else"
        + " [{type: \"text\", text: line}]}}) else "
        + context(adf, label + " (ADF)", "null")
        + ")";
  }

  /** The value as {@code {id}} if it is a number, as {@code {name}} otherwise, null if empty. */
  private static String nameOrId(String field) {
    return "(if "
        + isEmpty(field)
        + " then null else if matches(string("
        + field
        + "), \"^[0-9]+$\") then {id: string("
        + field
        + ")} else {name: string("
        + field
        + ")})";
  }

  /** The expression if the field is set. Otherwise the task fails. */
  private static String required(String field, String label, String expression) {
    return "(if "
        + isEmpty(field)
        + " then "
        + failure(label + " is empty")
        + " else "
        + expression
        + ")";
  }

  /** The field as a number, null if it is empty. Any other value fails the task. */
  private static String number(String field, String label) {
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

  /** Comma-separated text, from a text of that form or a list. Null if the field is empty. */
  private static String commaSeparated(String field, String label) {
    return "(if "
        + isEmpty(field)
        + " then null else string join("
        + list(field, label, "string(v)")
        + ", \",\"))";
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

  private static Property issue(String operation) {
    return text(
            operation,
            "issueIdOrKey",
            "Issue ID or key",
            "<b>Create issue</b> returns them as <code>id</code> and <code>key</code>.")
        .placeholder(ISSUE_PLACEHOLDER)
        .constraints(required())
        .build();
  }

  private static Property adfField(
      String operation, String name, String label, String replacedLabel) {
    return feel(
            operation,
            name,
            label,
            "Optional. Rich text in the "
                + ADF_LINK
                + " as a FEEL context. It is used instead of <b>"
                + replacedLabel
                + "</b>.")
        .placeholder(ADF_PLACEHOLDER)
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

  /** A field that only takes a FEEL expression, for lists and contexts. */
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
   * @param specId the operationId in Atlassian's spec
   * @param name the dropdown and step name
   * @param description the step description
   * @param keywords step search keywords
   */
  record Operation(
      String id, String specId, String name, String description, List<String> keywords) {}
}
