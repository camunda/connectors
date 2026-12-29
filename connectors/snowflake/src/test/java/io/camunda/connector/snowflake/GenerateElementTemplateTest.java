/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.snowflake;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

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
import java.nio.file.Files;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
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
            "element-templates/snowflake-connector.json is stale -- rerun `mvn -pl"
                + " connectors/snowflake test-compile exec:java"
                + " -Dexec.mainClass=io.camunda.connector.snowflake.GenerateElementTemplate"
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
  void offersEverySqlApiOperation() {
    DropdownProperty operation = (DropdownProperty) property("operationId");

    assertThat(operation.getChoices())
        .extracting(DropdownChoice::value)
        .containsExactly("SubmitStatement", "GetStatementStatus", "CancelStatement");
    assertThat(operation.getChoices())
        .extracting(DropdownChoice::name)
        .containsExactly("Run SQL statement", "Get statement status", "Cancel statement");
    assertThat(template.presets())
        .extracting(p -> p.properties().get("operationId"))
        .containsExactlyElementsOf(GenerateElementTemplate.OPERATION_IDS);
  }

  @Test
  void openApiGeneratorSupportsEveryOperationOfTheSpec() throws Exception {
    var source = GenerateElementTemplate.generationSource();

    assertThat(new OpenApiOutboundTemplateGenerator(false).operations(source))
        .hasSize(GenerateElementTemplate.OPERATION_IDS.size())
        .allSatisfy(op -> assertThat(op.supported()).as(op.id()).isTrue());
    assertThat(GenerateElementTemplate.patchedSpec().at("/paths").size())
        .as("operations in the spec")
        .isEqualTo(GenerateElementTemplate.OPERATION_IDS.size());
  }

  @Test
  void offersReusableSnowflakeCredential() {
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
          // The full account URL, saved as the ServiceAuthenticationConfiguration base URL.
          assertThat(credential.properties().get(1).getBinding())
              .isEqualTo(new ConfigurationTemplateProperty("baseUrl"));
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
              assertThat(chooser.getConstraints()).isNull();
            });
  }

  @Test
  void hidesInlineAuthenticationOnceACredentialIsBound() {
    List<Property> authentication =
        template.properties().stream()
            .filter(p -> "authentication".equals(p.getGroup()))
            .filter(p -> !GenerateElementTemplate.REST_CREDENTIAL_INPUT.equals(p.getId()))
            .toList();

    // The chooser, the inline token, then the account URL below it. A credential holds both.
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
  }

  @Test
  void alwaysMapsTheRestConnectorsCredentialToNull() {
    assertThat(property(GenerateElementTemplate.REST_CREDENTIAL_INPUT))
        .isInstanceOf(HiddenProperty.class)
        .satisfies(p -> {
          assertThat(p.getValue()).isEqualTo("=null");
          assertThat(p.getBinding())
              .isEqualTo(new ZeebeInput(GenerateElementTemplate.REST_CREDENTIAL_INPUT));
          assertThat(p.getCondition()).isNull();
        });
  }

  @Test
  void neverSendsTheTokenTypeHeaderOrAsksForHeaders() {
    assertThat(template.properties())
        .extracting(Property::getId)
        .filteredOn(Objects::nonNull)
        .noneMatch(id -> id.contains("_header_"));
    assertThat(template.properties())
        .filteredOn(p -> new ZeebeInput("headers").equals(p.getBinding()))
        .hasSize(3)
        .allSatisfy(p -> {
          assertThat(p).isInstanceOf(HiddenProperty.class);
          assertThat(p.getValue()).isEqualTo(GenerateElementTemplate.HEADERS);
        });
    assertThat(GenerateElementTemplate.HEADERS).doesNotContain("X-Snowflake");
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
    // process variable cannot replace the account URL.
    assertThat(template.properties())
        .filteredOn(p -> new ZeebeInput("url").equals(p.getBinding()))
        .extracting(Property::getValue, Property::getCondition)
        .containsExactlyInAnyOrder(
            tuple("= baseUrl + operationPath", noCredential), tuple("=null", credentialChosen));
  }

  @ParameterizedTest
  // value, valid on the task, valid in the credential
  @CsvSource({
    "https://myorg-myaccount.snowflakecomputing.com, true, true",
    "https://xy12345.eu-central-1.privatelink.snowflakecomputing.com, true, true",
    // Credential values are never FEEL.
    "=snowflakeAccountUrl, true, false",
    "=x, true, false",
    // Credential forms offer camunda.secrets.NAME for every field; the task field takes FEEL.
    "camunda.secrets.SNOWFLAKE_ACCOUNT_URL, false, true",
    "camunda.secrets.snowflake-account-url, false, true",
    "camunda.secrets., false, false",
    "camunda.secrets.ACCOUNT/api, false, false",
    // The runtime rejects the legacy secret syntax in a credential.
    "{{secrets.SNOWFLAKE_ACCOUNT_URL}}, false, false",
    "secrets.SNOWFLAKE_ACCOUNT_URL, false, false",
    "https://myorg-myaccount.snowflakecomputing.com/, false, false",
    "https://myorg-myaccount.snowflakecomputing.com/api/v2, false, false",
    "https://h/path, false, false",
    "https://myorg-myaccount.snowflakecomputing.com#account, false, false",
    "https://myorg-myaccount.snowflakecomputing.com?region=eu, false, false",
    "http://myorg-myaccount.snowflakecomputing.com, false, false",
    "myorg-myaccount, false, false"
  })
  void accountUrlIsARequiredHostWithoutAPath(
      String value, boolean validOnTask, boolean validInCredential) {
    Property accountUrl = property("baseUrl");

    assertThat(accountUrl.getValue()).isNull();
    assertThat(accountUrl.getConstraints().notEmpty()).isTrue();
    assertThat(Pattern.matches(accountUrl.getConstraints().pattern().value(), value))
        .isEqualTo(validOnTask);

    Property credentialAccountUrl =
        GenerateElementTemplate.credentialType().properties().stream()
            .filter(p -> "baseUrl".equals(p.getId()))
            .findFirst()
            .orElseThrow();
    assertThat(credentialAccountUrl.getConstraints().notEmpty()).isTrue();
    assertThat(Pattern.matches(credentialAccountUrl.getConstraints().pattern().value(), value))
        .isEqualTo(validInCredential);
  }

  @Test
  void parametersHaveNoExampleValuesAsDefaults() {
    assertThat(template.properties())
        .filteredOn(p -> "parameters".equals(p.getGroup()))
        .filteredOn(p -> !(p instanceof HiddenProperty))
        .hasSize(8)
        .allSatisfy(p -> {
          assertThat(p.getTooltip()).as("tooltip of %s", p.getId()).isNotBlank();
          assertThat(p.getDescription()).as("description of %s", p.getId()).isNull();
          if (p instanceof DropdownProperty) {
            // Snowflake's own defaults, so a non-optional dropdown changes nothing.
            assertThat(p.getValue())
                .as("value of %s", p.getId())
                .isEqualTo(p.getId().endsWith("_async") ? "false" : "true");
          } else {
            assertThat(p.getValue()).as("default value of %s", p.getId()).isNull();
          }
        });
  }

  @Test
  void everyParameterAlwaysMapsItsInputSoProcessVariablesCannotLeakIn() {
    assertThat(template.properties())
        .filteredOn(p -> "parameters".equals(p.getGroup()))
        .filteredOn(p -> !(p instanceof HiddenProperty))
        .allSatisfy(p -> assertThat(p.getOptional()).as("optional of %s", p.getId()).isFalse());
  }

  @Test
  void parametersThatMayStayEmptyHaveNoPattern() {
    // Modeler tests a pattern against the string "undefined" when a non-optional field is empty,
    // so a pattern on these fields would always show a validation error.
    assertThat(template.properties())
        .filteredOn(p -> "parameters".equals(p.getGroup()))
        .filteredOn(p -> !(p instanceof HiddenProperty))
        .filteredOn(p -> p.getConstraints() == null || !p.getConstraints().notEmpty())
        .isNotEmpty()
        .allSatisfy(p ->
            assertThat(p.getConstraints() == null ? null : p.getConstraints().pattern())
                .as("pattern of %s", p.getId())
                .isNull());
  }

  @ParameterizedTest
  @CsvSource({
    "GetStatementStatus_path_statementHandle, 01b2c3d4-0000-1111-0000-000000000001, true",
    "GetStatementStatus_path_statementHandle, =handle, true",
    "GetStatementStatus_path_statementHandle, /api/v2/statements/01b2c3d4-0000-1111-0000-000000000001, false",
    "CancelStatement_path_statementHandle, '', false"
  })
  void typedParametersRejectInvalidValues(String id, String value, boolean valid) {
    Property parameter = property(id);

    assertThat(parameter.getConstraints().notEmpty()).isTrue();
    assertThat(Pattern.matches(parameter.getConstraints().pattern().value(), value))
        .isEqualTo(valid);
  }

  @Test
  void dropsUnsetQueryParameters() {
    assertThat(template.properties())
        .filteredOn(p -> new ZeebeInput("queryParameters").equals(p.getBinding()))
        .extracting(p -> (String) p.getValue())
        .hasSize(3)
        .allSatisfy(value ->
            assertThat(value).startsWith("=context(get entries({").endsWith("})[value != null])"));
  }

  @Test
  void runStatementBodyPointsToBindings() {
    List<Property> bodies =
        template.properties().stream()
            .filter(p -> "requestBody".equals(p.getGroup()))
            .filter(p -> !(p instanceof HiddenProperty))
            .toList();

    assertThat(bodies)
        .singleElement()
        .satisfies(body -> {
          assertThat(body.getId()).isEqualTo("SubmitStatement_body");
          assertThat(body.getValue()).isNull();
          assertThat(body.getConstraints().notEmpty()).isTrue();
          assertThat(body.getPlaceholder())
              .startsWith("{")
              .contains("bindings", "?", "value: string(");
          assertThat(body.getTooltip())
              .contains("bindings", "never concatenate", "must be strings", "HTTP 202");
        });
  }

  @Test
  void placeholdersOfFeelFieldsHaveNoEqualsSign() {
    // Modeler adds the "=" of a FEEL-required field itself, so a placeholder with one asks for
    // "==".
    assertThat(template.properties())
        .filteredOn(p -> p.getFeel() == FeelMode.required && p.getPlaceholder() != null)
        .hasSize(1)
        .allSatisfy(p -> assertThat(p.getPlaceholder()).as(p.getId()).doesNotStartWith("="));
  }

  @Test
  void cancelStatementMapsTheBodyToNullSoABodyProcessVariableIsNotSent() {
    assertThat(property("CancelStatement_body"))
        .isInstanceOf(HiddenProperty.class)
        .satisfies(body -> {
          assertThat(body.getValue()).isEqualTo("=null");
          assertThat(body.getBinding()).isEqualTo(new ZeebeInput("body"));
          assertThat(body.getCondition()).isEqualTo(new Equals("operationId", "CancelStatement"));
        });
  }

  @Test
  void readTimeoutOutlastsSnowflakesSynchronousWait() {
    assertThat(property("connectionTimeoutInSeconds").getValue()).isEqualTo(20);
    assertThat((Integer) property("readTimeoutInSeconds").getValue()).isGreaterThan(45);
  }

  @Test
  void doesNotRetryByDefault() {
    assertThat(property("retryCount").getValue()).isEqualTo("0");
    assertThat(property("retryCount").getDescription()).isNull();
  }

  private static Property property(String id) {
    return template.properties().stream()
        .filter(p -> Objects.equals(id, p.getId()))
        .findFirst()
        .orElseThrow(() -> new AssertionError("No property " + id));
  }
}
