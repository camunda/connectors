/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.memory.conversation.document;

import static io.camunda.connector.agenticai.TestPhysicalTenantClientSelectors.singleTenant;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.assistantMessageWithMixedToolKinds;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.toolCallResultMessageWithAndWithoutTheErrorFlag;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.userMessage;
import static io.camunda.connector.agenticai.testutil.TestDocuments.createDocument;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.client.CamundaClient;
import io.camunda.connector.agenticai.aiagent.TestMessagesFixture;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationStoreRequest;
import io.camunda.connector.agenticai.aiagent.memory.conversation.TestConversationContext;
import io.camunda.connector.agenticai.aiagent.memory.conversation.document.CamundaDocumentConversationContext.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.agenticai.aiagent.model.document.ResponseDocumentSelection;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.MessageId;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.AgentDocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.request.MemoryConfiguration;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolKind;
import io.camunda.connector.agenticai.aiagent.request.MemoryStorageTemplateConfiguration;
import io.camunda.connector.agenticai.aiagent.request.MemoryStorageTemplateConfiguration.CamundaDocumentMemoryStorageConfiguration;
import io.camunda.connector.agenticai.aiagent.request.MemoryTemplateConfiguration;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.document.DocumentReference;
import io.camunda.connector.api.document.DocumentReference.CamundaDocumentReference;
import io.camunda.connector.api.outbound.JobCompletionFailure;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import io.camunda.connector.runtime.core.document.store.CamundaDocumentStore;
import io.camunda.connector.runtime.tenant.PhysicalTenantClientSelector;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.skyscreamer.jsonassert.JSONAssert;

@ExtendWith(MockitoExtension.class)
class CamundaDocumentConversationStoreTest {

  private static final List<Message> TEST_MESSAGES = TestMessagesFixture.testMessages();
  private static final DocumentContent EXPECTED_DOCUMENT_CONTENT =
      new DocumentContent(TEST_MESSAGES);

  private static final String BPMN_PROCESS_ID = "test-process-id";
  private static final Long PROCESS_INSTANCE_KEY = 123456L;
  private static final String ELEMENT_ID = "AI_Agent";

  private static final int PREVIOUS_DOCUMENTS_RETENTION_SIZE = 2;

  @Mock private DocumentFactory documentFactory;
  @Mock private CamundaDocumentStore documentStore;
  private final ObjectMapper objectMapper = ConnectorsObjectMapperSupplier.getCopy();

  @Mock(answer = Answers.RETURNS_DEEP_STUBS)
  private AgentExecutionContext executionContext;

  private CamundaDocumentConversationStore store;

  @Captor private ArgumentCaptor<DocumentCreationRequest> documentCreationRequestCaptor;

  @BeforeEach
  void setUp() {
    when(executionContext.configuration())
        .thenReturn(
            configWithMemory(
                new MemoryTemplateConfiguration(
                    new CamundaDocumentMemoryStorageConfiguration(
                        Duration.ofHours(1), Map.of("customKey", "customValue")),
                    20)));

    store =
        new CamundaDocumentConversationStore(
            documentFactory, documentStore, singleTenant(), objectMapper);
  }

  /**
   * Conversation memory has to live on the cluster the job runs against, so once more than one is
   * served the injected single-tenant document beans must not be used any more — they are bound to
   * whichever cluster was picked at startup.
   */
  @Test
  void doesNotUseTheSingleTenantDocumentBeansWhenSeveralPhysicalTenantsAreServed() {
    final var selector = mock(PhysicalTenantClientSelector.class);
    when(selector.servesSinglePhysicalTenant()).thenReturn(false);
    when(selector.forPhysicalTenant("tenanta")).thenReturn(mock(CamundaClient.class));
    when(executionContext.jobContext().getPhysicalTenantId()).thenReturn("tenanta");

    final var multiTenantStore =
        new CamundaDocumentConversationStore(
            documentFactory, documentStore, selector, objectMapper);

    try (var session = multiTenantStore.createSession(executionContext, AgentContext.empty())) {
      assertThat(session).isNotNull();
    }

    verifyNoInteractions(documentFactory, documentStore);
  }

