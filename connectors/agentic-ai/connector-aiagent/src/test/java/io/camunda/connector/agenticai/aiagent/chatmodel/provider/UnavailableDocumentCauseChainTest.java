/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider;

import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TEST_CHAT_MODEL;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.userMessage;
import static io.camunda.connector.agenticai.aiagent.agent.AgentErrorCodes.ERROR_CODE_FAILED_MODEL_CALL;
import static io.camunda.connector.agenticai.aiagent.request.v2.MistralChatModelConfiguration.MISTRAL_ID;
import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;

import com.anthropic.client.AnthropicClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.Client;
import com.openai.client.OpenAIClient;
import io.camunda.client.api.command.ClientHttpException;
import io.camunda.connector.agenticai.aiagent.agent.AgentTaskExecutionContext;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatModel;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatRequest;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic.AnthropicChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic.AnthropicContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic.AnthropicMessageRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic.AnthropicMessageResponseConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.bedrock.BedrockConverseChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.bedrock.BedrockConverseContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.bedrock.BedrockConverseRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.bedrock.BedrockConverseResponseConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.gemini.GeminiChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.gemini.GeminiContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.gemini.GeminiContentRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.gemini.GeminiContentResponseConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.ChatMessageConverterImpl;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.CloseableChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.ContentConverterImpl;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.LangChain4JChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.document.DocumentConversionException;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.document.DocumentToContentConverterImpl;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.jsonschema.JsonSchemaConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.tool.ToolCallConverterImpl;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.tool.ToolSpecificationConverterImpl;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.mistral.MistralChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.mistral.MistralCompletionsStreamAssembler;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.mistral.MistralDocumentUrlContentChunkStrategy;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.mistral.MistralReasoningContentDialect;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.OpenAiChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.OpenAiContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsResponseConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.responses.OpenAiResponsesRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.responses.OpenAiResponsesResponseConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.responses.OpenAiResponsesStrategy;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.responses.OpenAiResponsesStreamAssembler;
import io.camunda.connector.agenticai.aiagent.document.AgentDocumentUnavailableException;
import io.camunda.connector.agenticai.aiagent.document.AgentDocumentUnreadableException;
import io.camunda.connector.agenticai.aiagent.document.DocumentRestorer;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.request.DocumentsConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.PromptConfiguration.SystemPromptConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.PromptConfiguration.UserPromptConfiguration;
import io.camunda.connector.agenticai.aiagent.request.AgentTaskRequestData;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicApiBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicConnection;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel;
import io.camunda.connector.agenticai.aiagent.request.v2.AwsAuthentication;
import io.camunda.connector.agenticai.aiagent.request.v2.BedrockConverseChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.BedrockConverseChatModelConfiguration.BedrockConverseConnection;
import io.camunda.connector.agenticai.aiagent.request.v2.BedrockConverseChatModelConfiguration.BedrockConverseModel;
import io.camunda.connector.agenticai.aiagent.request.v2.CustomProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.GeminiChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.GeminiChatModelConfiguration.GeminiBackend.GeminiApiBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.GeminiChatModelConfiguration.GeminiBackend.GeminiApiBackend.GoogleGeminiApi;
import io.camunda.connector.agenticai.aiagent.request.v2.GeminiChatModelConfiguration.GeminiConnection;
import io.camunda.connector.agenticai.aiagent.request.v2.GeminiChatModelConfiguration.GeminiModel;
import io.camunda.connector.agenticai.aiagent.request.v2.MistralChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.MistralChatModelConfiguration.MistralBackend.MistralApiBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.MistralChatModelConfiguration.MistralBackend.MistralApiBackend.MistralApiConnection;
import io.camunda.connector.agenticai.aiagent.request.v2.MistralChatModelConfiguration.MistralConnection;
import io.camunda.connector.agenticai.aiagent.request.v2.MistralChatModelConfiguration.MistralEffort;
import io.camunda.connector.agenticai.aiagent.request.v2.MistralChatModelConfiguration.MistralModel;
import io.camunda.connector.agenticai.aiagent.request.v2.MistralChatModelConfiguration.MistralParameters;
import io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration.OpenAiApi.OpenAiResponsesApi;
import io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration.OpenAiApi.OpenAiResponsesApi.ResponsesParameters;
import io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration.OpenAiBackend.OpenAiApiBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration.OpenAiBackend.OpenAiApiBackend.OpenAiApiConnection;
import io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration.OpenAiModel;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import io.camunda.connector.agenticai.tools.schema.processdefinition.ProcessDefinitionAdHocToolElementsResolver;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentLinkParameters;
import io.camunda.connector.api.document.DocumentMetadata;
import io.camunda.connector.api.document.DocumentReference;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.runtime.test.outbound.TestJobContext;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeAsyncClient;

/**
 * The guard that every chat model keeps the {@link AgentDocumentUnavailableException} and the
 * {@link AgentDocumentUnreadableException} in the cause chain of its failure, so that the model
 * call finds them also when a chat model wrapped them. Each chat model runs its own request
 * conversion: it reads the content of a document that is not in its store, and it converts a
 * document whose content type it cannot read, which fails with its own exception that keeps its
 * type, code and message. The SDK client of the chat model is a mock that must not be reached. A
 * chat model that is new to the connector is added to {@link #chatModels()}.
 */
