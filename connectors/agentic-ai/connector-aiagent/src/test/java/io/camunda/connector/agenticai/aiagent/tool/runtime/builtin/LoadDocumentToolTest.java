/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.tool.runtime.builtin;

import static io.camunda.connector.agenticai.aiagent.TestAgentExecutionContext.withConfiguration;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TEST_CHAT_MODEL;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TEST_SYSTEM_PROMPT;
import static io.camunda.connector.agenticai.aiagent.model.message.content.TextContent.textContent;
import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.agent.DocumentHandlingResolver;
import io.camunda.connector.agenticai.aiagent.agent.LocalToolCallExecutor;
import io.camunda.connector.agenticai.aiagent.agent.ToolCallBatch;
import io.camunda.connector.agenticai.aiagent.agent.ToolCallResultsInputBuilder;
import io.camunda.connector.agenticai.aiagent.agent.TurnInput;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolResult;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolCallEffect;
import io.camunda.connector.agenticai.aiagent.document.DocumentParameterResolver;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentFeatures;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentMarker;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolKind;
import io.camunda.connector.agenticai.aiagent.tool.runtime.RuntimeToolCallImpl;
import io.camunda.connector.agenticai.aiagent.tool.runtime.RuntimeToolContextImpl;
import io.camunda.connector.agenticai.aiagent.tool.runtime.RuntimeTools;
import io.camunda.connector.agenticai.testutil.TestAgentFeatures;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.document.jackson.DocumentReferenceModel.CamundaDocumentMetadataModel;
import io.camunda.connector.document.jackson.DocumentReferenceModel.CamundaDocumentReferenceModel;
import io.camunda.connector.document.jackson.JacksonModuleDocumentDeserializer;
import io.camunda.connector.document.jackson.JacksonModuleDocumentDeserializer.DocumentModuleSettings;
import io.camunda.connector.document.jackson.JacksonModuleDocumentSerializer;
import io.camunda.connector.feel.jackson.JacksonModuleFeelFunction;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.store.CamundaDocumentStore;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import io.camunda.connector.runtime.core.intrinsic.DefaultIntrinsicFunctionExecutor;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * The {@code c8__load_document} tool run by the framework, the way the agent runs it: the runtime
 * tools runs the call and the input builder applies the effect of the result.
 */
class LoadDocumentToolTest {

  private static final AgentConfiguration CONFIGURATION =
      new AgentConfiguration(
          TEST_CHAT_MODEL, TEST_SYSTEM_PROMPT, castToNonNull(null), null, null, null, null);

  private static final Content CONTENT_FOLLOWS =
      textContent("The content of the document follows.");

  private static final AgentContext WITH_DOCUMENTS =
      AgentContext.empty().withFeatures(TestAgentFeatures.DOCUMENT_REFERENCES_ON);

  private final ObjectMapper objectMapper = objectMapperFor(InMemoryDocumentStore.INSTANCE);
  private final LoadDocumentTool tool = new LoadDocumentTool();
  private final RuntimeTools runtimeTools =
      new RuntimeTools(List.of(tool), objectMapper, new DocumentParameterResolver(objectMapper));
  private final LocalToolCallExecutor executor = new LocalToolCallExecutor(runtimeTools);
  private final DocumentHandlingResolver documentHandlingResolver =
      TestDocuments.documentHandlingResolver();

  private static ObjectMapper objectMapperFor(CamundaDocumentStore store) {
    final var copy = ConnectorsObjectMapperSupplier.getCopy();
    return copy.registerModules(
        new JacksonModuleDocumentDeserializer(
            new DocumentFactoryImpl(store),
            new DefaultIntrinsicFunctionExecutor(copy),
            DocumentModuleSettings.create()),
        new JacksonModuleFeelFunction(),
        new JacksonModuleDocumentSerializer());
  }

