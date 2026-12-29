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
package io.camunda.connector.runtime.core.intrinsic;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.client.api.command.ClientHttpException;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.document.jackson.IntrinsicFunctionExecutor;
import io.camunda.connector.document.jackson.IntrinsicFunctionParams;
import java.lang.reflect.InvocationTargetException;
import java.util.Arrays;

/**
 * An implementation of {@link IntrinsicFunctionExecutor} that discovers operations via the service
 * provider interface.
 */
public class DefaultIntrinsicFunctionExecutor implements IntrinsicFunctionExecutor {

  private final IntrinsicFunctionParameterBinder parameterBinder;
  private final IntrinsicFunctionRegistry registry;

  public DefaultIntrinsicFunctionExecutor(ObjectMapper mapper) {
    this.parameterBinder = new IntrinsicFunctionParameterBinder(mapper);
    this.registry = new ServiceLoaderIntrinsicFunctionRegistry();
  }

  @Override
  public Object execute(String functionName, IntrinsicFunctionParams params) {
    final var source = registry.getIntrinsicFunction(functionName);
    if (source == null) {
      throw new IllegalArgumentException("No intrinsic function found with name: " + functionName);
    }
    final var arguments = parameterBinder.bindParameters(source.method(), params);
    try {
      return source.method().invoke(source.provider(), arguments);
    } catch (Exception e) {
      // Reflection wraps whatever the function threw; report the function's own failure.
      final Throwable failure =
          e instanceof InvocationTargetException invocation
                  && invocation.getTargetException() != null
              ? invocation.getTargetException()
              : e;
      // The failure goes into the message, not only the cause chain: only the message is reported
      // with the job failure, so it is the one place an operator can see why the function failed.
      // It comes before the arguments, which can be long.
      throw new RuntimeException(
          "Failed to execute intrinsic function: "
              + functionName
              + ". Cause: "
              + describe(failure)
              + ". Arguments: "
              + Arrays.toString(arguments),
          failure);
    }
  }

  private static final int MAX_CHAIN_DEPTH = 10;

  /**
   * Describes a failure by the types in its cause chain and, where there is one, the HTTP status of
   * a client response or the numeric error code of a connector exception, which is not necessarily
   * an HTTP status. Exception text is deliberately left out: it can quote a redirect target, a
   * server response or a document field, none of which the secret redaction applied to the reported
   * message knows about. The text stays available in the cause chain.
   */
  private static String describe(Throwable failure) {
    final StringBuilder description = new StringBuilder();
    Throwable current = failure;
    for (int depth = 0; current != null && depth < MAX_CHAIN_DEPTH; depth++) {
      if (depth > 0) {
        description.append(" <- ");
      }
      description.append(current.getClass().getName());
      if (current instanceof ClientHttpException http) {
        description.append(" (HTTP ").append(http.code()).append(')');
      } else if (current instanceof ConnectorException connector
          // the HTTP client also uses 408 and 500 for failures with no such response, such as a
          // timeout; those wrap the underlying exception, while a returned status has no cause
          && connector.getCause() == null
          && connector.getErrorCode() != null
          && connector.getErrorCode().matches("\\d{3}")) {
        description.append(" (error code ").append(connector.getErrorCode()).append(')');
      }
      current = current.getCause() == current ? null : current.getCause();
    }
    return description.toString();
  }
}
