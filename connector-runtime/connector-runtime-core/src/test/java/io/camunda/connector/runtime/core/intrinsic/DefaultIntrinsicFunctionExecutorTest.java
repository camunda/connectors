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
import io.camunda.connector.api.document.DocumentReference.CamundaDocumentReference;
import io.camunda.connector.document.jackson.IntrinsicFunctionParams;
import io.camunda.connector.document.jackson.JacksonModuleDocumentDeserializer;
import io.camunda.connector.document.jackson.JacksonModuleDocumentDeserializer.DocumentModuleSettings;
import io.camunda.connector.document.jackson.JacksonModuleDocumentSerializer;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.store.CamundaDocumentStore;
import java.lang.reflect.InvocationTargetException;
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
    doThrow(new ClientHttpException(503, "Service Unavailable"))
        .when(store)
        .getDocumentContent(any());

    assertThatThrownBy(() ->
            executor.execute("base64", new IntrinsicFunctionParams.Positional(List.of(reference))))
        .isInstanceOf(RuntimeException.class)
        .hasMessageContaining("Failed to execute intrinsic function: base64")
        .hasMessageContaining("Failed to read document content")
        .hasMessageContaining("Failed with code 503")
        .hasMessageContaining(
            "documentId=" + ((CamundaDocumentReference) reference).getDocumentId())
        .hasMessageContaining("storeId=default")
        .satisfies(e -> {
          // the function's own failure is the cause, not the reflection wrapper around it
          assertThat(e.getCause()).isNotInstanceOf(InvocationTargetException.class);
          assertThat(e.getCause()).hasMessageContaining("Failed with code 503");
        });
  }

  @Test
  void aFunctionFailureNamesItsTypeAndMessage() {
    assertThatThrownBy(
            () -> executor.execute("base64", new IntrinsicFunctionParams.Positional(List.of(1))))
        .isInstanceOf(RuntimeException.class)
        .hasMessageContaining("Failed to execute intrinsic function: base64")
        .hasMessageContaining("java.lang.IllegalArgumentException")
        .hasMessageContaining("Unsupported input type");
  }

  @Test
  void aUrlInTheFailureIsNotReported() {
    assertThatThrownBy(() ->
            executor.execute(
                "test_failWith", new IntrinsicFunctionParams.Positional(List.of("unused"))))
        .isInstanceOf(RuntimeException.class)
        .hasMessageContaining("redirect to '<url>'")
        .hasMessageNotContaining("abc123")
        .hasMessageNotContaining("files.example.com");
  }
}
