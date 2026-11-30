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
package io.camunda.connector.feel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.Map;
import org.junit.jupiter.api.Test;

class FeelEngineWrapperExceptionTest {

  private static final Map<String, Object> VARIABLES =
      Map.of(
          "request",
          Map.of(
              "body", Map.of("order", Map.of("id", "value-1")),
              "headers", Map.of("x-header", "value-2"),
              "params", Map.of("param", "value-3")));

  @Test
  void messageNamesTopLevelVariablesWithoutValues() {
    var exception = new FeelEngineWrapperException("boom", "=request.body.orderId", VARIABLES);

    assertThat(exception.getMessage())
        .isEqualTo(
            "Failed to evaluate expression '=request.body.orderId' with variables {request}. Reason: boom")
        .doesNotContain("value-");
  }

  @Test
  void failedEvaluationMessageHasNoVariableValues() {
    var evaluator = new FeelEngineWrapper();

    var thrown =
        catchThrowable(() ->
            evaluator.evaluateToJson(
                "={orderId: assert(request.body.orderId, request.body.orderId != null)}",
                VARIABLES,
                Map.of("correlationKey", "value-4")));

    assertThat(thrown)
        .isInstanceOf(FeelEngineWrapperException.class)
        // FeelEngineWrapper merges all variables into one HashMap before it throws
        .hasMessageMatching(
            "(?s).*with variables \\{(request, correlationKey|correlationKey, request)\\}\\..*")
        .hasMessageNotContaining("value-");
  }

  @Test
  void nonMapVariablesAreDescribedByTypeOnly() {
    record Response(String token) {}

    var exception =
        new FeelEngineWrapperException(
            "boom", "=x", new Object[] {new Response("value-5"), null, "raw"});

    assertThat(exception.getMessage())
        .contains("with variables [<Response>, null, <String>]")
        .doesNotContain("value-5", "raw");
  }
}