  /**
   * A cluster configured without a physical tenant can be served alongside tenant-scoped ones, and
   * its own jobs carry no physical tenant either. Memory for those jobs still has to resolve.
   */
  @Test
  void servesAJobWithoutAPhysicalTenantWhileSeveralClustersAreServed() {
    final var selector = mock(PhysicalTenantClientSelector.class);
    when(selector.servesSinglePhysicalTenant()).thenReturn(false);
    when(selector.forPhysicalTenant(null)).thenReturn(mock(CamundaClient.class));
    when(executionContext.jobContext().getPhysicalTenantId()).thenReturn(null);

    final var multiTenantStore =
        new CamundaDocumentConversationStore(
            documentFactory, documentStore, selector, objectMapper);

    try (var session = multiTenantStore.createSession(executionContext, AgentContext.empty())) {
      assertThat(session).isNotNull();
    }
    // resolved once and cached, rather than rebuilt per job
    try (var session = multiTenantStore.createSession(executionContext, AgentContext.empty())) {
      assertThat(session).isNotNull();
    }

    verifyNoInteractions(documentFactory, documentStore);
  }

  @Test
  void failsRatherThanStoringAJobsMemoryOnAnotherTenantsClusterWhenItsTenantIsUnknown() {
    final var selector = mock(PhysicalTenantClientSelector.class);
    when(selector.servesSinglePhysicalTenant()).thenReturn(false);
    when(selector.forPhysicalTenant("tenantc"))
        .thenThrow(new IllegalStateException("No CamundaClient configured for physical tenant"));
    when(executionContext.jobContext().getPhysicalTenantId()).thenReturn("tenantc");

    final var multiTenantStore =
        new CamundaDocumentConversationStore(
            documentFactory, documentStore, selector, objectMapper);

    assertThatThrownBy(() -> multiTenantStore.createSession(executionContext, AgentContext.empty()))
        .isInstanceOf(IllegalStateException.class);
  }

  private static AgentConfiguration configWithMemory(MemoryConfiguration memory) {
    return new AgentConfiguration(null, null, null, memory, null, null, null);
  }

  @Test
  void storeTypeIsAlignedWithConfiguration() {
    final var configuration =
        new CamundaDocumentMemoryStorageConfiguration(Duration.ofHours(1), Map.of());
    assertThat(store.type()).isEqualTo(configuration.storeType()).isEqualTo("camunda-document");
  }

  @Test
  void throwsExceptionForMissingConfiguration() {
    final var agentContext = AgentContext.empty();
    when(executionContext.configuration())
        .thenReturn(configWithMemory(new MemoryTemplateConfiguration(null, 20)));

    assertThatThrownBy(() -> store.createSession(executionContext, agentContext))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage(
            "Expected memory storage configuration to be of type CamundaDocumentMemoryStorageConfiguration, but got: null");
  }

  @Test
  void throwsExceptionForUnsupportedConfiguration() {
    final var agentContext = AgentContext.empty();
    when(executionContext.configuration())
        .thenReturn(
            configWithMemory(
                new MemoryTemplateConfiguration(
                    new MemoryStorageTemplateConfiguration.InProcessMemoryStorageConfiguration(),
                    20)));

    assertThatThrownBy(() -> store.createSession(executionContext, agentContext))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageStartingWith(
            "Expected memory storage configuration to be of type CamundaDocumentMemoryStorageConfiguration, but got:")
        .hasMessageContaining("InProcessMemoryStorageConfiguration");
  }

  @Test
  void supportsAgentContextWithoutPreviousConversation() {
    final var agentContext = AgentContext.empty();

    try (var session = store.createSession(executionContext, agentContext)) {
      var loadResult = session.loadMessages(agentContext);

      assertThat(loadResult.messages()).isEmpty();
    }
  }

  @Test
  void loadsPreviousConversationContext() throws Exception {
    final var document = mock(Document.class);
    when(document.asInputStream())
        .thenReturn(documentContentAsInputStream(EXPECTED_DOCUMENT_CONTENT));

    final var previousConversationContext =
        CamundaDocumentConversationContext.builder("test-conversation").document(document).build();

    final var agentContext = AgentContext.empty().withConversation(previousConversationContext);

    try (var session = store.createSession(executionContext, agentContext)) {
      var loadResult = session.loadMessages(agentContext);

      assertThat(loadResult.messages()).containsExactlyElementsOf(TEST_MESSAGES);
    }
  }

