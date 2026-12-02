/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.notion;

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
 * Generates the Notion element template from Notion's published OpenAPI spec.
 *
 * <p>The connector is template-only: it runs as {@code io.camunda:http-json:1} and has no runtime
 * code. The template is built in three steps:
 *
 * <ol>
 *   <li>{@code notion-openapi.json} is a pinned, trimmed copy of the operations below from Notion's
 *       spec (see {@link RefreshOpenApiSpec}). {@code notion-openapi-overlay.json} applies
 *       Camunda's spec changes as an OpenAPI Overlay: no Notion-Version header field.
 *   <li>The OpenAPI generator (congen's {@code openapi-outbound}) turns the curated operations into
 *       an element template.
 *   <li>{@link #curate(ElementTemplate)} fixes what the raw output gets wrong for Notion.
 * </ol>
 *
 * <p>Run manually after changing the spec, the overlay or this class, and commit the regenerated
 * {@code element-templates/notion-connector.json}: {@code mvn -pl connectors/notion test-compile
 * exec:java -Dexec.mainClass=io.camunda.connector.notion.GenerateElementTemplate
 * -Dexec.classpathScope=test}
 */
public class GenerateElementTemplate {

  static final String CREATE_PAGE = "post-page";
  static final String GET_PAGE = "retrieve-a-page";
  static final String UPDATE_PAGE = "patch-page";
  static final String QUERY_DATA_SOURCE = "post-database-query";
  static final String SEARCH = "post-search";
  static final String GET_MARKDOWN = "retrieve-page-markdown";
  static final String APPEND_CONTENT = "update-page-markdown";
  static final String ADD_COMMENT = "create-a-comment";

  /**
   * The curated operations, in the order the operation dropdown lists them. Up to 20 is a ceiling,
   * not a target: an operation is listed only if processes use it.
   */
  static final List<Operation> OPERATIONS =
      List.of(
          new Operation(
              CREATE_PAGE,
              "Create page",
              "Add an item to a Notion database, or a page under another page",
              List.of("create page", "add item", "database item", "new page", "tracker")),
          new Operation(
              GET_PAGE,
              "Get page",
              "Read the properties of a Notion page or database item",
              List.of("get page", "read page", "page properties", "database item")),
          new Operation(
              UPDATE_PAGE,
              "Update page",
              "Set the status or other properties of a Notion page or database item",
              List.of("update page", "set status", "change property", "database item")),
          new Operation(
              QUERY_DATA_SOURCE,
              "Query data source",
              "Find the items of a Notion database that match a filter",
              List.of("query database", "data source", "filter", "find items", "list items")),
          new Operation(
              SEARCH,
              "Search by title",
              "Find Notion pages or databases by their title",
              List.of("search", "find page", "find database", "title", "lookup")),
          new Operation(
              GET_MARKDOWN,
              "Get page as Markdown",
              "Read the content of a Notion page as Markdown, for example for an AI agent",
              List.of("page content", "markdown", "read content", "knowledge", "AI agent")),
          new Operation(
              APPEND_CONTENT,
              "Append content",
              "Add Markdown content to the end of a Notion page",
              List.of("append", "add content", "add notes", "write page", "markdown")),
          new Operation(
              ADD_COMMENT,
              "Add comment",
              "Leave a comment on a Notion page",
              List.of("comment", "review note", "approval note", "discussion")));

  static final Set<String> OPERATION_IDS =
      OPERATIONS.stream().map(Operation::id).collect(Collectors.toCollection(LinkedHashSet::new));

  static final String TEMPLATE_ID = "io.camunda.connectors.Notion.v1";
  static final long TEMPLATE_VERSION = 1L;

  static final String CREDENTIAL_ID = "io.camunda.connectors:notion-authentication:1";
  static final String CREDENTIAL_CHOOSER_ID = "serviceAuthenticationConfiguration";

  /**
   * The REST connector's credential input, which takes precedence over all other authentication.
   */
  static final String REST_CREDENTIAL_INPUT = "authenticationConfiguration";

  /**
   * The Notion API version every request is pinned to, the latest the spec allows. Notion requires
   * the header on every call. On this version, Markdown is Notion-flavored Markdown by default, and
   * Query data source and Search return only each page's title unless {@code filter_properties}
   * names the properties to return.
   */
  static final String NOTION_VERSION = "2026-12-01";

  static final String HEADERS = "={\"Notion-Version\": \"" + NOTION_VERSION + "\"}";

  /**
   * The code points that a property name in the {@code filter_properties} query string must not
   * contain as they are, {@code %} first: the query syntax characters {@code % & + #}, and every
   * code point that {@link java.net.URI#create(String)} rejects in a query. The runtime's host
   * validation parses the URL with it before the request: a space in a property name such as {@code
   * Task name} made it reject the whole URL as an unknown host. {@code URI.create} rejects the
   * space, the quote, {@code < > \ ^ ` { | }}, the ASCII and C1 control characters, DEL, and the
   * Unicode space separators (non-breaking space, U+2000 to U+200A, U+3000 and others). It accepts
   * all other characters, and the REST connector's HTTP client encodes them. {@code
   * GenerateElementTemplateTest} checks the list against {@code URI.create} for every code point.
   */
  static final List<Integer> URL_ESCAPED_CODE_POINTS = urlEscapedCodePoints();

  /**
   * The {@code filter_properties} query string built from the Properties to return field, or an
   * empty string. The parameter repeats once per property, which the REST connector's query
   * parameter map cannot express, so it is appended to the path. FEEL has no URL encoding function,
   * so a chain of {@code replace} calls percent-encodes {@link #URL_ESCAPED_CODE_POINTS} as UTF-8.
   */
  static final String FILTER_PROPERTIES_QUERY =
      "(if filterProperties = null or filterProperties = [] then \"\" else \"?\" + string join("
          + "for p in filterProperties return \"filter_properties=\" + "
          + urlEncoded("string(p)")
          + ", \"&\"))";

  static final String BASE_URL = "https://api.notion.com";

  private static final String OPERATION_PROPERTY_ID = "operationId";
  private static final String DOCUMENTATION_URL =
      "https://docs.camunda.io/docs/8.11/components/connectors/out-of-the-box-connectors/notion/";
  private static final String MARKDOWN_GUIDE_URL =
      "https://developers.notion.com/guides/data-apis/notion-flavored-markdown";
  private static final String PROPERTIES_URL =
      "https://developers.notion.com/reference/page-property-values";
  private static final String FILTER_URL =
      "https://developers.notion.com/reference/filter-data-source-entries";
  private static final String SORT_URL =
      "https://developers.notion.com/reference/sort-data-source-entries";

  private static final PropertyCondition NO_CREDENTIAL = new IsEmpty(CREDENTIAL_CHOOSER_ID, true);

  private static final String TOKEN_TOOLTIP =
      "A Notion <a"
          + " href='https://developers.notion.com/guides/connections-and-tokens/personal-access-tokens'"
          + " target='_blank'>personal access token</a>, which acts as the user who created it, or"
          + " the token of an <a href='https://developers.notion.com/guides/authorization/overview'"
          + " target='_blank'>internal connection</a>, which only sees the pages and databases"
          + " shared with it. Notion answers 404 for pages the token cannot access.";

  /** Appended to the help text of every field that names a page or database. */
  private static final String ACCESS_NOTE =
      " The token must have access to it, or Notion answers 404.";

  /** A Notion ID: 32 hex digits, with or without the dashes of a UUID. */
  private static final String NOTION_ID =
      "[0-9a-fA-F]{8}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{12}";

  private static final PropertyConstraints.Pattern NOTION_ID_PATTERN =
      new PropertyConstraints.Pattern(
          "^(=.*|" + NOTION_ID + ")$", "Enter a Notion ID: 32 hex digits, with or without dashes.");

  private static final String PAGE_ID_TOOLTIP =
      "ID of the page or database item: the 32 characters at the end of its URL." + ACCESS_NOTE;

  /** Labels and tooltips for the path parameters, keyed by the generator's property ID suffix. */
  private static final Map<String, Parameter> PATH_PARAMETERS =
      Map.of(
          "path_page_id",
          new Parameter("Page ID", PAGE_ID_TOOLTIP),
          "path_data_source_id",
          new Parameter(
              "Data source ID",
              "ID of the database's data source, not the database ID. In Notion, open the database"
                  + " settings, choose <b>Manage data sources</b> and copy the data source ID. Or"
                  + " find it with <b>Search by title</b> for data sources."
                  + ACCESS_NOTE));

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
    return moduleRoot().resolve("element-templates").resolve("notion-connector.json");
  }

  static Path specPath() throws URISyntaxException {
    return moduleRoot().resolve("src/test/resources/notion-openapi.json");
  }

  static Path overlayPath() throws URISyntaxException {
    return moduleRoot().resolve("src/test/resources/notion-openapi-overlay.json");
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
            "Notion Outbound Connector",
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
   * raw output gets wrong for Notion and that an OpenAPI Overlay cannot fix:
   *
   * <ul>
   *   <li>Operation names: the raw dropdown shows {@code POST /v1/pages}.
   *   <li>Base URL: the raw output asks for it. It is fixed and hidden.
   *   <li>Authentication: a reusable Notion credential, with the access token entered on the task
   *       as the fallback. The REST connector's own credential input is mapped to null.
   *   <li>Headers: every call sends the pinned {@code Notion-Version}.
   *   <li>Parameters: the raw path parameters have the value {@code string}. They get labels,
   *       placeholders, help text and an ID pattern. The query parameters are dropped: the Markdown
   *       ones keep their defaults, and {@code filter_properties} repeats once per property, which
   *       the REST connector's query parameter map cannot express. Query data source and Search
   *       take it as a FEEL list instead and append it to the path, see {@link
   *       #FILTER_PROPERTIES_QUERY}.
   *   <li>Request bodies: the raw bodies are an empty {@code =}. Each operation gets named fields,
   *       FEEL contexts for page properties, filters and sorts, and a hidden body that leaves out
   *       the fields that are empty.
   *   <li>Retries default to 0: creating pages, appending content and adding comments are not
   *       idempotent.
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
        // Zeebe applies input mappings in order. The hidden bodies read the fields, and the URL
        // reads the base URL, so those come first within their groups.
        .properties(generated)
        .properties(inputProperties())
        .properties(bodies())
        .name("Notion Outbound Connector")
        .description("Create, update, find and read Notion pages and database items")
        .keywords(
            new String[] {
              "Notion", "page", "database", "data source", "knowledge base", "tracker", "comment"
            })
        .category(ElementTemplateCategory.CONNECTORS)
        .documentationRef(DOCUMENTATION_URL)
        .engines(new Engines("^8.11"))
        .icon(
            ElementTemplateIcon.from(
                "notion-icon.svg", GenerateElementTemplate.class.getClassLoader()))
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
    if ("baseUrl".equals(id)) {
      // Fixed: Notion has one API host. Hidden, so a process variable cannot replace it.
      return HiddenProperty.builder()
          .id("baseUrl")
          .group("url")
          .value(BASE_URL)
          .binding(new ZeebeInput("baseUrl"))
          .build();
    }
    if ("retryCount".equals(id)) {
      return property.toBuilder()
          .value("0")
          .description(null)
          .tooltip(
              "Number of retries. Defaults to 0: a retried request to create a page, append content"
                  + " or add a comment would do it twice.")
          .build();
    }
    if (id == null || !id.contains("_")) {
      return property;
    }
    String operation = operationOf(property);
    if (id.startsWith(operation + "_query_") || id.equals(operation + "_body")) {
      return null;
    }
    if (id.equals(operation + "_$headers")) {
      return property.toBuilder().value(HEADERS).build();
    }
    if (id.equals(operation + "_$queryParameters")) {
      return property.toBuilder().value("={}").build();
    }
    if (id.equals(operation + "_$path")
        && (QUERY_DATA_SOURCE.equals(operation) || SEARCH.equals(operation))) {
      // Replaced by a path with the filter_properties query string, after the field it reads.
      String expected =
          QUERY_DATA_SOURCE.equals(operation)
              ? "=\"/v1/data_sources/\"+data_source_id+\"/query\""
              : "=\"/v1/search\"";
      if (!expected.equals(property.getValue())) {
        throw new IllegalStateException(
            "The OpenAPI generator's path for " + operation + " changed: " + property.getValue());
      }
      return null;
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
          .placeholder("1429989fe8ac4effbc8f57f56486db54")
          .constraints(
              PropertyConstraints.builder().notEmpty(true).pattern(NOTION_ID_PATTERN).build())
          .build();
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
   * The reusable credential chooser, then the access token entered on the task as a fallback,
   * hidden once a credential is chosen.
   */
  private static List<Property> authenticationProperties() {
    return List.of(
        ConfigurationProperty.builder()
            .configurationTemplate(CREDENTIAL_ID)
            .id(CREDENTIAL_CHOOSER_ID)
            .label("Authentication credential")
            .tooltip("Choose a reusable Notion credential, or enter an access token below.")
            // Not optional: an empty optional chooser creates no input mapping, so a process
            // variable named serviceAuthenticationConfiguration would replace the inline token.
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
            .label("Access token")
            .tooltip(TOKEN_TOOLTIP)
            .group("authentication")
            .binding(new ZeebeInput("authentication.token"))
            .feel(FeelMode.optional)
            .constraints(required())
            .secret(true)
            .condition(NO_CREDENTIAL)
            .build(),
        // The REST connector's own credential input wins over the Notion credential and the inline
        // token. Map it to null, so a process variable of that name cannot send another credential.
        HiddenProperty.builder()
            .id(REST_CREDENTIAL_INPUT)
            .group("authentication")
            .value("=null")
            .binding(new ZeebeInput(REST_CREDENTIAL_INPUT))
            .build());
  }

  /**
   * One credential type for Notion only, so the chooser offers only Notion credentials. It fixes
   * bearer authentication with a hidden constant and saves into {@code
   * ServiceAuthenticationConfiguration}, like the other single-service http-json connectors. Notion
   * has one API host, so the credential holds no base URL.
   */
  static ConfigurationTemplate credentialType() {
    return new ConfigurationTemplate(
        CREDENTIAL_ID,
        "CREDENTIAL",
        1L,
        "Notion Authentication",
        List.of(
            HiddenProperty.builder()
                .id("authentication.type")
                .group("authentication")
                .value("bearer")
                .binding(new ConfigurationTemplateProperty("authentication.type"))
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
   * The fields of the request bodies. None is optional in the template's sense: an optional field
   * left empty creates no input mapping, so the body would read a process variable of the same
   * name. A non-optional field always maps its input, to null when it is empty.
   */
  private static List<Property> inputProperties() {
    return List.of(
        DropdownProperty.builder()
            .choices(
                List.of(
                    new DropdownChoice("Database (data source)", "data_source_id"),
                    new DropdownChoice("Page", "page_id")))
            .id(CREATE_PAGE + "_parentType")
            .label("Create in")
            .tooltip("Create an item in a database, or a page under another page." + ACCESS_NOTE)
            .value("data_source_id")
            .group("parameters")
            .binding(new ZeebeInput("parentType"))
            .condition(new Equals(OPERATION_PROPERTY_ID, CREATE_PAGE))
            .build(),
        field(
                CREATE_PAGE,
                "parentId",
                "Parent ID",
                "ID of the database's data source, or ID of the parent page: the 32 characters at"
                    + " the end of its URL. For a data source ID, open the database settings in"
                    + " Notion and choose <b>Manage data sources</b>.")
            .placeholder("1429989fe8ac4effbc8f57f56486db54")
            .constraints(
                PropertyConstraints.builder().notEmpty(true).pattern(NOTION_ID_PATTERN).build())
            .build(),
        properties(
            CREATE_PAGE,
            "={\n  \"Name\": {title: [{text: {content: \"Onboard \" + employeeName}}]},\n"
                + "  \"Status\": {status: {name: \"Not started\"}}\n}",
            "Page properties as a FEEL context, keyed by property name. In a database, set the"
                + " title property and any others. Under a page, only the title can be set, as"
                + " <code>{title: {title: [{text: {content: \"...\"}}]}}</code>. See the <a href='"
                + PROPERTIES_URL
                + "' target='_blank'>property value formats</a>."),
        markdown(
                CREATE_PAGE,
                "Content",
                "Optional page content as <a href='"
                    + MARKDOWN_GUIDE_URL
                    + "' target='_blank'>Notion-flavored Markdown</a>.")
            .build(),
        properties(
            UPDATE_PAGE,
            "={\"Status\": {status: {name: \"Done\"}}}",
            "The properties to change as a FEEL context, keyed by property name. Properties that"
                + " are left out keep their values. See the <a href='"
                + PROPERTIES_URL
                + "' target='_blank'>property value formats</a>."),
        feelField(
                QUERY_DATA_SOURCE,
                "filter",
                "Filter",
                "Optional <a href='"
                    + FILTER_URL
                    + "' target='_blank'>filter</a> as a FEEL context. Leave empty to return all"
                    + " items.")
            .placeholder("={property: \"Status\", status: {equals: \"In progress\"}}")
            .build(),
        feelField(
                QUERY_DATA_SOURCE,
                "sorts",
                "Sorts",
                "Optional list of <a href='"
                    + SORT_URL
                    + "' target='_blank'>sorts</a> as a FEEL list.")
            .placeholder("=[{property: \"Due date\", direction: \"ascending\"}]")
            .build(),
        filterProperties(
            QUERY_DATA_SOURCE,
            "Notion returns an error for a name or ID that is not in the data source."),
        startCursor(QUERY_DATA_SOURCE),
        field(
                SEARCH,
                "query",
                "Title",
                "Text to search for in page and database titles. Leave empty to return everything"
                    + " the token can access.")
            .build(),
        DropdownProperty.builder()
            .choices(
                List.of(
                    new DropdownChoice("Pages and data sources", "any"),
                    new DropdownChoice("Pages", "page"),
                    new DropdownChoice("Data sources", "data_source")))
            .id(SEARCH + "_objectType")
            .label("Find")
            .tooltip(
                "What to search for. A data source result holds the data source ID that <b>Query"
                    + " data source</b> and <b>Create page</b> need.")
            .value("any")
            .group("parameters")
            .binding(new ZeebeInput("objectType"))
            .condition(new Equals(OPERATION_PROPERTY_ID, SEARCH))
            .build(),
        filterProperties(
            SEARCH,
            "Pages that do not have a property skip it, so one list can name the properties of"
                + " several data sources. Data source results always hold their full schema."),
        startCursor(SEARCH),
        markdown(
                APPEND_CONTENT,
                "Content",
                "Content to add at the end of the page, as <a href='"
                    + MARKDOWN_GUIDE_URL
                    + "' target='_blank'>Notion-flavored Markdown</a>. The response holds the"
                    + " whole page as Markdown: use a result expression to keep only what you"
                    + " need.")
            .constraints(required())
            .build(),
        field(ADD_COMMENT, "pageId", "Page ID", PAGE_ID_TOOLTIP)
            .placeholder("1429989fe8ac4effbc8f57f56486db54")
            .constraints(
                PropertyConstraints.builder().notEmpty(true).pattern(NOTION_ID_PATTERN).build())
            .build(),
        markdown(
                ADD_COMMENT,
                "Comment",
                "The comment as Markdown. Comments support inline formatting only: bold, italic,"
                    + " strikethrough, code and links.")
            .constraints(required())
            .build());
  }

  /**
   * The request bodies. Empty fields are left out of the body instead of being sent as null, which
   * Notion rejects for most fields. Only the top level is filtered: inside page properties, null is
   * how a property value is cleared.
   */
  private static List<Property> bodies() {
    return List.of(
        body(
            CREATE_PAGE,
            withoutNulls(
                "parent: if parentType = \"page_id\" then {page_id: parentId}"
                    + " else {data_source_id: parentId},"
                    + " properties: properties, markdown: markdown")),
        body(UPDATE_PAGE, "={properties: properties}"),
        path(
            QUERY_DATA_SOURCE,
            "=\"/v1/data_sources/\" + data_source_id + \"/query\" + " + FILTER_PROPERTIES_QUERY),
        body(
            QUERY_DATA_SOURCE,
            withoutNulls("filter: filter, sorts: sorts, start_cursor: startCursor")),
        path(SEARCH, "=\"/v1/search\" + " + FILTER_PROPERTIES_QUERY),
        body(
            SEARCH,
            withoutNulls(
                "query: query, filter: if objectType = \"any\" then null"
                    + " else {property: \"object\", value: objectType},"
                    + " start_cursor: startCursor")),
        body(
            APPEND_CONTENT,
            "={type: \"insert_content\", insert_content: {content: markdown, position: {type:"
                + " \"end\"}}}"),
        body(ADD_COMMENT, "={parent: {page_id: pageId}, markdown: markdown}"));
  }

  private static Property path(String operation, String value) {
    return HiddenProperty.builder()
        .id(operation + "_$path")
        .group("parameters")
        .value(value)
        .binding(new ZeebeInput("operationPath"))
        .condition(new Equals(OPERATION_PROPERTY_ID, operation))
        .build();
  }

  private static Property filterProperties(String operation, String note) {
    return TextProperty.builder()
        .id(operation + "_filterProperties")
        .label("Properties to return")
        .tooltip(
            "Names or IDs of the page properties to return, as a FEEL list. Include the title."
                + " Leave empty to return only the title of each page. "
                + note)
        .placeholder("=[\"title\", \"Status\", \"Due date\"]")
        .group("parameters")
        .binding(new ZeebeInput("filterProperties"))
        .feel(FeelMode.required)
        .optional(false)
        .condition(new Equals(OPERATION_PROPERTY_ID, operation))
        .build();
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

  private static Property properties(String operation, String placeholder, String tooltip) {
    return TextProperty.builder()
        .id(operation + "_properties")
        .label("Properties")
        .tooltip(tooltip)
        .placeholder(placeholder)
        .group("parameters")
        .binding(new ZeebeInput("properties"))
        .feel(FeelMode.required)
        .optional(false)
        .constraints(UPDATE_PAGE.equals(operation) ? required() : null)
        .condition(new Equals(OPERATION_PROPERTY_ID, operation))
        .build();
  }

  private static TextProperty.TextPropertyBuilder markdown(
      String operation, String label, String tooltip) {
    var builder = TextProperty.builder();
    builder
        .id(operation + "_markdown")
        .label(label)
        .tooltip(tooltip)
        .group("parameters")
        .binding(new ZeebeInput("markdown"))
        .feel(FeelMode.optional)
        .optional(false)
        .condition(new Equals(OPERATION_PROPERTY_ID, operation));
    return builder;
  }

  private static Property startCursor(String operation) {
    return field(
            operation,
            "startCursor",
            "Start cursor",
            "Leave empty for the first page of up to 100 results. For the next page, use the"
                + " <code>next_cursor</code> of the previous response while"
                + " <code>has_more</code> is true.")
        .build();
  }

  /** A multi-line FEEL field, for nested contexts and lists such as filters and sorts. */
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
   * Curation of a generated path parameter.
   *
   * @param label the field label
   * @param tooltip the tooltip
   */
  record Parameter(String label, String tooltip) {}
}
