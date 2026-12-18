/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. Camunda licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.camunda.connector.http.rest.templates;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import io.camunda.connector.feel.LocalFeelExpressionEvaluator;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The REST connector reads its inputs by name. Zeebe fills an input that the template does not map
 * from the process variable of the same name, so a process variable called {@code url} or {@code
 * authenticationConfiguration} would redirect a request that carries a reusable credential, or
 * replace the credential.
 */
class TemplateUnmappedInputsTest {

  private static final LocalFeelExpressionEvaluator FEEL = new LocalFeelExpressionEvaluator();

  private static final String CHOOSER = "serviceAuthenticationConfiguration";
  private static final String REST_CREDENTIAL_INPUT = "authenticationConfiguration";

  // The hand-written and generated single-service templates, current version only.
  static Stream<String> credentialTemplates() throws Exception {
    try (Stream<Path> modules = Files.list(Path.of("../.."))) {
      return modules
          .map(module -> module.resolve("element-templates"))
          .filter(Files::isDirectory)
          .flatMap(TemplateUnmappedInputsTest::jsonFiles)
          .filter(file -> inputs(file).stream().anyMatch(input -> name(input).equals(CHOOSER)))
          .map(Path::toString)
          .sorted()
          .toList()
          .stream();
    }
  }

  private static Stream<Path> jsonFiles(Path directory) {
    try (Stream<Path> files = Files.list(directory)) {
      return files.filter(file -> file.toString().endsWith(".json")).toList().stream();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  // The REST connector prefers authenticationConfiguration over the service credential and over the
  // inline authentication, so a process variable of that name would send another credential.
  @ParameterizedTest
  @MethodSource("credentialTemplates")
  void restCredentialInputIsAlwaysMappedToNull(String templateFile) {
    List<JsonNode> mapped =
        inputs(Path.of(templateFile)).stream()
            .filter(input -> name(input).equals(REST_CREDENTIAL_INPUT))
            .toList();

    assertThat(mapped).hasSize(1);
    assertThat(mapped.getFirst().path("type").asText()).isEqualTo("Hidden");
    assertThat(mapped.getFirst().path("value").asText()).isEqualTo("=null");
    assertThat(mapped.getFirst().has("condition")).isFalse();
  }

  // An inline url wins over the credential's address. These templates send the address as
  // relativeUrl once a credential is chosen, so url must be mapped to null in that case, not left
  // to
  // a process variable named url.
  @ParameterizedTest
  @MethodSource("credentialTemplates")
  void urlIsMappedToNullWhenACredentialSendsTheRelativeUrl(String templateFile) {
    List<JsonNode> inputs = inputs(Path.of(templateFile));
    if (inputs.stream().noneMatch(input -> name(input).equals("relativeUrl"))) {
      return;
    }

    List<JsonNode> nullUrls =
        inputs.stream()
            .filter(input -> name(input).equals("url"))
            .filter(input -> input.path("type").asText().equals("Hidden"))
            .filter(input -> input.path("value").asText().equals("=null"))
            .filter(input -> input.path("condition").path("property").asText().equals(CHOOSER))
            .filter(input -> !input.path("condition").path("isEmpty").asBoolean(true))
            .toList();

    assertThat(nullUrls).hasSize(1);
  }

  // Modeler writes no input for an empty optional field, so an empty chooser would leave the
  // process variable of that name to replace the inline authentication. Without "optional", an
  // empty
  // chooser is mapped without a source, which Zeebe evaluates to null.
  @ParameterizedTest
  @MethodSource("credentialTemplates")
  void credentialChooserIsNotOptional(String templateFile) {
    List<JsonNode> choosers =
        inputs(Path.of(templateFile)).stream()
            .filter(input -> name(input).equals(CHOOSER))
            .toList();

    assertThat(choosers).hasSize(1);
    assertThat(choosers.getFirst().path("optional").asBoolean()).isFalse();
  }

  // The request is built from these inputs by hidden expressions. An optional field that is left
  // empty is not mapped, so the process variable of that name would be read instead.
  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "servicenow/element-templates/servicenow-connector.json|headers,sysparm_query,sysparm_fields,sysparm_limit",
        "servicenow/element-templates/servicenow-incident-connector.json|headers,sysparm_query,sysparm_fields,sysparm_limit",
        "servicenow/element-templates/servicenow-flow-starter-connector.json|headers,queryParameters"
      })
  void serviceNowInputsTheRequestIsBuiltFromAreNotOptional(String templateFile, String names) {
    List<String> checked = List.of(names.split(","));
    List<JsonNode> inputs = inputs(Path.of("../../" + templateFile));
    List<String> optional = new ArrayList<>();
    for (JsonNode input : inputs) {
      if (checked.contains(name(input)) && input.path("optional").asBoolean()) {
        optional.add(name(input));
      }
    }

    // A name that is not mapped at all falls back to the process variable as well.
    assertThat(inputs.stream().map(TemplateUnmappedInputsTest::name).toList()).containsAll(checked);
    assertThat(optional).isEmpty();
  }