  /**
   * Regression test for the bug Copilot flagged in review: the document store's {@code
   * AgentContext} is only a pointer — the conversation {@code messages} live in the external
   * document, not in {@code agentContext}. A legacy Camunda 8.9 document payload (flat {@code
   * content}, no {@code schemaVersion}) must still be migrated on read even when the pointer-style
   * {@code AgentContext} referencing it binds {@code schemaVersion()} to current (e.g. via {@link
   * AgentContext#empty()}) — migration must be driven by the document payload's own version, not
   * the pointer's.
   */
  @Test
  void loadsLegacyDocumentPayloadRegardlessOfPointerAgentContextSchemaVersion() throws Exception {
    final String legacyDocumentJson =
        """
        {"messages":[{"role":"tool_call_result","results":[{"id":"1","name":"t","content":"hello"}]}]}
        """;

    final var document = mock(Document.class);
    when(document.asInputStream())
        .thenReturn(new ByteArrayInputStream(legacyDocumentJson.getBytes(StandardCharsets.UTF_8)));

    final var previousConversationContext =
        CamundaDocumentConversationContext.builder("test-conversation").document(document).build();

    // AgentContext.empty() binds schemaVersion 2 even though the document behind the pointer is a
    // legacy (Camunda 8.9) payload; the migration must not depend on this.
    final var agentContext = AgentContext.empty().withConversation(previousConversationContext);

    try (var session = store.createSession(executionContext, agentContext)) {
      var loadResult = session.loadMessages(agentContext);

      assertThat(loadResult.messages()).hasSize(1);
      var toolCallResultMessage = (ToolCallResultMessage) loadResult.messages().getFirst();
      assertThat(toolCallResultMessage.results()).hasSize(1);
      assertThat(toolCallResultMessage.results().getFirst().content())
          .containsExactly(TextContent.textContent("hello"));
    }
  }

  @Test
  void loadsAVersion1DocumentPayloadWithStructuredToolCallResultContentUnchanged()
      throws Exception {
    final String version1DocumentJson =
        """
        {
          "schemaVersion": 1,
          "messages": [
            {
              "role": "tool_call_result",
              "id": "00000000-0000-7000-8000-000000000002",
              "results": [
                {
                  "id": "1",
                  "name": "t",
                  "content": [{"type": "object", "content": {"text": "hello"}}]
                }
              ]
            }
          ]
        }
        """;

    final var document = mock(Document.class);
    when(document.asInputStream())
        .thenReturn(
            new ByteArrayInputStream(version1DocumentJson.getBytes(StandardCharsets.UTF_8)));
    final var agentContext =
        AgentContext.empty()
            .withConversation(
                CamundaDocumentConversationContext.builder("test-conversation")
                    .document(document)
                    .build());

    try (var session = store.createSession(executionContext, agentContext)) {
      var loadResult = session.loadMessages(agentContext);

      // the structured content is not wrapped a second time into an opaque object content
      assertThat(loadResult.messages())
          .containsExactly(
              ToolCallResultMessage.builder()
                  .id(MessageId.of("00000000-0000-7000-8000-000000000002"))
                  .results(
                      List.of(
                          ToolCallResultContent.builder()
                              .id("1")
                              .name("t")
                              .content(
                                  List.of(ObjectContent.objectContent(Map.of("text", "hello"))))
                              .build()))
                  .build());
    }
  }

  @Test
  void loadsAVersion2DocumentPayload() throws Exception {
    final String version2DocumentJson =
        """
        {
          "schemaVersion": 2,
          "messages": [
            {
              "role": "tool_call_result",
              "id": "00000000-0000-7000-8000-000000000002",
              "results": [{"id": "1", "name": "t", "content": [{"type": "text", "text": "hello"}]}]
            }
          ]
        }
        """;

    final var document = mock(Document.class);
    when(document.asInputStream())
        .thenReturn(
            new ByteArrayInputStream(version2DocumentJson.getBytes(StandardCharsets.UTF_8)));
    final var agentContext =
        AgentContext.empty()
            .withConversation(
                CamundaDocumentConversationContext.builder("test-conversation")
                    .document(document)
                    .build());

    try (var session = store.createSession(executionContext, agentContext)) {
      var loadResult = session.loadMessages(agentContext);

      assertThat(loadResult.messages())
          .containsExactly(
              ToolCallResultMessage.builder()
                  .id(MessageId.of("00000000-0000-7000-8000-000000000002"))
                  .results(
                      List.of(
                          ToolCallResultContent.builder()
                              .id("1")
                              .name("t")
                              .content(List.of(TextContent.textContent("hello")))
                              .build()))
                  .build());
    }
  }