class UnavailableDocumentCauseChainTest {

  private static final ObjectMapper OBJECT_MAPPER = TestObjectMapperSupplier.INSTANCE;

  @ParameterizedTest
  @MethodSource("chatModels")
  void keepsTheFailureOfAMissingDocumentInTheCauseChainOfTheFailure(Supplier<ChatModel> chatModel) {
    final var stored =
        TestDocuments.documentFactory()
            .create(
                DocumentCreationRequest.from("%PDF-1.4".getBytes(StandardCharsets.UTF_8))
                    .contentType("application/pdf")
                    .fileName("report.pdf")
                    .build());
    final var unavailable =
        new AgentDocumentUnavailableException(
            AgentDocumentId.of(stored), new ClientHttpException(404, "Not Found"));
    final var request =
        new ChatRequest(
            executionContext(),
            new ConversationSnapshot(
                List.of(
                    userMessage(
                        List.of(
                            DocumentContent.documentContent(
                                new MissingDocument(stored, unavailable))))),
                List.of()));

    assertThatThrownBy(() -> chatModel.get().execute(request))
        .satisfies(e ->
            assertThat(ExceptionUtils.throwableOfType(e, AgentDocumentUnavailableException.class))
                .isSameAs(unavailable)
                .extracting(AgentDocumentUnavailableException::documentId)
                .isEqualTo(AgentDocumentId.of(stored)));
  }

  @ParameterizedTest(name = "{0}, content type {1}")
  @MethodSource("chatModelsAndUnreadableContentTypes")
  void keepsTheDocumentThatItCannotReadInTheCauseChainOfTheFailure(
      Supplier<ChatModel> chatModel, @Nullable String contentType) {
    final var factory = TestDocuments.documentFactory();
    final var agentDocument =
        AgentDocument.of(
            factory.create(
                DocumentCreationRequest.from("PK".getBytes(StandardCharsets.UTF_8))
                    .contentType(contentType)
                    .fileName("archive")
                    .build()),
            AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID));
    final var request =
        new ChatRequest(
            executionContext(),
            new ConversationSnapshot(
                List.of(
                    userMessage(
                        List.of(
                            DocumentContent.documentContent(
                                new DocumentRestorer(factory).restoreForModel(agentDocument))))),
                List.of()));

    final var failure = catchThrowable(() -> chatModel.get().execute(request));

