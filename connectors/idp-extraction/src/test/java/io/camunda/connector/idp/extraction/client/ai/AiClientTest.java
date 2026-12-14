/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.idp.extraction.client.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.langchain4j.data.image.Image;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.PdfFileContent;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.pdf.PdfFile;
import dev.langchain4j.model.bedrock.BedrockChatModel;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentLinkParameters;
import io.camunda.connector.api.document.DocumentMetadata;
import io.camunda.connector.idp.extraction.client.ai.base.AiClient;
import io.camunda.connector.idp.extraction.model.ConverseData;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.DefaultAwsResponseMetadata;
import software.amazon.awssdk.awscore.util.AwsHeader;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ConversationRole;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseOutput;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseRequest;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseResponse;
import software.amazon.awssdk.services.bedrockruntime.model.DocumentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.Message;
import software.amazon.awssdk.services.bedrockruntime.model.StopReason;

@ExtendWith(MockitoExtension.class)
class AiClientTest {

  @Mock private ChatModel mockChatModel;

  @Mock private Document mockDocument;

  @Mock private DocumentMetadata mockMetadata;

  // Test implementation of abstract AiClient for testing base functionality
  private static class TestAiClient extends AiClient {
    public TestAiClient(ChatModel chatModel) {
      this.chatModel = chatModel;
    }
  }

  @Nested
  class BaseFunctionalityTests {

    @Test
    void chat_shouldSucceed_withSingleStringInput() {
      // given
      TestAiClient client = new TestAiClient(mockChatModel);
      String input = "Hello AI";
      String expectedResponse = "Hello! How can I help you?";

      when(mockChatModel.chat(input)).thenReturn(expectedResponse);

      // when
      String response = client.chat(input);

      // then
      assertThat(response).isEqualTo(expectedResponse);
      verify(mockChatModel).chat(input);
    }

    @Test
    void chat_shouldSucceed_withSystemAndUserMessages() {
      // given
      TestAiClient client = new TestAiClient(mockChatModel);
      String systemMessage = "You are a helpful assistant";
      String userMessage = "Extract data from this document";

      ChatResponse chatResponse = createChatResponse("Extracted data");
      when(mockChatModel.chat(any(ChatMessage.class), any(ChatMessage.class)))
          .thenReturn(chatResponse);

      // when
      ChatResponse response = client.chat(systemMessage, userMessage);

      // then
      assertThat(response).isNotNull();
      assertThat(response.aiMessage().text()).isEqualTo("Extracted data");
      verify(mockChatModel).chat(any(ChatMessage.class), any(ChatMessage.class));
    }

    @Test
    void chat_shouldSendPdfAsBase64_evenWhenDocumentLinkIsAvailable() {
      // given
      TestAiClient client = new TestAiClient(mockChatModel);
      when(mockDocument.metadata()).thenReturn(mockMetadata);
      when(mockMetadata.getContentType()).thenReturn("application/pdf");
      lenient()
          .when(mockDocument.generateLink(any(DocumentLinkParameters.class)))
          .thenReturn("https://example.com/document.pdf");
      when(mockDocument.asBase64()).thenReturn("base64pdf");
      when(mockChatModel.chat(any(ChatMessage.class), any(ChatMessage.class)))
          .thenReturn(createChatResponse("Extracted data"));

      // when
      ChatResponse response =
          client.chat("You are a helpful assistant", "Extract data from this PDF", mockDocument);

      // then
      assertThat(response.aiMessage().text()).isEqualTo("Extracted data");
      verify(mockDocument, never()).generateLink(any(DocumentLinkParameters.class));
      PdfFile pdfFile = sentContent(PdfFileContent.class).pdfFile();
      assertThat(pdfFile.url()).isNull();
      assertThat(pdfFile.base64Data()).isEqualTo("base64pdf");
      assertThat(pdfFile.mimeType()).isEqualTo("application/pdf");
    }