  @Test
  void throwsWhenDocumentPayloadSchemaVersionIsNewerThanSupported() throws Exception {
    final String futureDocumentJson = "{\"schemaVersion\": 3, \"messages\": []}";

    final var document = mock(Document.class);
    when(document.asInputStream())
        .thenReturn(new ByteArrayInputStream(futureDocumentJson.getBytes(StandardCharsets.UTF_8)));

    final var previousConversationContext =
        CamundaDocumentConversationContext.builder("test-conversation").document(document).build();

    final var agentContext = AgentContext.empty().withConversation(previousConversationContext);

    try (var session = store.createSession(executionContext, agentContext)) {
      assertThatThrownBy(() -> session.loadMessages(agentContext))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage(
              "Persisted conversation schema version 3 is newer than the highest version supported by this connector (2). This state was written by a newer connector version; rolling back to an older connector version is not supported. Upgrade the connector runtime to the version that wrote this state.");
    }
  }

  @Test
  void writesTheDocumentPayloadWithSchemaVersion2() throws Exception {
    mockJobContext();
    final var document = mock(Document.class);
    when(documentFactory.create(documentCreationRequestCaptor.capture())).thenReturn(document);

    final var toolCallResultMessage =
        ToolCallResultMessage.builder()
            .id(MessageId.of("00000000-0000-7000-8000-000000000002"))
            .results(
                List.of(
                    ToolCallResultContent.builder()
                        .id("1")
                        .name("t")
                        .content(List.of(TextContent.textContent("hello")))
                        .build()))
            .build();

    final var agentContext = AgentContext.empty();
    try (var session = store.createSession(executionContext, agentContext)) {
      session.loadMessages(agentContext);
      session.storeMessages(
          agentContext, ConversationStoreRequest.of(List.of(toolCallResultMessage)));
    }

    JSONAssert.assertEquals(
        """
        {
          "schemaVersion": 2,
          "messages": [
            {
              "role": "tool_call_result",
              "id": "00000000-0000-7000-8000-000000000002",
              "results": [{"id": "1", "name": "t", "content": [{"type": "text", "text": "hello"}]}]
            }
          ]
        }
        """,
        new String(documentCreationRequestCaptor.getValue().content().readAllBytes()),
        true);
  }

  @Test
  void throwsExceptionForUnsupportedConversationContext() {
    final var agentContext =
        AgentContext.empty().withConversation(new TestConversationContext("dummy"));

    try (var session = store.createSession(executionContext, agentContext)) {
      assertThatThrownBy(() -> session.loadMessages(agentContext))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("Unsupported conversation context: TestConversationContext");
    }
  }

  @Test
  void storesMessagesIntoConversationContext_withEmptyPreviousConversation() throws Exception {
    mockJobContext();

    final var document = mock(Document.class);
    when(documentFactory.create(documentCreationRequestCaptor.capture())).thenReturn(document);

    final var agentContext = AgentContext.empty();

    AgentContext updatedAgentContext;
    try (var session = store.createSession(executionContext, agentContext)) {
      session.loadMessages(agentContext);
      var updatedConversation =
          session.storeMessages(agentContext, ConversationStoreRequest.of(TEST_MESSAGES));
      updatedAgentContext = agentContext.withConversation(updatedConversation);
    }

    assertThat(updatedAgentContext.conversation())
        .asInstanceOf(InstanceOfAssertFactories.type(CamundaDocumentConversationContext.class))
        .satisfies(conversation -> {
          assertThat(conversation.conversationId()).isNotEmpty();
          assertThat(conversation.document()).isEqualTo(document);
          assertThat(conversation.previousDocuments()).isEmpty();
        });

    final var creationRequest = documentCreationRequestCaptor.getValue();
    assertDocumentCreationRequest(creationRequest, updatedAgentContext);
    JSONAssert.assertEquals(
        new String(creationRequest.content().readAllBytes()),
        documentContentAsString(EXPECTED_DOCUMENT_CONTENT),
        true);
  }

