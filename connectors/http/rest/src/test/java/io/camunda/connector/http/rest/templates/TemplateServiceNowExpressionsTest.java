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
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The ServiceNow templates build the body and the record ID in hidden FEEL expressions. They read
 * the fields of every table and of every operation, but only those of the selected one are mapped:
 * the others are hidden. A hidden field is not mapped, so a process variable of that name would be
 * read instead.
 */
class TemplateServiceNowExpressionsTest {

  private static final LocalFeelExpressionEvaluator FEEL = new LocalFeelExpressionEvaluator();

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
