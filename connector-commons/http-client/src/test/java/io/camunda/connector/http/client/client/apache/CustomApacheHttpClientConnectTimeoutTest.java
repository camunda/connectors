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
package io.camunda.connector.http.client.client.apache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.http.client.mapper.ResponseMappers;
import io.camunda.connector.http.client.model.HttpClientRequest;
import io.camunda.connector.http.client.model.HttpMethod;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.NoRouteToHostException;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class CustomApacheHttpClientConnectTimeoutTest {

  // TEST-NET-1 (RFC 5737): reserved for documentation, so no host answers the connection attempt
  private static final String UNREACHABLE_URL = "http://192.0.2.1:8080/";

  private final CustomApacheHttpClient httpClient = new CustomApacheHttpClient();

  @Test
  @Timeout(value = 15, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
  void shouldFailWithinConnectionTimeout_whenHostDoesNotAnswer() {
    var e = executeWithOneSecondConnectionTimeout(UNREACHABLE_URL);

    // Some networks reject the address at once instead of dropping the packets
    assumeFalse(
        e.getCause() instanceof ConnectException || e.getCause() instanceof NoRouteToHostException,
        "The network rejects connections to " + UNREACHABLE_URL);
    assertThat(e.getErrorCode()).isEqualTo("408");
    assertThat(e.getCause()).isInstanceOf(SocketTimeoutException.class);
  }

  // Needs no network: the connection is accepted, but the TLS handshake never gets an answer
  @Test
  @Timeout(value = 15, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
  void shouldFailWithinConnectionTimeout_whenTlsHandshakeStalls() throws Exception {
    try (var server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      var e =
          executeWithOneSecondConnectionTimeout("https://127.0.0.1:" + server.getLocalPort() + "/");

      assertThat(e.getErrorCode()).isEqualTo("408");
      assertThat(e.getCause()).isInstanceOf(SocketTimeoutException.class);
    }
  }

  private ConnectorException executeWithOneSecondConnectionTimeout(String url) {
    var request = new HttpClientRequest();
    request.setMethod(HttpMethod.GET);
    request.setUrl(url);
    request.setConnectionTimeoutInSeconds(1);
    request.setReadTimeoutInSeconds(60);
    return catchThrowableOfType(
        ConnectorException.class, () -> httpClient.execute(request, ResponseMappers.asString()));
  }
}