    @Test
    void chat_shouldSendImageAsBase64_evenWhenDocumentLinkIsAvailable() {
      // given
      TestAiClient client = new TestAiClient(mockChatModel);
      when(mockDocument.metadata()).thenReturn(mockMetadata);
      when(mockMetadata.getContentType()).thenReturn("image/png");
      lenient()
          .when(mockDocument.generateLink(any(DocumentLinkParameters.class)))
          .thenReturn("https://example.com/image.png");
      when(mockDocument.asBase64()).thenReturn("base64image");
      when(mockChatModel.chat(any(ChatMessage.class), any(ChatMessage.class)))
          .thenReturn(createChatResponse("Extracted data"));

      // when
      ChatResponse response =
          client.chat("You are a helpful assistant", "Extract data from this image", mockDocument);

      // then
      assertThat(response.aiMessage().text()).isEqualTo("Extracted data");
      verify(mockDocument, never()).generateLink(any(DocumentLinkParameters.class));
      Image image = sentContent(ImageContent.class).image();
      assertThat(image.url()).isNull();
      assertThat(image.base64Data()).isEqualTo("base64image");
      assertThat(image.mimeType()).isEqualTo("image/png");
    }

    @Test
    void chat_shouldSendDocumentAsPdf_whenContentTypeIsNull() {
      // given
      TestAiClient client = new TestAiClient(mockChatModel);
      when(mockDocument.metadata()).thenReturn(null);
      when(mockDocument.asBase64()).thenReturn("base64content");
      when(mockChatModel.chat(any(ChatMessage.class), any(ChatMessage.class)))
          .thenReturn(createChatResponse("Extracted data"));

      // when
      client.chat("You are a helpful assistant", "Extract data from this document", mockDocument);

      // then
      PdfFile pdfFile = sentContent(PdfFileContent.class).pdfFile();
      assertThat(pdfFile.base64Data()).isEqualTo("base64content");
      assertThat(pdfFile.mimeType()).isEqualTo("application/pdf");
    }

    private <T extends Content> T sentContent(Class<T> type) {
      ArgumentCaptor<ChatMessage> userMessage = ArgumentCaptor.forClass(ChatMessage.class);
      verify(mockChatModel).chat(any(ChatMessage.class), userMessage.capture());
      List<Content> contents = ((UserMessage) userMessage.getValue()).contents();
      assertThat(contents).hasSize(2);
      assertThat(contents.get(1)).isInstanceOf(type);
      return type.cast(contents.get(1));
    }
  }

  @Nested
  class BedrockDocumentTests {

    @Test
    void chat_shouldSendDocumentBytesToBedrock_whenDocumentLinkIsAvailable() {
      // given: the real langchain4j Bedrock model, which rejects media given by URL
      BedrockRuntimeClient bedrockRuntimeClient = mock(BedrockRuntimeClient.class);
      when(bedrockRuntimeClient.converse(any(ConverseRequest.class)))
          .thenReturn(
              (ConverseResponse)
                  ConverseResponse.builder()
                      .output(
                          ConverseOutput.builder()
                              .message(
                                  Message.builder()
                                      .role(ConversationRole.ASSISTANT)
                                      .content(ContentBlock.fromText("Extracted data"))
                                      .build())
                              .build())
                      .stopReason(StopReason.END_TURN)
                      .usage(
                          software.amazon.awssdk.services.bedrockruntime.model.TokenUsage.builder()
                              .inputTokens(10)
                              .outputTokens(5)
                              .totalTokens(15)
                              .build())
                      .responseMetadata(
                          DefaultAwsResponseMetadata.create(
                              Map.of(AwsHeader.AWS_REQUEST_ID, "test-request-id")))
                      .build());
      TestAiClient client =
          new TestAiClient(
              BedrockChatModel.builder()
                  .client(bedrockRuntimeClient)
                  .modelId("anthropic.claude-3-5-sonnet-20240620-v1:0")
                  .build());

      byte[] pdfBytes = "%PDF-1.4 test".getBytes();
      when(mockDocument.metadata()).thenReturn(mockMetadata);
      when(mockMetadata.getContentType()).thenReturn("application/pdf");
      lenient()
          .when(mockDocument.generateLink(any(DocumentLinkParameters.class)))
          .thenReturn("https://example.com/document.pdf");
      when(mockDocument.asBase64()).thenReturn(Base64.getEncoder().encodeToString(pdfBytes));

      // when
      ChatResponse response =
          client.chat("You are a helpful assistant", "Extract data from this PDF", mockDocument);

      // then
      assertThat(response.aiMessage().text()).isEqualTo("Extracted data");
      ArgumentCaptor<ConverseRequest> request = ArgumentCaptor.forClass(ConverseRequest.class);
      verify(bedrockRuntimeClient).converse(request.capture());
      DocumentBlock document =
          request.getValue().messages().getFirst().content().stream()
              .map(ContentBlock::document)
              .filter(Objects::nonNull)
              .findFirst()
              .orElseThrow();
      assertThat(document.source().bytes().asByteArray()).isEqualTo(pdfBytes);
    }
  }