    assertThat(failure)
        .hasMessageMatching(
            "(Unsupported content type '.*'|Content type is unset) for document with reference '.*'")
        .satisfiesAnyOf(
            e ->
                assertThat(e)
                    .asInstanceOf(InstanceOfAssertFactories.type(ConnectorException.class))
                    .extracting(ConnectorException::getErrorCode)
                    .isEqualTo(ERROR_CODE_FAILED_MODEL_CALL),
            e -> assertThat(e).isInstanceOf(DocumentConversionException.class));
    assertThat(ExceptionUtils.throwableOfType(failure, AgentDocumentUnreadableException.class))
        .isNotNull()
        .extracting(AgentDocumentUnreadableException::documentId)
        .isEqualTo(Optional.of(agentDocument.id()));
  }

  static Stream<Arguments> chatModelsAndUnreadableContentTypes() {
    return chatModels()
        .flatMap(chatModel ->
            Stream.of("application/zip", null).map(type -> Arguments.of(chatModel, type)));
  }

  static Stream<Named<Supplier<ChatModel>>> chatModels() {
    return Stream.of(
        Named.of("anthropic", UnavailableDocumentCauseChainTest::anthropic),
        Named.of("bedrock converse", UnavailableDocumentCauseChainTest::bedrockConverse),
        Named.of("gemini", UnavailableDocumentCauseChainTest::gemini),
        Named.of("langchain4j", UnavailableDocumentCauseChainTest::langChain4j),
        Named.of("mistral", UnavailableDocumentCauseChainTest::mistral),
        Named.of("openai", UnavailableDocumentCauseChainTest::openAi));
  }

  private static AgentExecutionContext executionContext() {
    return new AgentTaskExecutionContext(
        new TestJobContext(Map::of, () -> ""),
        TestDocuments.documentFactory(),
        new AgentTaskRequestData(
            castToNonNull(null),
            new SystemPromptConfiguration("system prompt"),
            new UserPromptConfiguration("user prompt", null),
            null,
            DocumentsConfiguration.REFERENCES_OFF,
            null,
            null,
            null),
        TEST_CHAT_MODEL,
        unreachable(ProcessDefinitionAdHocToolElementsResolver.class),
        List.of());
  }

  /** A collaborator, such as an SDK client, that the conversion of the request must not reach. */
  private static <T> T unreachable(Class<T> type) {
    return mock(
        type,
        invocation -> {
          throw new AssertionError(
              "The conversion of the request reached "
                  + type.getSimpleName()
                  + ": "
                  + invocation.getMethod());
        });
  }

  private static ChatModel anthropic() {
    return new AnthropicChatModel(
        unreachable(AnthropicClient.class),
        new AnthropicChatModelConfiguration(
            new AnthropicConnection(
                new AnthropicApiBackend(
                    new AnthropicApiBackend.AnthropicApi("sk-ant-test", null, null, null, null)),
                new AnthropicModel("claude-sonnet-4-6", null),
                null)),
        new AnthropicMessageRequestConverter(new AnthropicContentConverter(OBJECT_MAPPER)),
        new AnthropicMessageResponseConverter(OBJECT_MAPPER));
  }

  private static ChatModel bedrockConverse() {
    return new BedrockConverseChatModel(
        unreachable(BedrockRuntimeAsyncClient.class),
        new BedrockConverseChatModelConfiguration(
            new BedrockConverseConnection(
                "eu-central-1",
                null,
                new AwsAuthentication.AwsDefaultCredentialsChainAuthentication(),
                null,
                null,
                null,
                null,
                new BedrockConverseModel("us.amazon.nova-2-lite-v1:0", null))),
        new BedrockConverseRequestConverter(
            new BedrockConverseContentConverter(OBJECT_MAPPER), OBJECT_MAPPER),
        new BedrockConverseResponseConverter(),
        OBJECT_MAPPER);
  }

  private static ChatModel gemini() {
    return new GeminiChatModel(
        unreachable(Client.class),
        new GeminiChatModelConfiguration(
            new GeminiConnection(
                new GeminiApiBackend(new GoogleGeminiApi("gm-test", null)),
                new GeminiModel("gemini-3-pro-preview", null),
                null)),
        new GeminiContentRequestConverter(new GeminiContentConverter(OBJECT_MAPPER)),
        new GeminiContentResponseConverter());
  }

  private static ChatModel langChain4j() {
    final var jsonSchemaConverter = new JsonSchemaConverter(OBJECT_MAPPER);
    return new LangChain4JChatModel(
        unreachable(CloseableChatModel.class),
        new CustomProviderConfiguration("test-provider", "test-model", Map.of()),
        new ChatMessageConverterImpl(
            new ContentConverterImpl(OBJECT_MAPPER, new DocumentToContentConverterImpl()),
            new ToolCallConverterImpl(OBJECT_MAPPER),
            OBJECT_MAPPER),
        new ToolSpecificationConverterImpl(jsonSchemaConverter),
        jsonSchemaConverter);
  }

  private static ChatModel mistral() {
    return new MistralChatModel(
        unreachable(OpenAIClient.class),
        new MistralChatModelConfiguration(
            new MistralConnection(
                new MistralApiBackend(
                    new MistralApiConnection("sk-mistral-test", null, null, null, null)),
                new MistralModel("mistral-medium-latest"),
                new MistralParameters(512, MistralEffort.HIGH, 0.5, 0.9),
                null)),
        new OpenAiCompletionsRequestConverter(
            MISTRAL_ID,
            new OpenAiContentConverter(OBJECT_MAPPER),
            new MistralDocumentUrlContentChunkStrategy(OBJECT_MAPPER),
            OBJECT_MAPPER,
            new MistralReasoningContentDialect()),
        new OpenAiCompletionsResponseConverter(MISTRAL_ID, new MistralReasoningContentDialect()),
        new MistralCompletionsStreamAssembler());
  }

  private static ChatModel openAi() {
    return new OpenAiChatModel(
        unreachable(OpenAIClient.class),
        new OpenAiChatModelConfiguration(
            new OpenAiChatModelConfiguration.OpenAiConnection(
                new OpenAiResponsesApi(new ResponsesParameters(null, null, null, null)),
                new OpenAiApiBackend(
                    new OpenAiApiConnection("sk-openai-test", null, null, null, null, null, null)),
                new OpenAiModel("gpt-5.5"),
                null)),
        new OpenAiResponsesStrategy(
            new OpenAiResponsesRequestConverter(
                new OpenAiContentConverter(OBJECT_MAPPER), OBJECT_MAPPER),
            new OpenAiResponsesResponseConverter(),
            OpenAiResponsesStreamAssembler.accumulating()));
  }

  /**
   * A document that answers its metadata and reference like the stored document, but whose content
   * is not in the store: every read of the content fails with the given exception.
   */
  private static final class MissingDocument implements Document {

    private final Document stored;
    private final AgentDocumentUnavailableException unavailable;

    MissingDocument(Document stored, AgentDocumentUnavailableException unavailable) {
      this.stored = stored;
      this.unavailable = unavailable;
    }

    @Override
    public DocumentMetadata metadata() {
      return stored.metadata();
    }

    @Override
    public String asBase64() {
      throw unavailable;
    }

    @Override
    public InputStream asInputStream() {
      throw unavailable;
    }

    @Override
    public byte[] asByteArray() {
      throw unavailable;
    }

    @Override
    public DocumentReference reference() {
      return stored.reference();
    }

    @Override
    public String generateLink(DocumentLinkParameters parameters) {
      return stored.generateLink(parameters);
    }
  }
}
