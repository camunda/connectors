/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.memory.conversation;

import static io.camunda.connector.agenticai.TestPhysicalTenantClientSelectors.singleTenant;
import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.memory.conversation.document.CamundaDocumentConversationStore;
import io.camunda.connector.agenticai.aiagent.memory.conversation.inprocess.InProcessConversationStore;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.model.request.MemoryConfiguration;
import io.camunda.connector.agenticai.aiagent.request.MemoryStorageTemplateConfiguration;
import io.camunda.connector.agenticai.aiagent.request.MemoryStorageTemplateConfiguration.CamundaDocumentMemoryStorageConfiguration;
import io.camunda.connector.agenticai.aiagent.request.MemoryStorageTemplateConfiguration.InProcessMemoryStorageConfiguration;
import io.camunda.connector.agenticai.aiagent.request.MemoryTemplateConfiguration;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.runtime.core.document.store.CamundaDocumentStore;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ConversationStoreRegistryTest {

  private final AgentContext agentContext = AgentContext.empty();

  @Mock private ObjectMapper objectMapper;
  @Mock private DocumentFactory documentFactory;
  @Mock private CamundaDocumentStore documentStore;
  @Mock private AgentExecutionContext executionContext;

  private InProcessConversationStore inProcessConversationStore;
  private CamundaDocumentConversationStore camundaDocumentConversationStore;

  private ConversationStoreRegistry registry;

  @BeforeEach
  void setUp() {
    inProcessConversationStore = new InProcessConversationStore();
    camundaDocumentConversationStore =
        new CamundaDocumentConversationStore(
            documentFactory, documentStore, singleTenant(), objectMapper);

    registry =
        new ConversationStoreRegistryImpl(
            List.of(inProcessConversationStore, camundaDocumentConversationStore));
  }

  @Test
  void throwsExceptionWhenRegisteringDuplicateStoreViaConstructor() {
    assertThatThrownBy(() ->
            new ConversationStoreRegistryImpl(
                List.of(inProcessConversationStore, new InProcessConversationStore())))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Conversation store with type 'in-process' is already registered.");
  }

  @Test
  void throwsExceptionWhenRegisteringDuplicateStoreViaRegisterMethod() {
    final var registry = new ConversationStoreRegistryImpl();
    registry.registerConversationStore(inProcessConversationStore);

    assertThatThrownBy(() -> registry.registerConversationStore(new InProcessConversationStore()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Conversation store with type 'in-process' is already registered.");
  }

  @Test
  void throwsExceptionWhenRegisteringDuplicateStoreViaAdditionalRegisterMethod() {
    final var registry = new ConversationStoreRegistryImpl(List.of(inProcessConversationStore));

    assertThatThrownBy(() -> registry.registerConversationStore(new InProcessConversationStore()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Conversation store with type 'in-process' is already registered.");
  }

  @Test
  void createsInProcessConversationStore() {
    when(executionContext.configuration())
        .thenReturn(
            configWithMemory(memoryConfiguration(new InProcessMemoryStorageConfiguration())));

    final var store = registry.getConversationStore(executionContext, agentContext);

    assertThat(store).isEqualTo(inProcessConversationStore);
  }

  @Test
  void fallsBackToInProcessConversationStoreWhenNotConfigured() {
    when(executionContext.configuration()).thenReturn(configWithMemory(null));

    final var store = registry.getConversationStore(executionContext, agentContext);

    assertThat(store).isEqualTo(inProcessConversationStore);
  }

  @Test
  void createsCamundaDocumentConversationStore() {
    when(executionContext.configuration())
        .thenReturn(
            configWithMemory(
                memoryConfiguration(
                    new CamundaDocumentMemoryStorageConfiguration(
                        Duration.ofHours(1), Map.of("customKey", "customValue")))));

    final var store = registry.getConversationStore(executionContext, agentContext);

    assertThat(store).isEqualTo(camundaDocumentConversationStore);
  }

  @Test
  void throwsExceptionWhenNoStoreRegisteredForStorageType() {
    when(executionContext.configuration())
        .thenReturn(
            configWithMemory(memoryConfiguration(new InProcessMemoryStorageConfiguration())));

    final var registry = new ConversationStoreRegistryImpl();
    assertThatThrownBy(() -> registry.getConversationStore(executionContext, agentContext))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(
            "No conversation store registered for storage configuration type: in-process");
  }

  private MemoryConfiguration memoryConfiguration(
      MemoryStorageTemplateConfiguration storageConfig) {
    return new MemoryTemplateConfiguration(storageConfig, 10);
  }

  private static AgentConfiguration configWithMemory(@Nullable MemoryConfiguration memory) {
    return new AgentConfiguration(
        castToNonNull(null), castToNonNull(null), castToNonNull(null), memory, null, null, null);
  }
}