  @Test
  void storesMessagesIntoConversationContext_withExistingPreviousConversation() throws Exception {
    mockJobContext();

    final var previousDocument = mock(Document.class);
    when(previousDocument.asInputStream())
        .thenReturn(documentContentAsInputStream(EXPECTED_DOCUMENT_CONTENT));

    final var previousConversationContext =
        CamundaDocumentConversationContext.builder("test-conversation")
            .document(previousDocument)
            .build();

    final var newDocument = mock(Document.class);
    when(documentFactory.create(documentCreationRequestCaptor.capture())).thenReturn(newDocument);

    final var userMessage = userMessage("User message");

    final var agentContext = AgentContext.empty().withConversation(previousConversationContext);

    AgentContext updatedAgentContext;
    try (var session = store.createSession(executionContext, agentContext)) {
      var loadResult = session.loadMessages(agentContext);

      final var allMessages = new ArrayList<>(loadResult.messages());
      allMessages.add(userMessage);

      var updatedConversation =
          session.storeMessages(agentContext, ConversationStoreRequest.of(allMessages));
      updatedAgentContext = agentContext.withConversation(updatedConversation);
    }

    assertThat(updatedAgentContext.conversation())
        .asInstanceOf(InstanceOfAssertFactories.type(CamundaDocumentConversationContext.class))
        .satisfies(conversation -> {
          assertThat(conversation.conversationId()).isNotEmpty();
          assertThat(conversation.document()).isEqualTo(newDocument);
          assertThat(conversation.previousDocuments()).containsExactly(previousDocument);
        });

    final var expectedMessages = new ArrayList<>(TEST_MESSAGES);
    expectedMessages.add(userMessage);

    final var creationRequest = documentCreationRequestCaptor.getValue();
    assertDocumentCreationRequest(creationRequest, updatedAgentContext);
    JSONAssert.assertEquals(
        new String(creationRequest.content().readAllBytes()),
        documentContentAsString(new DocumentContent(expectedMessages)),
        true);
  }

  @Test
  void keepsTheKindOfToolCallsWhenTheStoredConversationIsLoadedAgain() throws Exception {
    mockJobContext();
    final var assistantMessage = assistantMessageWithMixedToolKinds();

    final var storedDocument = mock(Document.class);
    when(documentFactory.create(documentCreationRequestCaptor.capture()))
        .thenReturn(storedDocument);

    final var agentContext = AgentContext.empty();
    AgentContext storedAgentContext;
    try (var session = store.createSession(executionContext, agentContext)) {
      session.loadMessages(agentContext);
      var storedConversation =
          session.storeMessages(
              agentContext,
              ConversationStoreRequest.of(List.of(userMessage("hi"), assistantMessage)));
      storedAgentContext = agentContext.withConversation(storedConversation);
    }

    final var storedContent = documentCreationRequestCaptor.getValue().content().readAllBytes();
    when(storedDocument.asInputStream()).thenReturn(new ByteArrayInputStream(storedContent));

    try (var session = store.createSession(executionContext, storedAgentContext)) {
      final var loadedMessages = session.loadMessages(storedAgentContext).messages();

      assertThat(loadedMessages.getLast())
          .asInstanceOf(InstanceOfAssertFactories.type(AssistantMessage.class))
          .satisfies(loaded -> {
            assertThat(loaded.toolCalls()).containsExactlyElementsOf(assistantMessage.toolCalls());
            assertThat(loaded.toolCalls())
                .extracting(ToolCall::kind)
                .containsExactly(ToolKind.RUNTIME, ToolKind.PROCESS);
          });
    }
  }

