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

import static io.camunda.connector.runtime.core.document.DocumentDeserializationTest.createDocumentMock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.client.api.command.ClientHttpException;
import io.camunda.client.api.command.MalformedResponseException;
import io.camunda.connector.api.document.DocumentReference.CamundaDocumentReference;
import io.camunda.connector.api.error.ConnectorExceptionBuilder;
import io.camunda.connector.document.jackson.IntrinsicFunctionParams;
import io.camunda.connector.document.jackson.JacksonModuleDocumentDeserializer;
import io.camunda.connector.document.jackson.JacksonModuleDocumentDeserializer.DocumentModuleSettings;
import io.camunda.connector.document.jackson.JacksonModuleDocumentSerializer;
import io.camunda.connector.http.client.exception.ConnectorExceptionMapper;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.store.CamundaDocumentStore;
import java.lang.reflect.InvocationTargetException;
import java.net.SocketTimeoutException;
import java.util.List;
import org.junit.jupiter.api.Test;

class DefaultIntrinsicFunctionExecutorTest {

  private final CamundaDocumentStore store = mock(CamundaDocumentStore.class);
  private final DefaultIntrinsicFunctionExecutor executor;

  DefaultIntrinsicFunctionExecutorTest() {
    // the executor needs a mapper that already knows documents, so it is created first and the
    // mapper is completed afterwards, as the runtime does
    var mapper = new ObjectMapper();
    executor = new DefaultIntrinsicFunctionExecutor(mapper);
    mapper
        .registerModule(
            new JacksonModuleDocumentDeserializer(
                new DocumentFactoryImpl(store), executor, DocumentModuleSettings.create()))
        .registerModule(new JacksonModuleDocumentSerializer());
  }

  @Test
  void failureOfTheFunctionIsReportedInTheMessageWithTheDocumentIdentified() {
    var reference = createDocumentMock("irrelevant", null, store);
    doThrow(new ClientHttpException(503, "<html>proxy-detail</html>"))
        .when(store)
        .getDocumentContent(any());

    assertThatThrownBy(() ->
            executor.execute("base64", new IntrinsicFunctionParams.Positional(List.of(reference))))
        .isInstanceOf(RuntimeException.class)
        .hasMessageContaining("Failed to execute intrinsic function: base64")
        .hasMessageContaining("ClientHttpException (HTTP 503)")
        .hasMessageContaining(
            "documentId=" + ((CamundaDocumentReference) reference).getDocumentId())
        .hasMessageContaining("storeId=default")
        .hasMessageNotContaining("proxy-detail")
        .satisfies(e -> {
          // the function's own failure is the cause, not the reflection wrapper around it
          assertThat(e.getCause()).isNotInstanceOf(InvocationTargetException.class);
          assertThat(e.getCause()).hasMessageContaining("proxy-detail");
        });
  }

  @Test
  void aFunctionFailureNamesItsType() {
    assertThatThrownBy(
            () -> executor.execute("base64", new IntrinsicFunctionParams.Positional(List.of(1))))
        .isInstanceOf(RuntimeException.class)
        .hasMessageContaining("Failed to execute intrinsic function: base64")
        .hasMessageContaining("java.lang.IllegalArgumentException")
        .hasMessageNotContaining("Unsupported input type");
  }

  @Test
  void theTextOfTheFailureIsNotReported() {
    assertThatThrownBy(() ->
            executor.execute(
                "test_failWith", new IntrinsicFunctionParams.Positional(List.of("unused"))))
        .isInstanceOf(RuntimeException.class)
        .hasMessageContaining("java.lang.IllegalStateException")
        .hasMessageNotContaining("abc123")
        .hasMessageNotContaining("X-Signature");
  }

  @Test
  void aMalformedResponseStillReportsItsStatus() {
    var reference = createDocumentMock("irrelevant", null, store);
    doThrow(new MalformedResponseException(502, "<html>bad gateway</html>", new RuntimeException()))
        .when(store)
        .getDocumentContent(any());

    assertThatThrownBy(() ->
            executor.execute("base64", new IntrinsicFunctionParams.Positional(List.of(reference))))
        .hasMessageContaining("MalformedResponseException (HTTP 502)")
        .hasMessageNotContaining("bad gateway");
  }

  @Test
  void aStatusMadeUpByTheHttpClientIsNotReportedAsHttp() {
    var reference = createDocumentMock("irrelevant", null, store);
    doThrow(ConnectorExceptionMapper.from(new SocketTimeoutException("Read timed out")))
        .when(store)
        .getDocumentContent(any());

    assertThatThrownBy(() ->
            executor.execute("base64", new IntrinsicFunctionParams.Positional(List.of(reference))))
        .hasMessageContaining("java.net.SocketTimeoutException")
        .hasMessageNotContaining("(HTTP");
  }

  @Test
  void aRedirectStatusIsReportedWithoutItsTarget() {
    var reference = createDocumentMock("irrelevant", null, store);
    doThrow(
            new ConnectorExceptionBuilder()
                .errorCode("302")
                .message("redirect to '/doc?X-Signature=abc123'")
                .build())
        .when(store)
        .getDocumentContent(any());

    assertThatThrownBy(() ->
            executor.execute("base64", new IntrinsicFunctionParams.Positional(List.of(reference))))
        .hasMessageContaining("(error code 302)")
        .hasMessageNotContaining("HTTP 302")
        .hasMessageNotContaining("abc123");
  }
}