  @Nested
  class ImplementationConfigurationTests {

    @Test
    void openAiClient_shouldConfigureCorrectly_withMinimalParameters() {
      // given
      String endpoint = "https://api.openai.com/v1";
      Map<String, String> headers = new HashMap<>();
      headers.put("Authorization", "Bearer sk-test-key");
      ConverseData converseData = new ConverseData("gpt-4", null, null, null);

      // when & then
      assertThatCode(() -> new OpenAiClient(endpoint, headers, converseData))
          .doesNotThrowAnyException();
    }

    @Test
    void openAiClient_shouldConfigureCorrectly_withAllParameters() {
      // given
      String endpoint = "https://api.openai.com/v1";
      Map<String, String> headers = new HashMap<>();
      headers.put("Authorization", "Bearer sk-test-key");
      ConverseData converseData = new ConverseData("gpt-4", 1000, 0.7f, 0.9f);

      // when & then
      assertThatCode(() -> new OpenAiClient(endpoint, headers, converseData))
          .doesNotThrowAnyException();
    }

    @Test
    void azureOpenAiClient_shouldConfigureCorrectly_withMinimalParameters() {
      // given
      String endpoint = "https://my-resource.openai.azure.com";
      String apiKey = "test-api-key";
      ConverseData converseData = new ConverseData("gpt-4-deployment", null, null, null);

      // when & then
      assertThatCode(() -> new AzureOpenAiClient(endpoint, apiKey, converseData))
          .doesNotThrowAnyException();
    }

    @Test
    void azureOpenAiClient_shouldConfigureCorrectly_withAllParameters() {
      // given
      String endpoint = "https://my-resource.openai.azure.com";
      String apiKey = "test-api-key";
      ConverseData converseData = new ConverseData("gpt-4-deployment", 1000, 0.7f, 0.9f);

      // when & then
      assertThatCode(() -> new AzureOpenAiClient(endpoint, apiKey, converseData))
          .doesNotThrowAnyException();
    }

    @Test
    void azureAiFoundryClient_shouldConfigureCorrectly_withMinimalParameters() {
      // given
      String endpoint = "https://idp-ai-provider.services.ai.azure.com/models";
      String apiKey = "test-api-key";
      ConverseData converseData = new ConverseData("gpt-4", null, null, null);

      // when & then
      assertThatCode(() -> new AzureAiFoundryClient(endpoint, apiKey, converseData))
          .doesNotThrowAnyException();
    }

    @Test
    void azureAiFoundryClient_shouldConfigureCorrectly_withAllParameters() {
      // given
      String endpoint = "https://idp-ai-provider.services.ai.azure.com/models";
      String apiKey = "test-api-key";
      ConverseData converseData = new ConverseData("gpt-4", 1000, 0.7f, 0.9f);

      // when & then
      assertThatCode(() -> new AzureAiFoundryClient(endpoint, apiKey, converseData))
          .doesNotThrowAnyException();
    }

