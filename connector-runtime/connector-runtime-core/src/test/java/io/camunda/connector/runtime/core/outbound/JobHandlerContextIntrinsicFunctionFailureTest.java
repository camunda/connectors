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
package io.camunda.connector.runtime.core.outbound;

import static io.camunda.connector.runtime.core.document.DocumentDeserializationTest.createDocumentMock;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.client.api.command.ClientHttpException;
import io.camunda.client.api.response.ActivatedJob;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.document.DocumentReference.CamundaDocumentReference;
import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.api.secret.SecretProvider;
import io.camunda.connector.api.validation.ValidationProvider;
import io.camunda.connector.document.jackson.JacksonModuleDocumentDeserializer;
import io.camunda.connector.document.jackson.JacksonModuleDocumentDeserializer.DocumentModuleSettings;
import io.camunda.connector.document.jackson.JacksonModuleDocumentSerializer;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.store.CamundaDocumentStore;
import io.camunda.connector.runtime.core.intrinsic.DefaultIntrinsicFunctionExecutor;
import io.camunda.connector.runtime.core.intrinsic.IntrinsicFunctionAllowList;
import io.camunda.connector.runtime.core.secret.SecretFilter;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The text of {@link ConnectorInputException} is what a job failure reports as its incident
 * message, so a failing intrinsic function must say why in it.
 */
class JobHandlerContextIntrinsicFunctionFailureTest {

  private record Target(String body) {}

  @Test
  void aFailedDocumentReadIsExplainedInTheBindingFailure() throws Exception {
    var store = mock(CamundaDocumentStore.class);
    var reference = createDocumentMock("irrelevant", null, store);
    doThrow(new ClientHttpException(404, "Document not found"))
        .when(store)
        .getDocumentContent(any());

    var mapper = new ObjectMapper();
    var settings = DocumentModuleSettings.create();
    DocumentFactory factory = new DocumentFactoryImpl(store);
    mapper
        .registerModule(
            new JacksonModuleDocumentDeserializer(
                factory, new DefaultIntrinsicFunctionExecutor(mapper), settings))
        .registerModule(new JacksonModuleDocumentSerializer());

    var variables =
        mapper.writeValueAsString(
            Map.of(
                "body", Map.of("camunda.function.type", "base64", "params", List.of(reference))));
    var job = mock(ActivatedJob.class);
    when(job.getVariables()).thenReturn(variables);
    when(job.getTenantId()).thenReturn("tenant-1");
    when(job.getBpmnProcessId()).thenReturn("process-1");
    var context =
        new JobHandlerContext(
            job,
            mock(SecretProvider.class),
            mock(ValidationProvider.class),
            factory,
            mapper,
            SecretFilter.allowAll(),
            IntrinsicFunctionAllowList.allowAll());

    assertThatThrownBy(() -> context.bindVariables(Target.class))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("Failed to execute intrinsic function: base64")
        .hasMessageContaining("ClientHttpException (HTTP 404)")
        .hasMessageContaining(
            "documentId=" + ((CamundaDocumentReference) reference).getDocumentId());
  }
}
