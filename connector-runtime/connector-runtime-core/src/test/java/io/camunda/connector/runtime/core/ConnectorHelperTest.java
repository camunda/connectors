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
package io.camunda.connector.runtime.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import io.camunda.connector.runtime.core.outbound.ErrorExpressionJobContext;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

class ConnectorHelperTest {

  @Test
  void binaryValueInResponseIsBase64AndExposesNoJavaObjectInResultExpression() {
    // A binary value (DynamoDB B attribute, AMQP header, Avro bytes, JDBC binary column) must not
    // reach FEEL as a Java object: from a raw object an expression can walk to a class loader.
    Object response = List.of(Map.of("bin", new byte[] {1, 2, 3}));

    var result =
        ConnectorHelper.createOutputVariables(
            response, null, "={b: response[1].bin, t: response[1].bin.class.name}");

    assertThat(result).containsEntry("b", "AQID");
    assertThat(result.get("t")).isNull();
  }

  @Test
  void binaryValueInResponseCannotReachAClassLoaderInResultExpression() {
    Object response = List.of(Map.of("bin", new byte[] {1, 2, 3}));
    String expression =
        "={n: {c: response[1].bin.class, l: c.module.layer, pl: l.findLoader(\"java.sql\"), "
            + "tc: pl.loadClass(\"java.lang.Thread\"), t: tc.newInstance, "
            + "cl: t.contextClassLoader, n: cl.toString}.n}";

    org.junit.jupiter.api.Assertions.assertThrows(
        io.camunda.connector.feel.FeelEngineWrapperException.class,
        () -> ConnectorHelper.createOutputVariables(response, null, expression));
  }

  @Test
  void feelEngineWrapperTest() throws JsonProcessingException {
    final var jsonDeserialized = Map.of("data", LocalDate.of(2024, 1, 1));
    Assertions.assertThat(
            ConnectorHelper.FEEL_ENGINE_WRAPPER.evaluateToJson("{res: data}", jsonDeserialized))
        .isEqualTo("{\"res\":\"2024-01-01\"}");

    final var jsonDeserialized2 =
        Map.of(
            "data",
            List.of(
                Map.of("date", LocalDate.of(2024, 1, 1), "attr", "value1"),
                Map.of("date", LocalDate.of(2024, 2, 1), "attr", "value2")));
    final var actual =
        ConnectorHelper.OBJECT_MAPPER.readValue(
            ConnectorHelper.FEEL_ENGINE_WRAPPER.evaluateToJson(
                """
                {
                	res1: data[item.attr = "value1"][1].date,
                                res2: "hallo" + res1,
                                res3: 1 + 2,
                	res4: data[item.date = "2024-02-01"][1].attr,
                	res5: data[date(item.date) = date("2024-02-01")][1].attr,
                	res6: today()
                }
                """,
                jsonDeserialized2),
            new TypeReference<Map<String, Object>>() {});
    Assertions.assertThat(actual)
        .contains(
            Map.entry("res1", "2024-01-01"),
            Map.entry("res2", "hallo2024-01-01"),
            Map.entry("res3", 3),
            Map.entry("res4", "value2"),
            Map.entry("res5", "value2"),
            Map.entry("res6", LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)));
  }

  @Test
  void ensureCanNotProduceIntrinsicFunction() {
    final String resultExpression =
        """
        {
          "camunda.function.type": myfun,
          "params": ["test"]
        }
        """;
    final Map<String, String> context = Map.of("myfun", "test");
    final var exception =
        assertThrows(
            IllegalArgumentException.class,
            () -> ConnectorHelper.createOutputVariables(context, null, resultExpression));

    assertThat(exception)
        .hasMessageContaining(
            "The connector result contains a forbidden literal 'camunda.function.type'");
  }

  @Test
  void ensureErrorExpressionCanNotProduceIntrinsicFunction() {
    final Object responseContent =
        Map.of("camunda.function.type", "myfun", "params", List.of("test"));
    final String errorExpression = "=bpmnError(\"CODE\", \"msg\", {leaked: response})";
    final Map<String, String> jobHeaders =
        Map.of(Keywords.ERROR_EXPRESSION_KEYWORD, errorExpression);
    final ErrorExpressionJobContext jobContext =
        new ErrorExpressionJobContext(new ErrorExpressionJobContext.ErrorExpressionJob(3));

    final var exception =
        assertThrows(
            IllegalArgumentException.class,
            () -> ConnectorHelper.examineErrorExpression(responseContent, jobHeaders, jobContext));

    assertThat(exception)
        .hasMessageContaining(
            "The connector result contains a forbidden literal 'camunda.function.type'");
  }

  @Test
  void resultVariableRejectsAForbiddenLiteralInTheResponseContent() {
    // security-testing-findings#275: with resultVariableName alone (no resultExpression),
    // verifyNoForbiddenLiterals previously never ran at all, so a webhook payload shaped like an
    // intrinsic-function call was written straight into a process variable, unchecked.
    Object responseContent =
        Map.of(
            "probe",
            Map.of(
                "camunda.function.type",
                "createLink",
                "params",
                List.of(Map.of("camunda.document.type", "camunda"), "PT1H")));

    final var exception =
        assertThrows(
            IllegalArgumentException.class,
            () -> ConnectorHelper.createOutputVariables(responseContent, "hookResult", null));

    assertThat(exception)
        .hasMessageContaining(
            "The connector result contains a forbidden literal 'camunda.function.type'");
  }

  @Test
  void resultVariableAllowsOrdinaryResponseDataWithoutALiteral() {
    Object responseContent = Map.of("status", "ok", "count", 3);

    Map<String, Object> result =
        ConnectorHelper.createOutputVariables(responseContent, "hookResult", null);

    assertThat(result).containsEntry("hookResult", responseContent);
  }

  @Test
  void shouldHandleEmptyResponseBody() {
    // given - simulates HTTP response with empty/null body
    final String resultExpression = "={\"status\": response.status}";
    final Object responseContent = null;

    // when - should not throw exception even though responseContent is null
    final var actual =
        ConnectorHelper.createOutputVariables(responseContent, null, resultExpression);

    // then - should evaluate successfully with null values
    assertThat(actual).containsEntry("status", null);
  }
}
