/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.memory.conversation.document;

import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.mockito.Answers.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.TestPhysicalTenantClientSelectors;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationStore;
import io.camunda.connector.agenticai.aiagent.memory.conversation.ConversationStoreToolCallAdmissionTest;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.request.MemoryStorageTemplateConfiguration.CamundaDocumentMemoryStorageConfiguration;
import io.camunda.connector.agenticai.aiagent.request.MemoryTemplateConfiguration;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import java.time.Duration;
import java.util.Map;

class CamundaDocumentConversationStoreToolCallAdmissionTest
    extends ConversationStoreToolCallAdmissionTest {

  @Override
  protected ConversationStore store() {
    return new CamundaDocumentConversationStore(
        TestDocuments.documentFactory(),
        InMemoryDocumentStore.INSTANCE,
        TestPhysicalTenantClientSelectors.singleTenant(),
        TestObjectMapperSupplier.INSTANCE);
  }

  @Override
  protected AgentExecutionContext executionContext() {
    final var context = mock(AgentExecutionContext.class, RETURNS_DEEP_STUBS);
    when(context.configuration())
        .thenReturn(
            new AgentConfiguration(
                castToNonNull(null),
                castToNonNull(null),
                castToNonNull(null),
                new MemoryTemplateConfiguration(
                    new CamundaDocumentMemoryStorageConfiguration(Duration.ofHours(1), Map.of()),
                    20),
                null,
                null,
                null));
    when(context.jobContext().getBpmnProcessId()).thenReturn("test-process-id");
    when(context.jobContext().getProcessInstanceKey()).thenReturn(123456L);
    when(context.jobContext().getElementId()).thenReturn("AI_Agent");
    return context;
  }
}
