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
package io.camunda.connector.runtime.inbound.executable;

import io.camunda.client.api.command.ClientHttpException;
import io.camunda.connector.runtime.core.secret.SecretReferenceResolver.SecretResolutionFailedException;
import java.io.InterruptedIOException;
import java.net.SocketException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import org.apache.hc.core5.http.ConnectionClosedException;
import org.apache.hc.core5.http.NoHttpResponseException;

/**
 * Tells whether an activation failed for a reason that goes away on its own: the cluster could not
 * answer for a while (for example the FEEL evaluation in {@code bindProperties} while partitions
 * have no leader), or a connection failed, was dropped or timed out. A problem in the connector
 * configuration, such as an invalid FEEL expression, is not transient.
 */
final class TransientActivationFailure {

  private static final Set<Integer> RETRYABLE_HTTP_CODES = Set.of(429, 502, 503, 504);

  private TransientActivationFailure() {}

  static boolean isCause(Throwable throwable) {
    Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    for (var t = throwable; t != null && seen.add(t); t = t.getCause()) {
      // carries no cause on purpose (the client error could echo secret data); it means the
      // cluster could not give a definitive answer, which is transient by its own definition
      if (t instanceof SecretResolutionFailedException) {
        return true;
      }
      if (t instanceof ClientHttpException http) {
        return RETRYABLE_HTTP_CODES.contains(http.code());
      }
      // InterruptedIOException covers socket and connect timeouts; SocketException covers a
      // refused or reset connection; a pod shutting down closes keep-alive connections, which
      // the HTTP client reports as ConnectionClosedException or NoHttpResponseException
      if (t instanceof InterruptedIOException
          || t instanceof SocketException
          || t instanceof ConnectionClosedException
          || t instanceof NoHttpResponseException
          || t instanceof TimeoutException) {
        return true;
      }
    }
    return false;
  }
}
