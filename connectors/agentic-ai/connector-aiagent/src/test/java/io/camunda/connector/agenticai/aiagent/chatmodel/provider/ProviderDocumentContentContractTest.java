/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.anthropic.client.AnthropicClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.Client;
import com.openai.client.OpenAIClient;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatModel;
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
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.ChatMessageConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.CloseableChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.LangChain4JChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.document.DocumentToContentConverterImpl;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.jsonschema.JsonSchemaConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.tool.ToolSpecificationConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.mistral.MistralChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.mistral.MistralDocumentUrlContentChunkStrategy;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.OpenAiChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.OpenAiContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.OpenAiDocumentParts;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.OpenAiApiFamilyStrategy;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsContentChunkStrategy;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsResponseConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsStreamAssembler;
import io.camunda.connector.agenticai.aiagent.model.chatmodel.ChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentContentCapabilities;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentContentKind;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.BedrockConverseChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.GeminiChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.MistralChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.OpenAiChatModelConfiguration;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.runtime.core.document.InlineDocument;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeAsyncClient;

/**
 * Shared contract test verifying that every chat model provider's content converter reads every
 * content type declared by its {@link ChatModel#documentContentCapabilities()} and rejects
 * undeclared content types.
 */
class ProviderDocumentContentContractTest {

  private static final ObjectMapper OBJECT_MAPPER = TestObjectMapperSupplier.INSTANCE;

  private static final List<String> UNIVERSALLY_UNSUPPORTED_MIME_TYPES =
      List.of("application/zip", "application/octet-stream", "video/mp4");

  private static final String DOCX_MIME_TYPE =
      "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

  record ProviderContract(
      String name,
      ChatModel chatModel,
      DocumentContentCapabilities converterCapabilities,
      Function<Document, Object> convert) {

    @Override
    public String toString() {
      return name;
    }
  }

  private static List<ProviderContract> providers() {
    final var anthropicConverter = new AnthropicContentConverter(OBJECT_MAPPER);
    final var bedrockConverter = new BedrockConverseContentConverter(OBJECT_MAPPER);
    final var geminiConverter = new GeminiContentConverter(OBJECT_MAPPER);
    final var openAiResponsesConverter = new OpenAiContentConverter(OBJECT_MAPPER);
    final var openAiCompletionsConverter =
        OpenAiCompletionsContentChunkStrategy.openAi(OBJECT_MAPPER);
    final var mistralConverter = new MistralDocumentUrlContentChunkStrategy(OBJECT_MAPPER);
    final var langChain4jConverter = new DocumentToContentConverterImpl();

    return List.of(
        new ProviderContract(
            "Anthropic",
            new AnthropicChatModel(
                mock(AnthropicClient.class),
                mock(AnthropicChatModelConfiguration.class),
                mock(AnthropicMessageRequestConverter.class),
                mock(AnthropicMessageResponseConverter.class)),
            AnthropicContentConverter.DOCUMENT_CONTENT_CAPABILITIES,
            doc ->
                anthropicConverter.toContentBlockParams(
                    List.of(DocumentContent.documentContent(doc)))),
        new ProviderContract(
            "BedrockConverse",
            new BedrockConverseChatModel(
                mock(BedrockRuntimeAsyncClient.class),
                mock(BedrockConverseChatModelConfiguration.class),
                mock(BedrockConverseRequestConverter.class),
                mock(BedrockConverseResponseConverter.class),
                OBJECT_MAPPER),
            BedrockConverseContentConverter.DOCUMENT_CONTENT_CAPABILITIES,
            doc -> bedrockConverter.toContentBlocks(List.of(DocumentContent.documentContent(doc)))),
        new ProviderContract(
            "Gemini",
            new GeminiChatModel(
                mock(Client.class),
                mock(GeminiChatModelConfiguration.class),
                mock(GeminiContentRequestConverter.class),
                mock(GeminiContentResponseConverter.class)),
            GeminiContentConverter.DOCUMENT_CONTENT_CAPABILITIES,
            doc -> geminiConverter.toParts(List.of(DocumentContent.documentContent(doc)))),
        new ProviderContract(
            "OpenAI Responses",
            new OpenAiChatModel(
                mock(OpenAIClient.class),
                mock(OpenAiChatModelConfiguration.class),
                mock(OpenAiApiFamilyStrategy.class)),
            OpenAiDocumentParts.DOCUMENT_CONTENT_CAPABILITIES,
            doc ->
                openAiResponsesConverter.toResponsesContentParts(
                    List.of(DocumentContent.documentContent(doc)))),
        new ProviderContract(
            "OpenAI Completions",
            new OpenAiChatModel(
                mock(OpenAIClient.class),
                mock(OpenAiChatModelConfiguration.class),
                mock(OpenAiApiFamilyStrategy.class)),
            OpenAiDocumentParts.DOCUMENT_CONTENT_CAPABILITIES,
            doc ->
                openAiCompletionsConverter.toContentParts(
                    List.of(DocumentContent.documentContent(doc)))),
        new ProviderContract(
            "Mistral",
            new MistralChatModel(
                mock(OpenAIClient.class),
                mock(MistralChatModelConfiguration.class),
                mock(OpenAiCompletionsRequestConverter.class),
                mock(OpenAiCompletionsResponseConverter.class),
                mock(OpenAiCompletionsStreamAssembler.class)),
            MistralDocumentUrlContentChunkStrategy.DOCUMENT_CONTENT_CAPABILITIES,
            doc -> mistralConverter.toContentParts(List.of(DocumentContent.documentContent(doc)))),
        new ProviderContract(
            "LangChain4j",
            new LangChain4JChatModel(
                mock(CloseableChatModel.class),
                mock(ChatModelConfiguration.class),
                mock(ChatMessageConverter.class),
                mock(ToolSpecificationConverter.class),
                mock(JsonSchemaConverter.class)),
            DocumentToContentConverterImpl.DOCUMENT_CONTENT_CAPABILITIES,
            langChain4jConverter::convert));
  }