  @Test
  void keepsTheToolCallErrorFlagWhenTheStoredConversationIsLoadedAgain() throws Exception {
    mockJobContext();
    final var message = toolCallResultMessageWithAndWithoutTheErrorFlag();

    final var storedDocument = mock(Document.class);
    when(documentFactory.create(documentCreationRequestCaptor.capture()))
        .thenReturn(storedDocument);

    final var agentContext = AgentContext.empty();
    AgentContext storedAgentContext;
    try (var session = store.createSession(executionContext, agentContext)) {
      session.loadMessages(agentContext);
      var storedConversation =
          session.storeMessages(agentContext, ConversationStoreRequest.of(List.of(message)));
      storedAgentContext = agentContext.withConversation(storedConversation);
    }

    final var storedContent = documentCreationRequestCaptor.getValue().content().readAllBytes();
    when(storedDocument.asInputStream()).thenReturn(new ByteArrayInputStream(storedContent));

    try (var session = store.createSession(executionContext, storedAgentContext)) {
      assertThat(session.loadMessages(storedAgentContext).messages())
          .singleElement()
          .isEqualTo(message)
          .asInstanceOf(InstanceOfAssertFactories.type(ToolCallResultMessage.class))
          .satisfies(loaded ->
              assertThat(loaded.results())
                  .extracting(ToolCallResultContent::isToolCallError)
                  .containsExactly(true, false, false));
    }
  }

  @Test
  void loadsAVersion2DocumentPayloadWithAStringToolCallErrorAsNotFlagged() throws Exception {
    final String version2DocumentJson =
        """
        {
          "schemaVersion": 2,
          "messages": [
            {
              "role": "tool_call_result",
              "id": "00000000-0000-7000-8000-000000000002",
              "results": [
                {"id": "1", "name": "t", "content": [{"type": "text", "text": "hello"}]},
                {
                  "id": "2",
                  "name": "t",
                  "content": [{"type": "text", "text": "hello"}],
                  "error": "boom",
                  "toolCallError": "true"
                }
              ]
            }
          ]
        }
        """;

    final var document = mock(Document.class);
    when(document.asInputStream())
        .thenReturn(
            new ByteArrayInputStream(version2DocumentJson.getBytes(StandardCharsets.UTF_8)));
    final var agentContext =
        AgentContext.empty()
            .withConversation(
                CamundaDocumentConversationContext.builder("test-conversation")
                    .document(document)
                    .build());

    try (var session = store.createSession(executionContext, agentContext)) {
      assertThat(session.loadMessages(agentContext).messages())
          .singleElement()
          .asInstanceOf(InstanceOfAssertFactories.type(ToolCallResultMessage.class))
          .satisfies(loaded -> {
            assertThat(loaded.results())
                .extracting(ToolCallResultContent::isToolCallError)
                .containsExactly(false, false);
            assertThat(loaded.results().get(1).properties())
                .isEqualTo(Map.of("error", "boom", "toolCallError", "true"));
          });
    }
  }

