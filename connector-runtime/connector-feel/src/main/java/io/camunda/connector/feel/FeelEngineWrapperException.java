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

import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

/** Exception class indicating issues in a {@link LocalFeelExpressionEvaluator} call */
public class FeelEngineWrapperException extends RuntimeException {

  private final String reason;

  private final String expression;

  public FeelEngineWrapperException(
      final String reason, final String expression, final Object context) {
    this(reason, expression, context, null);
  }

  public FeelEngineWrapperException(
      final String reason,
      final String expression,
      final Object context,
      final Throwable throwable) {
    super(
        String.format(
            "Failed to evaluate expression '%s' with variables %s. Reason: %s",
            expression, describeContext(context), reason),
        throwable);
    this.reason = reason;
    this.expression = expression;
  }

  /**
   * Names the top-level variables of the evaluation context, never their values: the context can be
   * a whole webhook request (credentials in headers and query parameters) or a connector response,
   * and this message reaches activity logs, incidents, logs and HTTP responses.
   */
  static String describeContext(final Object context) {
    final String described =
        context instanceof Object[] array
            ? Arrays.stream(array)
                .map(FeelEngineWrapperException::describeVariables)
                .collect(Collectors.joining(", ", "[", "]"))
            : describeVariables(context);
    return described.length() > 500 ? described.substring(0, 500) + "...(truncated)" : described;
  }

  private static String describeVariables(final Object variables) {
    if (variables == null) {
      return "null";
    }
    if (variables instanceof Map<?, ?> map) {
      return map.keySet().stream().map(String::valueOf).collect(Collectors.joining(", ", "{", "}"));
    }
    return "<" + variables.getClass().getSimpleName() + ">";
  }

  public String getReason() {
    return reason;
  }

  public String getExpression() {
    return expression;
  }
}
