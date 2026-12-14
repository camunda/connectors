/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TOOL_CALLS;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.assistantMessage;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.userMessage;
import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.aiagent.TestMessagesFixture;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic.AnthropicContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.bedrock.BedrockConverseContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.gemini.GeminiContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.OpenAiContentConverter;
import io.camunda.connector.agenticai.aiagent.conversation.AgentConversation;
import io.camunda.connector.agenticai.aiagent.conversation.AgentInput;
import io.camunda.connector.agenticai.aiagent.conversation.TurnReconstructor;
import io.camunda.connector.agenticai.aiagent.memory.conversation.inprocess.InProcessConversationContext;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentState;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentMarker;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentContentCapabilities;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.request.PromptConfiguration.UserPromptConfiguration;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistry;
import io.camunda.connector.agenticai.testutil.TestAgentFeatures;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The model gets the tag of a document in a tool result: the composed messages are windowed through
 * the agent documents and every provider converter renders the result of the window with the tags.
 */
class ToolResultDocumentRenderingTest {

  private static final AgentContext CONTEXT =
      AgentContext.builder()
          .state(AgentState.READY)
          .features(TestAgentFeatures.DOCUMENT_REFERENCES_ON)
          .conversation(InProcessConversationContext.builder("conv").build())
          .build();
  private static final AgentConfiguration CONFIGURATION =
      new AgentConfiguration(
          TestMessagesFixture.TEST_CHAT_MODEL,
          TestMessagesFixture.TEST_SYSTEM_PROMPT,
          castToNonNull(null),
          null,
          null,
          null,
          null);

  private final DocumentFactoryImpl documentFactory =
      new DocumentFactoryImpl(InMemoryDocumentStore.INSTANCE);

  private AgentConversationTurnInputComposerImpl composer;
  private DocumentHandlingResolver documentHandlingResolver;

  @BeforeEach
  void setUp() {
    final var gatewayToolHandlers = mock(GatewayToolHandlerRegistry.class);
    when(gatewayToolHandlers.transformToolCallResults(any(), any()))
        .thenAnswer(invocation -> invocation.getArgument(1));
    when(gatewayToolHandlers.handlerForToolDefinition(any())).thenReturn(Optional.empty());
    composer =
        new AgentConversationTurnInputComposerImpl(
            gatewayToolHandlers, new ToolCallResultsInputBuilder());
    documentHandlingResolver = TestDocuments.documentHandlingResolver(gatewayToolHandlers);
  }

  private Document document(String content, String fileName, String contentType) {
    return documentFactory.create(
        DocumentCreationRequest.from(content.getBytes(StandardCharsets.UTF_8))
            .contentType(contentType)
            .fileName(fileName)
            .build());
  }

  @Test
  void everyProviderRendersTheDocumentsOfTheWindowedToolResultsAsTags() {
    final var bare = document("bare", "bare.pdf", "application/pdf");
    final var nested = document("nested", "nested.txt", "text/plain");
    final var results =
        List.of(
            ToolCallResult.builder().id("abcdef").name("getWeather").content(bare).build(),
            ToolCallResult.builder()
                .id("fedcba")
                .name("getDateTime")
                .content(Map.of("status", 200, "file", nested))
                .build());
    final var previous =
        TurnReconstructor.reconstruct(
            List.of(userMessage("hi"), assistantMessage("thinking", TOOL_CALLS)));

    final var nextTurn =
        composer.assemble(
            (CompositionResult.Ready)
                composer.resolve(
                    CONFIGURATION,
                    CONTEXT,
                    documentHandlingResolver.resolve(CONTEXT),
                    previous,
                    AgentInput.from(
                        new UserPromptConfiguration("user input", List.of()),
                        DocumentDelivery.CONTENT,
                        results)));

    // the stored message holds both documents as their markers
    final var stored = (ToolCallResultMessage) nextTurn.messages().getFirst();
    assertThat(stored.results().get(0).content())
        .containsExactly(
            ObjectContent.objectContent(
                new AgentDocumentMarker(AgentDocumentId.of(bare), DocumentDelivery.REFERENCE)
                    .toMap()));
    assertThat(stored.results().get(1).content()).singleElement().isInstanceOf(ObjectContent.class);

    final var agentDocuments = AgentDocuments.empty().register(nextTurn.documents());
    final var conversation =
        AgentConversation.rehydrate(
            CONFIGURATION,
            CONTEXT.withDocuments(agentDocuments),
            previous,
            null,
            nextTurn.messages());
    final var windowed =
        documentHandlingResolver
            .resolve(conversation.persistedContext())
            .forModel(
                conversation.window(100),
                conversation.persistedContext(),
                TestDocuments.documentFactory(),
                DocumentContentCapabilities.defaults())
            .messages()
            .stream()
            .filter(ToolCallResultMessage.class::isInstance)
            .map(ToolCallResultMessage.class::cast)
            .findFirst()
            .orElseThrow();

    // the providers never see a reference: the windowed result holds the handle of the document
    assertThat(windowed.results().get(0).content())
        .containsExactly(TextContent.textContent(TestDocuments.handleText(bare)));
    assertThat(windowed.results().get(1).content())
        .containsExactly(
            ObjectContent.objectContent(
                Map.of("status", 200, "file", TestDocuments.handleObject(nested))));

    for (int i = 0; i < results.size(); i++) {
      final var fileName = i == 0 ? "bare.pdf" : "nested.txt";
      final var rendered = renderedByEveryProvider(windowed.results().get(i).content());
      // the document is in the request as a tag, not as its reference
      assertThat(rendered)
          .allSatisfy(text -> assertThat(text).contains(fileName).doesNotContain("storeId"));
    }
  }

  private static List<String> renderedByEveryProvider(
      List<io.camunda.connector.agenticai.aiagent.model.message.content.Content> content) {
    final var mapper = TestObjectMapperSupplier.INSTANCE;
    return List.of(
        new AnthropicContentConverter(mapper).toToolResultBlocks(content).toString(),
        new BedrockConverseContentConverter(mapper).toToolResultBlocks(content).toString(),
        new GeminiContentConverter(mapper).toFunctionResponseParts(content).toString(),
        new OpenAiContentConverter(mapper).toResponsesToolResultOutputItems(content).toString());
  }
}