    @Test
    void azureAiFoundryClient_shouldHandleEndpointWithTrailingSlash() {
      // given
      String endpoint = "https://idp-ai-provider.services.ai.azure.com/models/";
      String apiKey = "test-api-key";
      ConverseData converseData = new ConverseData("gpt-4", null, null, null);

      // when & then
      assertThatCode(() -> new AzureAiFoundryClient(endpoint, apiKey, converseData))
          .doesNotThrowAnyException();
    }

    @Test
    void bedrockAiClient_shouldConfigureCorrectly_withMinimalParameters() {
      // given
      var credentialsProvider =
          StaticCredentialsProvider.create(
              AwsBasicCredentials.create("test-access-key", "test-secret-key"));
      String region = "us-east-1";
      ConverseData converseData =
          new ConverseData("anthropic.claude-3-5-sonnet-20240620-v1:0", null, null, null);

      // when & then
      assertThatCode(() -> new BedrockAiClient(credentialsProvider, region, converseData))
          .doesNotThrowAnyException();
    }

    @Test
    void bedrockAiClient_shouldConfigureCorrectly_withAllParameters() {
      // given
      var credentialsProvider =
          StaticCredentialsProvider.create(
              AwsBasicCredentials.create("test-access-key", "test-secret-key"));
      String region = "us-east-1";
      ConverseData converseData =
          new ConverseData("anthropic.claude-3-5-sonnet-20240620-v1:0", 1000, 0.7f, 0.9f);

      // when & then
      assertThatCode(() -> new BedrockAiClient(credentialsProvider, region, converseData))
          .doesNotThrowAnyException();
    }

    @Test
    void bedrockAiClient_shouldConfigureCorrectly_withCrossRegionInference() {
      // given
      var credentialsProvider =
          StaticCredentialsProvider.create(
              AwsBasicCredentials.create("test-access-key", "test-secret-key"));
      String region = "us-west-2"; // Cross-region inference supported region
      ConverseData converseData =
          new ConverseData("us.anthropic.claude-3-5-sonnet-20240620-v1:0", null, null, null);

      // when & then
      assertThatCode(() -> new BedrockAiClient(credentialsProvider, region, converseData))
          .doesNotThrowAnyException();
    }
  }

  @Nested
  class ConverseDataParameterTests {

    @Test
    void converseData_shouldHandleNullOptionalParameters() {
      // given
      ConverseData converseData = new ConverseData("model-id", null, null, null);

      // when & then
      assertThat(converseData.modelId()).isEqualTo("model-id");
      assertThat(converseData.maxTokens()).isNull();
      assertThat(converseData.temperature()).isNull();
      assertThat(converseData.topP()).isNull();
    }

    @Test
    void converseData_shouldHandleAllParameters() {
      // given
      ConverseData converseData = new ConverseData("model-id", 2000, 0.8f, 0.95f);

      // when & then
      assertThat(converseData.modelId()).isEqualTo("model-id");
      assertThat(converseData.maxTokens()).isEqualTo(2000);
      assertThat(converseData.temperature()).isEqualTo(0.8f);
      assertThat(converseData.topP()).isEqualTo(0.95f);
    }

    @Test
    void converseData_shouldHandlePartialParameters() {
      // given
      ConverseData converseData = new ConverseData("model-id", null, 0.7f, null);

      // when & then
      assertThat(converseData.modelId()).isEqualTo("model-id");
      assertThat(converseData.maxTokens()).isNull();
      assertThat(converseData.temperature()).isEqualTo(0.7f);
      assertThat(converseData.topP()).isNull();
    }
  }

  // Helper methods

  private ChatResponse createChatResponse(String responseText) {
    AiMessage aiMessage = AiMessage.from(responseText);
    TokenUsage tokenUsage = new TokenUsage(100, 50);
    return ChatResponse.builder().aiMessage(aiMessage).tokenUsage(tokenUsage).build();
  }
}