  private static AgentDocument camundaEntry(String id, String contentType, @Nullable Long size) {
    final var reference =
        new CamundaDocumentReferenceModel(
            "in-memory",
            id,
            null,
            new CamundaDocumentMetadataModel(contentType, null, size, id, null, null, null));
    return new AgentDocument(
        AgentDocumentId.of(id),
        AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID),
        reference);
  }

  /** The marker the agent appends to the tool result for a document whose content is loaded. */
  private static Content contentMarkerOf(AgentDocument entry) {
    return ObjectContent.objectContent(
        new AgentDocumentMarker(entry.id(), DocumentDelivery.CONTENT).toMap());
  }

  /** What the agent does with a load_document call: the entry and the input of the next turn. */
  private record Run(ToolCallBatch.Entry entry, TurnInput input) {

    ToolCallResultContent result() {
      return ((ToolCallResultMessage) input.messages().getFirst()).results().getFirst();
    }

    /**
     * What the expansion adds after the tool results: the markers of the documents whose content it
     * adds.
     */
    List<Content> addedContent() {
      final var withDerived =
          TestDocuments.documentExpander().withDerivedMessages(input.messages());
      return withDerived.size() < 2
          ? List.of()
          : ((UserMessage) withDerived.get(1)).content().stream().skip(1).toList();
    }
  }

  @Test
  void definitionHasASingleRequiredDocumentParameter() {
    final var definition = tool.definition();

    assertThat(LoadDocumentTool.NAME).isEqualTo("c8__load_document");
    assertThat(definition.description())
        .isEqualTo(
            "Loads the content of a document from the conversation. A document handle is an"
                + " object with the type \"camunda.agenticai.documentHandle\"; it holds no content. Pass"
                + " the handle of the document to load. Do not call it when the conversation has"
                + " no document handle. Do not load content that you already have.");
    // the stored schema is the schema of a document handle
    assertThat(definition.inputSchema())
        .isEqualTo(
            Map.of(
                "type",
                "object",
                "properties",
                Map.of(
                    "document", AgentDocumentHandle.schema("The handle of the document to load.")),
                "required",
                List.of("document")));
  }

  @Test
  void isOfferedToEveryAgentWithTheDocumentsFeatureOnly() {
    final var executionContext = withConfiguration(CONFIGURATION);

    assertThat(runtimeTools.enabledDefinitions(executionContext, WITH_DOCUMENTS))
        .extracting(definition -> definition.name())
        .containsExactly("c8__load_document");
    assertThat(
            runtimeTools.enabledDefinitions(
                executionContext,
                AgentContext.empty().withFeatures(List.of(AgentFeatures.RUNTIME_TOOLS))))
        .isEmpty();
  }

  @Test
  void loadsAKnownDocumentAndAsksTheAgentForItsContent() {
    final var entry = camundaEntry("doc-1", "text/plain", 10L);

    final var run = run(List.of(entry), call("1", "doc-1"));

    assertThat(run.entry().effects())
        .containsExactly(new ToolCallEffect.AddDocumentContent(AgentDocumentId.of("doc-1")));
    // the tool returns its text, the agent appends the marker of the content
    assertThat(run.entry().result().content()).containsExactly(CONTENT_FOLLOWS);
    assertThat(run.result().content()).containsExactly(CONTENT_FOLLOWS, contentMarkerOf(entry));
    assertThat(run.result().properties()).isEmpty();
    assertThat(run.addedContent()).containsExactly(contentMarkerOf(entry));
  }

  @Test
  void loadsADocumentPassedAsAStringWithItsHandle() {
    final var entry = camundaEntry("doc-1", "text/plain", 10L);

    final var withHandle =
        run(
            List.of(entry),
            callWith("1", "{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"doc-1\"}"));

    assertThat(withHandle.addedContent()).containsExactly(contentMarkerOf(entry));
  }

  @Test
  void loadsADocumentPassedAsItsPlainId() {
    final var entry = camundaEntry("doc-1", "text/plain", 10L);

    final var withId = run(List.of(entry), callWith("1", "doc-1"));

    assertThat(withId.entry().effects())
        .containsExactly(new ToolCallEffect.AddDocumentContent(AgentDocumentId.of("doc-1")));
    assertThat(withId.addedContent()).containsExactly(contentMarkerOf(entry));
  }

  @Test
  void loadsADocumentAgainWhenAnEarlierTurnLoadedItsContent() {
    final var entry = camundaEntry("doc-1", "text/plain", 10L);

    final var earlierTurn = run(List.of(entry), call("1", "doc-1"));
    final var laterTurn = run(List.of(entry), call("2", "doc-1"));

    for (final var run : List.of(earlierTurn, laterTurn)) {
      assertThat(run.entry().effects())
          .containsExactly(new ToolCallEffect.AddDocumentContent(AgentDocumentId.of("doc-1")));
      assertThat(run.result().content()).containsExactly(CONTENT_FOLLOWS, contentMarkerOf(entry));
      assertThat(run.addedContent()).containsExactly(contentMarkerOf(entry));
    }
  }

  @Test
  void answersAMissingDocumentWithAnErrorWithoutEffects() {
    final var context =
        new RuntimeToolContextImpl(withConfiguration(CONFIGURATION), WITH_DOCUMENTS);
    final var arguments =
        new RuntimeToolCallImpl("1", LoadDocumentTool.NAME, Map.of(), objectMapper);

    final var result = tool.call(context, arguments);

    assertThat(result)
        .isEqualTo(
            RuntimeToolResult.error(
                "Parameter 'document' is required: pass the handle of a document from the conversation."));
  }

  private static ToolCall call(String id, String documentId) {
    return callWith(id, Map.of("type", AgentDocumentHandle.TYPE, "id", documentId));
  }

  private static ToolCall callWith(String id, Object documentArgument) {
    return new ToolCall(id, LoadDocumentTool.NAME, Map.of("document", documentArgument))
        .withKind(ToolKind.RUNTIME);
  }

  private Run run(List<AgentDocument> entries, ToolCall call) {
    final var agentContext = WITH_DOCUMENTS.withDocuments(AgentDocuments.of(entries));
    final var batchEntries =
        executor.execute(
            withConfiguration(CONFIGURATION),
            agentContext,
            documentHandlingResolver.resolve(agentContext),
            List.of(call));
    final var batch = ToolCallBatch.of(List.of(call)).withEntries(batchEntries);
    final var input =
        new ToolCallResultsInputBuilder()
            .toolCallResultsInput(
                agentContext.documents(), batch, documentHandlingResolver.resolve(agentContext));
    return new Run(batchEntries.getFirst(), input);
  }
}
