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

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.client.api.command.ClientException;
import io.camunda.client.api.command.ClientHttpException;
import io.camunda.connector.runtime.core.secret.SecretReferenceResolver.SecretResolutionFailedException;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import org.apache.hc.core5.http.ConnectionClosedException;
import org.apache.hc.core5.http.NoHttpResponseException;
import org.junit.jupiter.api.Test;

class TransientActivationFailureTest {

  private static RuntimeException wrapped(Throwable cause) {
    return new RuntimeException("Failed to bind process instance properties", cause);
  }

  @Test
  void clusterUnavailableIsTransient() {
    assertThat(TransientActivationFailure.isCause(wrapped(new ClientHttpException(503, "x"))))
        .isTrue();
    assertThat(
            TransientActivationFailure.isCause(
                wrapped(new ClientException(new SocketTimeoutException("10 SECONDS")))))
        .isTrue();
    assertThat(TransientActivationFailure.isCause(wrapped(new ConnectException("refused"))))
        .isTrue();
    assertThat(
            TransientActivationFailure.isCause(
                wrapped(new SecretResolutionFailedException(1, "ClientException"))))
        .isTrue();
  }

  @Test
  void connectionDroppedByTheClusterIsTransient() {
    assertThat(
            TransientActivationFailure.isCause(
                wrapped(
                    new ClientException(
                        new ConnectionClosedException("Connection closed by peer")))))
        .isTrue();
    assertThat(
            TransientActivationFailure.isCause(
                wrapped(new ClientException(new NoHttpResponseException("no response")))))
        .isTrue();
    assertThat(
            TransientActivationFailure.isCause(
                wrapped(new ClientException(new SocketException("Connection reset")))))
        .isTrue();
  }

  @Test
  void configurationErrorIsNotTransient() {
    assertThat(TransientActivationFailure.isCause(wrapped(new ClientHttpException(400, "x"))))
        .isFalse();
    assertThat(TransientActivationFailure.isCause(new IllegalArgumentException("bad expression")))
        .isFalse();
  }
}