  private static Stream<Arguments> declaredMimeTypesPerProvider() {
    return providers().stream()
        .flatMap(provider ->
            provider.chatModel().documentContentCapabilities().sampleMimeTypes().stream()
                .flatMap(mimeType ->
                    Stream.of(
                        Arguments.of(provider, mimeType),
                        Arguments.of(
                            provider, mimeType.toUpperCase(Locale.ROOT) + "; charset=UTF-8"))));
  }

  private static Stream<Arguments> unsupportedMimeTypesPerProvider() {
    return providers().stream()
        .flatMap(provider ->
            UNIVERSALLY_UNSUPPORTED_MIME_TYPES.stream()
                .map(mimeType -> Arguments.of(provider, mimeType)));
  }

  private static Stream<ProviderContract> allProviders() {
    return providers().stream();
  }

  @ParameterizedTest(name = "{0} reads declared content type {1}")
  @MethodSource("declaredMimeTypesPerProvider")
  void converterReadsEveryContentTypeDeclaredByItsProvider(
      ProviderContract provider, String contentType) {
    final var document = new InlineDocument("sample-content", "sample.bin", contentType);

    final var converted = provider.convert().apply(document);

    assertThat(converted).isNotNull();
    if (converted instanceof List<?> list) {
      assertThat(list).hasSize(1);
    }
  }

  @ParameterizedTest(name = "{0} rejects undeclared content type {1}")
  @MethodSource("unsupportedMimeTypesPerProvider")
  void converterRejectsUndeclaredContentTypes(ProviderContract provider, String contentType) {
    final var document = new InlineDocument("sample-content", "sample.bin", contentType);

    assertThat(provider.chatModel().documentContentCapabilities().classify(contentType)).isEmpty();
    assertThatThrownBy(() -> provider.convert().apply(document))
        .isInstanceOf(RuntimeException.class)
        .hasMessageContaining("Unsupported content type");
  }

  @ParameterizedTest(name = "{0} chat model exposes the exact capabilities its converter uses")
  @MethodSource("allProviders")
  void chatModelDeclarationSharesTheSameSourceAsItsConverter(ProviderContract provider) {
    assertThat(provider.chatModel().documentContentCapabilities())
        .isSameAs(provider.converterCapabilities());
  }

  @Test
  void bedrockDeclaresOfficeDocumentsWhileOtherProvidersRejectThem() {
    assertThat(
            BedrockConverseContentConverter.DOCUMENT_CONTENT_CAPABILITIES.classify(DOCX_MIME_TYPE))
        .contains(DocumentContentKind.OFFICE);
    assertThat(AnthropicContentConverter.DOCUMENT_CONTENT_CAPABILITIES.classify(DOCX_MIME_TYPE))
        .isEmpty();
    assertThat(GeminiContentConverter.DOCUMENT_CONTENT_CAPABILITIES.classify(DOCX_MIME_TYPE))
        .isEmpty();
    assertThat(OpenAiDocumentParts.DOCUMENT_CONTENT_CAPABILITIES.classify(DOCX_MIME_TYPE))
        .isEmpty();
    assertThat(
            MistralDocumentUrlContentChunkStrategy.DOCUMENT_CONTENT_CAPABILITIES.classify(
                DOCX_MIME_TYPE))
        .isEmpty();
    assertThat(
            DocumentToContentConverterImpl.DOCUMENT_CONTENT_CAPABILITIES.classify(DOCX_MIME_TYPE))
        .isEmpty();
  }
}
