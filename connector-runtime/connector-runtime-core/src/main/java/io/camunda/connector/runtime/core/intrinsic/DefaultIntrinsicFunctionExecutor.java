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
import io.camunda.connector.document.jackson.IntrinsicFunctionExecutor;
import io.camunda.connector.document.jackson.IntrinsicFunctionParams;
import java.lang.reflect.InvocationTargetException;
import java.util.Arrays;
import java.util.regex.Pattern;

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
      // The failure goes into the message, not only the cause chain: only the message is redacted
      // of secrets and reported with the job failure, so it is the one place an operator can see
      // why the function failed. The failure comes before the arguments, which can be long.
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

  // A failure can quote a URL it was redirected to or called, and such a URL may carry a signed
  // token that redaction of known secret values would not recognise.
  private static final Pattern URL = Pattern.compile("[a-zA-Z][a-zA-Z0-9+.-]*://[^\\s'\"<>)]+");

  private static String describe(Throwable failure) {
    final String message = failure.getMessage();
    return message == null
        ? failure.getClass().getName()
        : failure.getClass().getName() + ": " + URL.matcher(message).replaceAll("<url>");
  }
}
