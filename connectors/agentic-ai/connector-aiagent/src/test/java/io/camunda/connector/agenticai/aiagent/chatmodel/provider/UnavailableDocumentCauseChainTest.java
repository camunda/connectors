/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.anthropic.client.AnthropicClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.Client;
import com.openai.client.OpenAIClient;
import io.camunda.client.api.command.ClientHttpException;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatModel;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatRequest;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic.AnthropicChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic.AnthropicMessageRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic.AnthropicMessageResponseConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.bedrock.BedrockConverseChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.bedrock.BedrockConverseRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.bedrock.BedrockConverseResponseConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.gemini.GeminiChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.gemini.GeminiContentRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.gemini.GeminiContentResponseConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.ChatMessageConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.CloseableChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.LangChain4JChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.jsonschema.JsonSchemaConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.tool.ToolSpecificationConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.mistral.MistralChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.OpenAiChatModel;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.OpenAiApiFamilyStrategy;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsResponseConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.family.completions.OpenAiCompletionsStreamAssembler;
import io.camunda.connector.agenticai.aiagent.document.AgentDocumentUnavailableException;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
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
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeAsyncClient;

/**
 * The guard that every chat model keeps the {@link AgentDocumentUnavailableException} in the cause
 * chain of its failure, so that the model call finds it also when a chat model wrapped it. A chat
 * model that is new to the connector is added to {@link #chatModelsFailingWith()}.
 */
class UnavailableDocumentCauseChainTest {

  private static final AgentExecutionContext EXECUTION_CONTEXT = executionContext();

  private static final ChatRequest REQUEST =
      new ChatRequest(EXECUTION_CONTEXT, new ConversationSnapshot(List.of(), List.of()));

  static Stream<Named<Function<RuntimeException, ChatModel>>> chatModelsFailingWith() {
    return Stream.of(
        Named.of("anthropic", UnavailableDocumentCauseChainTest::anthropic),
        Named.of("bedrock converse", UnavailableDocumentCauseChainTest::bedrockConverse),
        Named.of("gemini", UnavailableDocumentCauseChainTest::gemini),
        Named.of("langchain4j", UnavailableDocumentCauseChainTest::langChain4j),
        Named.of("mistral", UnavailableDocumentCauseChainTest::mistral),
        Named.of("openai", UnavailableDocumentCauseChainTest::openAi));
  }

  @ParameterizedTest
  @MethodSource("chatModelsFailingWith")
  void keepsTheFailureOfAMissingDocumentInTheCauseChainOfTheFailure(
      Function<RuntimeException, ChatModel> chatModelFailingWith) {
    final var unavailable =
        new AgentDocumentUnavailableException(
            AgentDocumentId.of("doc"), new ClientHttpException(404, "Not Found"));
    final var chatModel = chatModelFailingWith.apply(unavailable);

    assertThatThrownBy(() -> chatModel.execute(REQUEST))
        .satisfies(e ->
            assertThat(ExceptionUtils.throwableOfType(e, AgentDocumentUnavailableException.class))
                .isSameAs(unavailable));
  }

  private static AgentExecutionContext executionContext() {
    final var executionContext = mock(AgentExecutionContext.class);
    when(executionContext.configuration()).thenReturn(mock(AgentConfiguration.class));
    return executionContext;
  }

  private static ChatModel anthropic(RuntimeException failure) {
    final var requestConverter = mock(AnthropicMessageRequestConverter.class);
    when(requestConverter.toMessageCreateParams(any(), any(), any())).thenThrow(failure);
    return new AnthropicChatModel(
        mock(AnthropicClient.class),
        new AnthropicChatModelConfiguration(
            new AnthropicConnection(
                new AnthropicApiBackend(
                    new AnthropicApiBackend.AnthropicApi("sk-ant-test", null, null, null, null)),
                new AnthropicModel("claude-sonnet-4-6", null),
                null)),
        requestConverter,
        mock(AnthropicMessageResponseConverter.class));
  }

  private static ChatModel bedrockConverse(RuntimeException failure) {
    final var requestConverter = mock(BedrockConverseRequestConverter.class);
    when(requestConverter.toConverseStreamRequest(any(), any(), any())).thenThrow(failure);
    return new BedrockConverseChatModel(
        mock(BedrockRuntimeAsyncClient.class),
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
        requestConverter,
        mock(BedrockConverseResponseConverter.class),
        new ObjectMapper());
  }

  private static ChatModel gemini(RuntimeException failure) {
    final var requestConverter = mock(GeminiContentRequestConverter.class);
    when(requestConverter.toContents(any())).thenThrow(failure);
    return new GeminiChatModel(
        mock(Client.class),
        new GeminiChatModelConfiguration(
            new GeminiConnection(
                new GeminiApiBackend(new GoogleGeminiApi("gm-test", null)),
                new GeminiModel("gemini-3-pro-preview", null),
                null)),
        requestConverter,
        mock(GeminiContentResponseConverter.class));
  }

  private static ChatModel langChain4j(RuntimeException failure) {
    final var chatMessageConverter = mock(ChatMessageConverter.class);
    when(chatMessageConverter.map(anyList(), any(), any())).thenThrow(failure);
    return new LangChain4JChatModel(
        mock(CloseableChatModel.class),
        new CustomProviderConfiguration("test-provider", "test-model", Map.of()),
        chatMessageConverter,
        mock(ToolSpecificationConverter.class),
        mock(JsonSchemaConverter.class));
  }

  private static ChatModel mistral(RuntimeException failure) {
    final var requestConverter = mock(OpenAiCompletionsRequestConverter.class);
    when(requestConverter.toRequest(any(), any(), any())).thenThrow(failure);
    return new MistralChatModel(
        mock(OpenAIClient.class),
        new MistralChatModelConfiguration(
            new MistralConnection(
                new MistralApiBackend(
                    new MistralApiConnection("sk-mistral-test", null, null, null, null)),
                new MistralModel("mistral-medium-latest"),
                new MistralParameters(512, MistralEffort.HIGH, 0.5, 0.9),
                null)),
        requestConverter,
        mock(OpenAiCompletionsResponseConverter.class),
        mock(OpenAiCompletionsStreamAssembler.class));
  }

  private static ChatModel openAi(RuntimeException failure) {
    final var strategy = mock(OpenAiApiFamilyStrategy.class);
    when(strategy.call(any(), any(), any())).thenThrow(failure);
    return new OpenAiChatModel(
        mock(OpenAIClient.class),
        new OpenAiChatModelConfiguration(
            new OpenAiChatModelConfiguration.OpenAiConnection(
                new OpenAiResponsesApi(new ResponsesParameters(null, null, null, null)),
                new OpenAiApiBackend(
                    new OpenAiApiConnection("sk-openai-test", null, null, null, null, null, null)),
                new OpenAiModel("gpt-5.5"),
                null)),
        strategy);
  }
}