  // The body is the payload field of the selected table. The other tables' payload fields are
  // hidden, so they are not mapped, and a process variable named like one of them must not become
  // the body.
  @ParameterizedTest
  @ValueSource(strings = {"servicenow-connector.json", "servicenow-incident-connector.json"})
  void serviceNowBodyComesFromTheSelectedTableOnly(String templateFile) {
    Map<String, Object> variables = new HashMap<>();
    variables.put("targetTable", "incident");
    variables.put("body_incident", Map.of("short_description", "typed"));
    variables.put("body_sc_req_item", Map.of("short_description", "from-process-variable"));

    Object body = FEEL.evaluate(serviceNowExpression(templateFile, "body"), variables);

    assertThat(body).isEqualTo(Map.of("short_description", "typed"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"servicenow-connector.json", "servicenow-incident-connector.json"})
  void serviceNowBodyIsNullWhenTheSelectedPayloadIsEmpty(String templateFile) {
    Map<String, Object> variables = new HashMap<>();
    variables.put("targetTable", "incident");
    variables.put("body_incident", null);
    variables.put("body_change_request", Map.of("short_description", "from-process-variable"));

    Object body = FEEL.evaluate(serviceNowExpression(templateFile, "body"), variables);

    assertThat(body).isNull();
  }

  // The record ID is the field of the selected operation. The fields of the other operations are
  // hidden, so they are not mapped, and a process variable named like one of them must not be
  // appended to the URL.
  @ParameterizedTest
  @CsvSource({
    "servicenow-connector.json,create,/api/now/table/incident",
    "servicenow-connector.json,update,/api/now/table/incident/update-id",
    "servicenow-connector.json,delete,/api/now/table/incident/delete-id",
    "servicenow-incident-connector.json,create,/api/now/table/incident",
    "servicenow-incident-connector.json,read,/api/now/table/incident/read-id",
    "servicenow-incident-connector.json,update,/api/now/table/incident/update-id",
    "servicenow-incident-connector.json,delete,/api/now/table/incident/delete-id"
  })
  void serviceNowRecordIdComesFromTheSelectedOperationOnly(
      String templateFile, String operation, String expected) {
    Map<String, Object> variables = new HashMap<>();
    variables.put("operationGroup", operation);
    variables.put("targetTable", "incident");
    variables.put("readTarget", "read-id");
    variables.put("updateTarget", "update-id");
    variables.put("deleteTarget", "delete-id");

    Object relativeUrl =
        FEEL.evaluate(serviceNowExpression(templateFile, "relativeUrl"), variables);

    assertThat(relativeUrl).isEqualTo(expected);
  }

  // queryParameters is read by name. An operation that does not map it would append the query
  // parameters of a process variable of that name.
  @ParameterizedTest
  @ValueSource(
      strings = {
        "uipath/element-templates/uipath-connector.json",
        "blue-prism/element-templates/blue-prism-connector.json"
      })
  void queryParametersAreMappedForEveryOperation(String templateFile) {
    List<JsonNode> inputs = inputs(Path.of("../../" + templateFile));
    List<String> operations = new ArrayList<>();
    inputs.stream()
        .filter(input -> name(input).equals("operationType"))
        .forEach(
            input -> input.path("choices").forEach(c -> operations.add(c.path("value").asText())));
    assertThat(operations).isNotEmpty();

    List<String> unmapped = new ArrayList<>();
    for (String operation : operations) {
      boolean mapped =
          inputs.stream()
              .filter(input -> name(input).equals("queryParameters"))
              .anyMatch(input -> {
                JsonNode condition = input.path("condition");
                if (condition.isMissingNode()) {
                  return true;
                }
                for (JsonNode value : condition.path("oneOf")) {
                  if (value.asText().equals(operation)) {
                    return true;
                  }
                }
                return false;
              });
      if (!mapped) {
        unmapped.add(operation);
      }
    }

    assertThat(unmapped).isEmpty();
  }

  private static String serviceNowExpression(String templateFile, String input) {
    List<JsonNode> expressions =
        inputs(Path.of("../../servicenow/element-templates/" + templateFile)).stream()
            .filter(property -> name(property).equals(input))
            .filter(property -> property.path("type").asText().equals("Hidden"))
            .toList();
    assertThat(expressions).hasSize(1);
    return expressions.getFirst().path("value").asText();
  }

  private static List<JsonNode> inputs(Path templateFile) {
    try {
      JsonNode template =
          ConnectorsObjectMapperSupplier.getCopy().readTree(new File(templateFile.toString()));
      List<JsonNode> inputs = new ArrayList<>();
      for (JsonNode property : template.path("properties")) {
        if (property.path("binding").path("type").asText().equals("zeebe:input")) {
          inputs.add(property);
        }
      }
      return inputs;
    } catch (Exception e) {
      throw new IllegalStateException(templateFile.toString(), e);
    }
  }

  private static String name(JsonNode input) {
    return input.path("binding").path("name").asText();
  }
}
