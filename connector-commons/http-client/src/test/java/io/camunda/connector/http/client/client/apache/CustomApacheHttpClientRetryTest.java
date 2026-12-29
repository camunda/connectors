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

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.http.client.mapper.ResponseMappers;
import io.camunda.connector.http.client.model.HttpClientRequest;
import io.camunda.connector.http.client.model.HttpMethod;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@WireMockTest
class CustomApacheHttpClientRetryTest {

  private static final String PATH = "/items";

  private final CustomApacheHttpClient httpClient = new CustomApacheHttpClient();

  @ParameterizedTest
  @ValueSource(ints = {429, 503})
  void shouldSendPostOnce_whenAutomaticRetriesDisabled(int status, WireMockRuntimeInfo wireMock) {
    stubFor(any(urlEqualTo(PATH)).willReturn(aResponse().withStatus(status)));
    var request = request(HttpMethod.POST, wireMock);
    request.setAutomaticRetriesDisabled(true);

    assertThatThrownBy(() -> httpClient.execute(request, ResponseMappers.asString()))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(String.valueOf(status)));

    verify(1, anyRequestedFor(urlEqualTo(PATH)));
  }

  @ParameterizedTest
  @ValueSource(ints = {429, 503})
  void shouldSendPostTwice_byDefault(int status, WireMockRuntimeInfo wireMock) {
    stubFor(any(urlEqualTo(PATH)).willReturn(aResponse().withStatus(status)));
    var request = request(HttpMethod.POST, wireMock);

    assertThatThrownBy(() -> httpClient.execute(request, ResponseMappers.asString()))
        .isInstanceOf(ConnectorException.class);

    verify(2, anyRequestedFor(urlEqualTo(PATH)));
  }

  @Test
  void shouldSendGetOnceAfterIoError_whenAutomaticRetriesDisabled(WireMockRuntimeInfo wireMock) {
    stubFor(any(urlEqualTo(PATH)).willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));
    var request = request(HttpMethod.GET, wireMock);
    request.setAutomaticRetriesDisabled(true);

    assertThatThrownBy(() -> httpClient.execute(request, ResponseMappers.asString()))
        .isInstanceOf(ConnectorException.class);

    verify(1, anyRequestedFor(urlEqualTo(PATH)));
  }

  @Test
  void shouldSendStreamingRequestOnce_whenAutomaticRetriesDisabled(WireMockRuntimeInfo wireMock)
      throws Exception {
    stubFor(any(urlEqualTo(PATH)).willReturn(aResponse().withStatus(503)));
    var request = request(HttpMethod.POST, wireMock);
    request.setAutomaticRetriesDisabled(true);

    var response = httpClient.executeStreaming(request);
    try (var body = response.body()) {
      assertThat(response.status()).isEqualTo(503);
    }

    verify(1, anyRequestedFor(urlEqualTo(PATH)));
  }

  private static HttpClientRequest request(HttpMethod method, WireMockRuntimeInfo wireMock) {
    var request = new HttpClientRequest();
    request.setMethod(method);
    request.setUrl(wireMock.getHttpBaseUrl() + PATH);
    if (method == HttpMethod.POST) {
      request.setBody("{\"name\":\"test\"}");
    }
    return request;
  }
}