  @Test
  void
      keepsDocumentBlocksWhenTheStoredConversationIsLoadedAgainAndLeavesTheAgentDocumentsAndTheResponseDocumentsAlone()
          throws Exception {
    mockJobContext();
    final var document = createDocument("report", "report.txt");
    final var entry = AgentDocument.of(document, AgentDocumentOrigin.toolCall("fetch", "call-1"));
    final var reference =
        AgentDocumentContent.of(AgentDocumentId.of(document))
            .withDelivery(DocumentDelivery.CONTENT);
    final var message =
        UserMessage.builder().content(List.of(TextContent.textContent("see"), reference)).build();

    final var storedDocument = mock(Document.class);
    when(documentFactory.create(documentCreationRequestCaptor.capture()))
        .thenReturn(storedDocument);

    final var selection = new ResponseDocumentSelection("report", entry.id(), "The report");
    final var agentContext =
        AgentContext.empty()
            .withDocuments(AgentDocuments.of(List.of(entry)))
            .withResponseDocument(selection);
    AgentContext storedAgentContext;
    try (var session = store.createSession(executionContext, agentContext)) {
      session.loadMessages(agentContext);
      var storedConversation =
          session.storeMessages(agentContext, ConversationStoreRequest.of(List.of(message)));
      storedAgentContext = agentContext.withConversation(storedConversation);
    }

    final var storedContent = documentCreationRequestCaptor.getValue().content().readAllBytes();
    when(storedDocument.asInputStream()).thenReturn(new ByteArrayInputStream(storedContent));

    // the agent documents and the response documents are part of the agent context, which the store
    // does not touch
    assertThat(storedAgentContext.documents().all()).containsExactly(entry);
    assertThat(storedAgentContext.responseDocuments()).containsExactly(selection);
    try (var session = store.createSession(executionContext, storedAgentContext)) {
      assertThat(session.loadMessages(storedAgentContext).messages())
          .singleElement()
          .isEqualTo(message);
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {2, 3, 4})
  void purgesPreviousDocumentsGreaterThanRetentionSize(int previousDocumentsCount)
      throws Exception {
    final var previousDocuments =
        IntStream.range(0, previousDocumentsCount).mapToObj(i -> mock(Document.class)).toList();

    final var previousDocument = mock(Document.class);
    when(previousDocument.asInputStream())
        .thenReturn(documentContentAsInputStream(EXPECTED_DOCUMENT_CONTENT));

    final var previousConversationContext =
        CamundaDocumentConversationContext.builder("test-conversation")
            .document(previousDocument)
            .previousDocuments(previousDocuments)
            .build();

    // expect that the store will purge previous documents up to retention size + add
    // the current one at the end of the list
    final var expectedDeletedDocuments = new ArrayList<CamundaDocumentReference>();
    final var expectedPreviousDocuments = new ArrayList<>(previousDocuments);
    while (expectedPreviousDocuments.size() > PREVIOUS_DOCUMENTS_RETENTION_SIZE - 1) {
      final var documentReference = mock(CamundaDocumentReference.class);
      final var mockedDocument = expectedPreviousDocuments.removeFirst();
      when(mockedDocument.reference()).thenReturn(documentReference);
      expectedDeletedDocuments.add(documentReference);
    }
    expectedPreviousDocuments.add(previousDocument);

    final var newDocument = mock(Document.class);
    when(documentFactory.create(documentCreationRequestCaptor.capture())).thenReturn(newDocument);

    final var agentContext = AgentContext.empty().withConversation(previousConversationContext);

    AgentContext updatedAgentContext;
    try (var session = store.createSession(executionContext, agentContext)) {
      var loadResult = session.loadMessages(agentContext);
      var updatedConversation =
          session.storeMessages(agentContext, ConversationStoreRequest.of(loadResult.messages()));
      updatedAgentContext = agentContext.withConversation(updatedConversation);
    }

    assertThat(updatedAgentContext.conversation())
        .asInstanceOf(InstanceOfAssertFactories.type(CamundaDocumentConversationContext.class))
        .satisfies(conversation -> {
          assertThat(conversation.conversationId()).isNotEmpty();
          assertThat(conversation.document()).isEqualTo(newDocument);
          assertThat(conversation.previousDocuments())
              .containsExactlyElementsOf(expectedPreviousDocuments);
        });

    expectedDeletedDocuments.forEach(reference -> {
      verify(documentStore).deleteDocument(reference);
    });
  }

  @Test
  void doesNotFailWhenPurgingASinglePreviousDocumentFails() throws Exception {
    final var previousDocuments =
        IntStream.range(0, 3).mapToObj(i -> mock(Document.class)).toList();

    final var previousDocument = mock(Document.class);
    when(previousDocument.asInputStream())
        .thenReturn(documentContentAsInputStream(EXPECTED_DOCUMENT_CONTENT));

    final var previousConversationContext =
        CamundaDocumentConversationContext.builder("test-conversation")
            .document(previousDocument)
            .previousDocuments(previousDocuments)
            .build();

    final var failingReference = mock(CamundaDocumentReference.class);
    when(previousDocuments.get(0).reference()).thenReturn(failingReference);
    when(previousDocuments.get(1).reference()).thenReturn(mock(CamundaDocumentReference.class));

    doThrow(new RuntimeException("Test exception"))
        .when(documentStore)
        .deleteDocument(failingReference);

    final var newDocument = mock(Document.class);
    when(documentFactory.create(documentCreationRequestCaptor.capture())).thenReturn(newDocument);

    final var agentContext = AgentContext.empty().withConversation(previousConversationContext);

    AgentContext updatedAgentContext;
    try (var session = store.createSession(executionContext, agentContext)) {
      var loadResult = session.loadMessages(agentContext);
      var updatedConversation =
          session.storeMessages(agentContext, ConversationStoreRequest.of(loadResult.messages()));
      updatedAgentContext = agentContext.withConversation(updatedConversation);
    }

    assertThat(updatedAgentContext.conversation())
        .asInstanceOf(InstanceOfAssertFactories.type(CamundaDocumentConversationContext.class))
        .satisfies(conversation -> {
          assertThat(conversation.conversationId()).isNotEmpty();
          assertThat(conversation.document()).isEqualTo(newDocument);
          assertThat(conversation.previousDocuments())
              .containsExactly(
                  previousDocuments.get(0), // this failed to be purged
                  previousDocuments.get(2),
                  previousDocument);
        });
  }

  @Test
  void onJobCompletionFailed_deletesOrphanedDocument() {
    var documentReference = mock(CamundaDocumentReference.class);
    var document = mock(Document.class);
    when(document.reference()).thenReturn(documentReference);

    var conversationContext =
        CamundaDocumentConversationContext.builder("test-conversation").document(document).build();
    var agentContext = AgentContext.empty().withConversation(conversationContext);

    store.onJobCompletionFailed(
        executionContext,
        agentContext,
        new JobCompletionFailure.CommandFailure.CommandFailed(new RuntimeException("test")));

    verify(documentStore).deleteDocument(documentReference);
  }

  @Test
  void onJobCompletionFailed_swallowsDeleteFailure() {
    var documentReference = mock(CamundaDocumentReference.class);
    var document = mock(Document.class);
    when(document.reference()).thenReturn(documentReference);
    doThrow(new RuntimeException("delete failed"))
        .when(documentStore)
        .deleteDocument(documentReference);

    var conversationContext =
        CamundaDocumentConversationContext.builder("test-conversation").document(document).build();
    var agentContext = AgentContext.empty().withConversation(conversationContext);

    // should not throw
    store.onJobCompletionFailed(
        executionContext,
        agentContext,
        new JobCompletionFailure.CommandFailure.CommandFailed(new RuntimeException("test")));

    verify(documentStore).deleteDocument(documentReference);
  }

  @Test
  void onJobCompletionFailed_noOpWithoutConversationContext() {
    var agentContext = AgentContext.empty();

    store.onJobCompletionFailed(
        executionContext,
        agentContext,
        new JobCompletionFailure.CommandFailure.CommandFailed(new RuntimeException("test")));

    verifyNoInteractions(documentStore);
  }

  @Test
  void onJobCompletionFailed_noOpForNonCamundaDocumentReference() {
    var document = mock(Document.class);
    when(document.reference()).thenReturn(mock(DocumentReference.class));

    var conversationContext =
        CamundaDocumentConversationContext.builder("test-conversation").document(document).build();
    var agentContext = AgentContext.empty().withConversation(conversationContext);

    store.onJobCompletionFailed(
        executionContext,
        agentContext,
        new JobCompletionFailure.CommandFailure.CommandFailed(new RuntimeException("test")));

    verify(documentStore, never()).deleteDocument(any());
  }

  private void assertDocumentCreationRequest(
      DocumentCreationRequest creationRequest, AgentContext updatedAgentContext) {
    assertThat(creationRequest.processDefinitionId()).isEqualTo(BPMN_PROCESS_ID);
    assertThat(creationRequest.processInstanceKey()).isEqualTo(PROCESS_INSTANCE_KEY);
    assertThat(creationRequest.contentType()).isEqualTo("application/json");
    assertThat(creationRequest.fileName()).isEqualTo(ELEMENT_ID + "_conversation.json");
    assertThat(creationRequest.customProperties())
        .containsExactlyInAnyOrderEntriesOf(
            Map.ofEntries(
                Map.entry("conversationId", updatedAgentContext.conversation().conversationId()),
                Map.entry("customKey", "customValue")));
  }

  private void mockJobContext() {
    when(executionContext.jobContext().getBpmnProcessId()).thenReturn(BPMN_PROCESS_ID);
    when(executionContext.jobContext().getProcessInstanceKey()).thenReturn(PROCESS_INSTANCE_KEY);
    when(executionContext.jobContext().getElementId()).thenReturn(ELEMENT_ID);
  }

  private InputStream documentContentAsInputStream(DocumentContent documentContent)
      throws JsonProcessingException {
    return new ByteArrayInputStream(
        documentContentAsString(documentContent).getBytes(StandardCharsets.UTF_8));
  }

  private String documentContentAsString(DocumentContent documentContent)
      throws JsonProcessingException {
    return objectMapper.writeValueAsString(documentContent);
  }
}
