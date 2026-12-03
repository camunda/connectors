/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.notion;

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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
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
            "element-templates/notion-connector.json is stale -- rerun `mvn -pl"
                + " connectors/notion test-compile exec:java"
                + " -Dexec.mainClass=io.camunda.connector.notion.GenerateElementTemplate"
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
            "Create page",
            "Get page",
            "Update page",
            "Query data source",
            "Search by title",
            "Get page as Markdown",
            "Append content",
            "Add comment");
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
    // The spec's basic scheme is only for the OAuth token exchange, which is not curated.
    assertThat(spec.at("/components/securitySchemes").size()).isEqualTo(1);
    assertThat(spec.at("/components/securitySchemes").has("bearerAuth")).isTrue();
    assertThat(spec.at("/paths").findValues("in"))
        .extracting(JsonNode::asText)
        .doesNotContain("header");
    assertThat(spec.at("/paths").findValues("$ref"))
        .extracting(JsonNode::asText)
        .doesNotContain("#/components/parameters/notionVersion");
  }

  @Test
  void offersAReusableNotionCredential() {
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
          assertThat(credential.properties().getLast().getBinding())
              .isEqualTo(new ConfigurationTemplateProperty("authentication.token"));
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
  void hidesTheInlineTokenOnceACredentialIsBound() {
    List<Property> authentication =
        template.properties().stream()
            .filter(p -> "authentication".equals(p.getGroup()))
            .filter(p -> !GenerateElementTemplate.REST_CREDENTIAL_INPUT.equals(p.getId()))
            .toList();

    assertThat(authentication)
        .extracting(Property::getId)
        .containsExactly(
            GenerateElementTemplate.CREDENTIAL_CHOOSER_ID,
            "authentication.type",
            "authentication.token");
    assertThat(authentication.subList(1, authentication.size()))
        .allSatisfy(p ->
            assertThat(p.getCondition())
                .isEqualTo(new IsEmpty(GenerateElementTemplate.CREDENTIAL_CHOOSER_ID, true)));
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
  void sendsEveryRequestToTheFixedNotionHost() {
    assertThat(property("baseUrl"))
        .isInstanceOf(HiddenProperty.class)
        .extracting(Property::getValue)
        .isEqualTo("https://api.notion.com");
    assertThat(property("url")).isInstanceOf(HiddenProperty.class);
    assertThat(property("url").getValue()).isEqualTo("= baseUrl + operationPath");
  }

  @Test
  void everyOperationSendsThePinnedNotionVersionAndNoOtherHeaders() {
    assertThat(template.properties())
        .filteredOn(p -> new ZeebeInput("headers").equals(p.getBinding()))
        .hasSize(GenerateElementTemplate.OPERATION_IDS.size())
        .allSatisfy(p -> {
          assertThat(p).isInstanceOf(HiddenProperty.class);
          assertThat(p.getValue()).isEqualTo("={\"Notion-Version\": \"2026-12-01\"}");
        });
    assertThat(template.properties())
        .extracting(Property::getId)
        .filteredOn(Objects::nonNull)
        .noneMatch(id -> id.contains("_header_") || id.contains("_query_"));
  }

  @Test
  void pinsTheLatestNotionVersionTheSpecAllows() throws Exception {
    JsonNode versions =
        new ObjectMapper()
            .readTree(Files.readString(GenerateElementTemplate.specPath()))
            .at("/components/parameters/notionVersion/schema/enum");

    // Versions are ISO dates, so the latest sorts last. A spec refresh that adds a newer version
    // fails here until the template is reviewed against it.
    assertThat(versions).isNotEmpty();
    String latest = null;
    for (JsonNode version : versions) {
      if (latest == null || version.asText().compareTo(latest) > 0) {
        latest = version.asText();
      }
    }
    assertThat(GenerateElementTemplate.NOTION_VERSION).isEqualTo(latest);
  }

  @Test
  void sendsNoQueryParametersAndNoMarkdownVersion() {
    // Notion-flavored Markdown is the default on 2026-12-01, and v1 returns an error.
    assertThat(template.properties())
        .filteredOn(p -> new ZeebeInput("queryParameters").equals(p.getBinding()))
        .hasSize(GenerateElementTemplate.OPERATION_IDS.size())
        .allSatisfy(p -> assertThat(p.getValue()).isEqualTo("={}"));
    assertThat(template.properties())
        .filteredOn(p -> p.getValue() instanceof String)
        .extracting(p -> (String) p.getValue())
        .noneMatch(value -> value.contains("markdown_version"));
  }

  @Test
  void queryAndSearchAppendThePropertiesToReturnToThePath() {
    assertThat(property("post-database-query_$path").getValue())
        .isEqualTo(
            "=\"/v1/data_sources/\" + data_source_id + \"/query\" + "
                + GenerateElementTemplate.FILTER_PROPERTIES_QUERY);
    assertThat(property("post-search_$path").getValue())
        .isEqualTo("=\"/v1/search\" + " + GenerateElementTemplate.FILTER_PROPERTIES_QUERY);
    for (String operation : List.of("post-database-query", "post-search")) {
      Property field = property(operation + "_filterProperties");
      assertThat(field.getBinding()).isEqualTo(new ZeebeInput("filterProperties"));
      assertThat(field.getOptional()).isFalse();
    }
    assertThat(template.properties())
        .filteredOn(p -> p.getId() != null && p.getId().endsWith("_filterProperties"))
        .hasSize(2);
  }

  @Test
  void propertiesToReturnBecomeAValidUrlThatKeepsEveryName() {
    // The runtime's host validation parses the URL with URI.create before the request. A raw
    // space in a property name made it reject the whole URL as an unknown host on SaaS.
    List<String> names =
        List.of(
            "title",
            "Task name",
            "R&D + Ops #1",
            "50%",
            "a\"b",
            "x[y]",
            "back\\slash",
            "^`{|}<>",
            "Prix (€)",
            "a=b?c/d",
            // Unicode spaces and control characters, which URI.create also rejects.
            "Task\u00A0name",
            "ideographic\u3000space",
            "tab\there",
            "line\nbreak",
            "carriage\rreturn",
            "nul\u0000char",
            "DEL\u007Fchar",
            "C1\u0085control");
    var engine = FeelEngineBuilder.forJava().build();
    String path =
        ((String) property("post-database-query_$path").getValue()).substring(1); // drop "="

    var result =
        engine.evaluateExpression(path, Map.of("data_source_id", "abc", "filterProperties", names));

    assertThat(result.isSuccess()).as(String.valueOf(result.failure())).isTrue();
    URI url = URI.create("https://api.notion.com" + result.result());
    assertThat(url.getHost()).isEqualTo("api.notion.com");
    assertThat(url.getRawPath()).isEqualTo("/v1/data_sources/abc/query");
    assertThat(url.getRawQuery().split("&"))
        .extracting(parameter -> {
          assertThat(parameter).startsWith("filter_properties=");
          return URLDecoder.decode(
              parameter.substring("filter_properties=".length()), StandardCharsets.UTF_8);
        })
        .containsExactlyElementsOf(names);
  }

  @Test
  void everyCodePointInAPropertyNameSurvivesAsAValidUrl() {
    // Sweeps every code point of the Basic Multilingual Plane, 256 per property name, plus some
    // supplementary ones, through the FEEL expression and URI.create, which the runtime's host
    // validation uses. A character missing from URL_ESCAPED_CODE_POINTS fails here.
    List<String> names = new ArrayList<>();
    for (int start = 0; start <= 0xFFFF; start += 256) {
      StringBuilder name = new StringBuilder();
      for (int codePoint = start; codePoint < start + 256; codePoint++) {
        if (!Character.isSurrogate((char) codePoint)) {
          name.appendCodePoint(codePoint);
        }
      }
      names.add(name.toString());
    }
    names.add(new StringBuilder().appendCodePoint(0x10000).appendCodePoint(0x1F389).toString());
    names.add(new StringBuilder().appendCodePoint(0xE0020).appendCodePoint(0x10FFFF).toString());
    var engine = FeelEngineBuilder.forJava().build();
    String path = ((String) property("post-search_$path").getValue()).substring(1);

    var result = engine.evaluateExpression(path, Map.of("filterProperties", names));

    assertThat(result.isSuccess()).as(String.valueOf(result.failure())).isTrue();
    URI url = URI.create("https://api.notion.com" + result.result());
    assertThat(url.getHost()).isEqualTo("api.notion.com");
    assertThat(url.getRawPath()).isEqualTo("/v1/search");
    // The URI is not rejected, and decoding the parameters returns every name unchanged.
    assertThat(url.getRawQuery().split("&"))
        .extracting(parameter ->
            URLDecoder.decode(
                parameter.substring("filter_properties=".length()), StandardCharsets.UTF_8))
        .containsExactlyElementsOf(names);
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
  void placeholdersOfFeelFieldsHaveNoEqualsSign() {
    // Modeler adds the "=" of a FEEL-required field itself, so a placeholder with one asks for
    // "==".
    assertThat(template.properties())
        .filteredOn(p -> p.getFeel() == FeelMode.required && p.getPlaceholder() != null)
        .hasSize(6)
        .allSatisfy(p -> assertThat(p.getPlaceholder()).as(p.getId()).doesNotStartWith("="));
  }

  @Test
  void noPropertiesToReturnAddNoQueryString() {
    var engine = FeelEngineBuilder.forJava().build();
    String path = ((String) property("post-search_$path").getValue()).substring(1);
    Map<String, Object> unset = new HashMap<>();
    unset.put("filterProperties", null);

    assertThat(engine.evaluateExpression(path, unset).result()).isEqualTo("/v1/search");
    assertThat(engine.evaluateExpression(path, Map.of("filterProperties", List.of())).result())
        .isEqualTo("/v1/search");
  }

  @Test
  void appendContentInsertsAtTheEndOfThePage() {
    assertThat(property("update-page-markdown_body").getValue())
        .isEqualTo(
            "={type: \"insert_content\", insert_content: {content: markdown, position: {type:"
                + " \"end\"}}}");
  }

  @Test
  void requestBodiesLeaveOutEmptyFields() {
    for (String operation : List.of("post-page", "post-database-query", "post-search")) {
      assertThat((String) property(operation + "_body").getValue())
          .as(operation)
          .startsWith("=context(get entries({")
          .endsWith("})[value != null])");
    }
    // Null inside page properties clears a property value, so Update page sends them as given.
    assertThat(property("patch-page_body").getValue()).isEqualTo("={properties: properties}");
  }

  @Test
  void everyOperationHasABodyExceptTheGets() {
    assertThat(template.properties())
        .filteredOn(p -> new ZeebeInput("body").equals(p.getBinding()))
        .allSatisfy(p -> assertThat(p).isInstanceOf(HiddenProperty.class))
        .extracting(p -> ((Equals) p.getCondition()).equals())
        .containsExactlyInAnyOrder(
            "post-page",
            "patch-page",
            "post-database-query",
            "post-search",
            "update-page-markdown",
            "create-a-comment");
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
    List<String> ids = properties.stream().map(Property::getId).toList();

    // Every hidden body and path must come after the visible fields of its operation that it reads.
    List<Property> derived =
        properties.stream()
            .filter(HiddenProperty.class::isInstance)
            .filter(p ->
                new ZeebeInput("body").equals(p.getBinding())
                    || new ZeebeInput("operationPath").equals(p.getBinding()))
            .toList();
    assertThat(derived).hasSize(GenerateElementTemplate.OPERATION_IDS.size() + 6);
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
    }
    assertThat(ids.indexOf("baseUrl")).isLessThan(ids.indexOf("url"));
    assertThat(derived)
        .allSatisfy(p -> assertThat(ids.indexOf(p.getId())).isLessThan(ids.indexOf("url")));
  }

  @ParameterizedTest
  @CsvSource({
    "1429989fe8ac4effbc8f57f56486db54, true",
    "1429989f-e8ac-4eff-bc8f-57f56486db54, true",
    "=pageId, true",
    "https://www.notion.so/Onboarding-1429989fe8ac4effbc8f57f56486db54, false",
    "1429989fe8ac4effbc8f57f56486db5, false"
  })
  void idFieldsAcceptNotionIdsWithOrWithoutDashes(String value, boolean valid) {
    for (String id :
        List.of(
            "retrieve-a-page_path_page_id",
            "patch-page_path_page_id",
            "retrieve-page-markdown_path_page_id",
            "update-page-markdown_path_page_id",
            "post-database-query_path_data_source_id",
            "post-page_parentId",
            "create-a-comment_pageId")) {
      Property property = property(id);
      assertThat(property.getConstraints().notEmpty()).as(id).isTrue();
      assertThat(Pattern.matches(property.getConstraints().pattern().value(), value))
          .as(id + " accepts " + value)
          .isEqualTo(valid);
    }
  }

  @Test
  void retriesDefaultToZero() {
    assertThat(property("retryCount").getValue()).isEqualTo("0");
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
