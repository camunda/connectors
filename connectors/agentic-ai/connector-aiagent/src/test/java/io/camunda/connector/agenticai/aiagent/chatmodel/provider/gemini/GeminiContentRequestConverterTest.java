/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.gemini;

import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.genai.types.Candidate;
import com.google.genai.types.Content;
import com.google.genai.types.FinishReason;
import com.google.genai.types.FunctionCall;
import com.google.genai.types.FunctionDeclaration;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.Part;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;
import io.camunda.connector.agenticai.aiagent.model.message.SystemMessage;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.request.ResponseFormatConfiguration.JsonResponseFormatConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.ResponseFormatConfiguration.TextResponseFormatConfiguration;
import io.camunda.connector.agenticai.aiagent.model.tool.DocumentParameter;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.request.AgentTaskResponseConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.GeminiChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.GeminiChatModelConfiguration.GeminiBackend.GeminiApiBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.GeminiChatModelConfiguration.GeminiBackend.GeminiApiBackend.GoogleGeminiApi;
import io.camunda.connector.agenticai.aiagent.request.v2.GeminiChatModelConfiguration.GeminiConnection;
import io.camunda.connector.agenticai.aiagent.request.v2.GeminiChatModelConfiguration.GeminiModel;
import io.camunda.connector.agenticai.aiagent.request.v2.GeminiChatModelConfiguration.GeminiModel.GeminiModelParameters;
import io.camunda.connector.agenticai.aiagent.request.v2.GeminiChatModelConfiguration.GeminiModel.GeminiThinking;
import io.camunda.connector.agenticai.aiagent.request.v2.GeminiChatModelConfiguration.GeminiModel.GeminiThinkingLevel;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentMetadata;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.document.jackson.DocumentReferenceModel.ExternalDocumentReferenceModel;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class GeminiContentRequestConverterTest {

  private final GeminiContentConverter contentConverter =
      new GeminiContentConverter(TestObjectMapperSupplier.INSTANCE);
  private final GeminiContentRequestConverter converter =
      new GeminiContentRequestConverter(contentConverter);

  private static GeminiChatModelConfiguration model(@Nullable GeminiModelParameters parameters) {
    return new GeminiChatModelConfiguration(
        new GeminiConnection(
            new GeminiApiBackend(new GoogleGeminiApi("gm-test", null)),
            new GeminiModel("gemini-3-pro-preview", parameters),
            null));
  }

  private static Document mockDocument(String contentType, byte[] bytes) {
    final var document = Mockito.mock(Document.class);
    final var metadata = Mockito.mock(DocumentMetadata.class);
    Mockito.when(document.metadata()).thenReturn(metadata);
    Mockito.when(metadata.getContentType()).thenReturn(contentType);
    Mockito.when(document.asByteArray()).thenReturn(bytes);
    // stubbed so a tool-result document (flattened to a JSON reference) can serialize this mock
    // via JacksonModuleDocumentSerializer, which dispatches on Document#reference()
    Mockito.when(document.reference())
        .thenReturn(new ExternalDocumentReferenceModel("https://example.com/document", "document"));
    return document;
  }

  // --- Model parameters -------------------------------------------------------------------------

  @Test
  void mapsModelParameters() {
    final var parameters = new GeminiModelParameters(1024, 0.5, 0.9, 40, null);
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var config = converter.toGenerateContentConfig(model(parameters), null, snapshot);

    assertThat(config.maxOutputTokens()).contains(1024);
    assertThat(config.temperature()).contains(0.5f);
    assertThat(config.topP()).contains(0.9f);
    assertThat(config.topK()).contains(40f);
  }

  @Test
  void omitsUnsetModelParameters() {
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var config = converter.toGenerateContentConfig(model(null), null, snapshot);

    assertThat(config.maxOutputTokens()).isEmpty();
    assertThat(config.temperature()).isEmpty();
    assertThat(config.topP()).isEmpty();
    assertThat(config.topK()).isEmpty();
    assertThat(config.thinkingConfig()).isEmpty();
  }

  // --- Thinking
  // -----------------------------------------------------------------------------------

  @Test
  void mapsThinkingBudgetOnly() {
    final var parameters =
        new GeminiModelParameters(null, null, null, null, new GeminiThinking(2048, null));
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var config = converter.toGenerateContentConfig(model(parameters), null, snapshot);

    assertThat(config.thinkingConfig()).isPresent();
    assertThat(config.thinkingConfig().orElseThrow().thinkingBudget()).contains(2048);
    assertThat(config.thinkingConfig().orElseThrow().thinkingLevel()).isEmpty();
    // without includeThoughts, thinking would be billed but never returned
    assertThat(config.thinkingConfig().orElseThrow().includeThoughts()).contains(true);
  }

  @Test
  void mapsThinkingLevelOnly() {
    final var parameters =
        new GeminiModelParameters(
            null, null, null, null, new GeminiThinking(null, GeminiThinkingLevel.HIGH));
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var config = converter.toGenerateContentConfig(model(parameters), null, snapshot);

    assertThat(config.thinkingConfig()).isPresent();
    assertThat(config.thinkingConfig().orElseThrow().thinkingBudget()).isEmpty();
    assertThat(config.thinkingConfig().orElseThrow().thinkingLevel().orElseThrow().toString())
        .isEqualToIgnoringCase("high");
    assertThat(config.thinkingConfig().orElseThrow().includeThoughts()).contains(true);
  }

  @Test
  void mapsThinkingLevelMinimal() {
    final var parameters =
        new GeminiModelParameters(
            null, null, null, null, new GeminiThinking(null, GeminiThinkingLevel.MINIMAL));
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var config = converter.toGenerateContentConfig(model(parameters), null, snapshot);

    assertThat(config.thinkingConfig().orElseThrow().thinkingLevel().orElseThrow().toString())
        .isEqualToIgnoringCase("minimal");
  }

  @Test
  void modelDefaultLevelWithNoBudgetEmitsNoThinkingConfig() {
    final var parameters =
        new GeminiModelParameters(null, null, null, null, new GeminiThinking(null, null));
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var config = converter.toGenerateContentConfig(model(parameters), null, snapshot);

    assertThat(config.thinkingConfig()).isEmpty();
  }

  @Test
  void bothThinkingBudgetAndLevelSetThrows() {
    // Defensive check: the config record's own @AssertFalse should already prevent this, but the
    // converter guards it too rather than silently picking one.
    final var parameters =
        new GeminiModelParameters(
            null, null, null, null, new GeminiThinking(2048, GeminiThinkingLevel.HIGH));
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    assertThatThrownBy(() -> converter.toGenerateContentConfig(model(parameters), null, snapshot))
        .isInstanceOf(ConnectorException.class);
  }

  @Test
  void budgetWithModelDefaultLevelDoesNotThrow() {
    final var parameters =
        new GeminiModelParameters(
            null, null, null, null, new GeminiThinking(2048, GeminiThinkingLevel.MODEL_DEFAULT));
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var config = converter.toGenerateContentConfig(model(parameters), null, snapshot);

    assertThat(config.thinkingConfig().orElseThrow().thinkingBudget()).contains(2048);
  }

  @Test
  void noThinkingConfiguredEmitsNoThinkingConfig() {
    final var parameters = new GeminiModelParameters(null, null, null, null, null);
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var config = converter.toGenerateContentConfig(model(parameters), null, snapshot);

    assertThat(config.thinkingConfig()).isEmpty();
  }

  // --- System prompt hoisting -----------------------------------------------------------------

  @Test
  void hoistsLeadingSystemMessageToSystemInstructionAndExcludesItFromContents() {
    final var snapshot =
        new ConversationSnapshot(
            List.of(
                SystemMessage.builder().content(List.of(TextContent.textContent("sys"))).build(),
                UserMessage.builder().content(List.of(TextContent.textContent("hi"))).build()),
            List.of());

    final var config = converter.toGenerateContentConfig(model(null), null, snapshot);
    final var contents = converter.toContents(snapshot);

    assertThat(config.systemInstruction()).isPresent();
    assertThat(config.systemInstruction().orElseThrow().text()).isEqualTo("sys");

    assertThat(contents).hasSize(1);
    assertThat(contents.get(0).role()).contains("user");
    assertThat(contents.get(0).text()).isEqualTo("hi");
  }

  @Test
  void noSystemMessageEmitsNoSystemInstruction() {
    final var snapshot =
        new ConversationSnapshot(
            List.of(UserMessage.builder().content(List.of(TextContent.textContent("hi"))).build()),
            List.of());

    final var config = converter.toGenerateContentConfig(model(null), null, snapshot);

    assertThat(config.systemInstruction()).isEmpty();
  }

  // --- Message-history mapping
  // --------------------------------------------------------------------

  @Test
  void replaysCompleteMultiTurnTranscriptInOrderWithOriginalThoughtSignatures() {
    final var reasoningSignature = "reasoning-sig".getBytes(StandardCharsets.UTF_8);
    final var answerSignature = "answer-sig".getBytes(StandardCharsets.UTF_8);
    final var functionCallSignature = "function-call-sig".getBytes(StandardCharsets.UTF_8);
    final var completedAnswerSignature = "completed-answer-sig".getBytes(StandardCharsets.UTF_8);
    final var assistantOnlySentinel = "aurora-kestrel";
    final var snapshot =
        new ConversationSnapshot(
            List.of(
                SystemMessage.builder()
                    .content(List.of(TextContent.textContent("Use tools when needed.")))
                    .build(),
                UserMessage.builder()
                    .content(List.of(TextContent.textContent("What is the weather in Berlin?")))
                    .build(),
                returnedAssistant(
                    Part.builder()
                        .thought(true)
                        .text("I should check the weather.")
                        .thoughtSignature(reasoningSignature)
                        .build(),
                    Part.builder()
                        .text("I will look that up.")
                        .thoughtSignature(answerSignature)
                        .build(),
                    Part.builder()
                        .functionCall(
                            FunctionCall.builder()
                                .id("call-1")
                                .name("getWeather")
                                .args(Map.of("city", "Berlin")))
                        .thoughtSignature(functionCallSignature)
                        .build()),
                ToolCallResultMessage.builder()
                    .results(
                        List.of(
                            ToolCallResultContent.builder()
                                .id("call-1")
                                .name("getWeather")
                                .content(List.of(TextContent.textContent("sunny")))
                                .build()))
                    .build(),
                returnedAssistant(
                    Part.builder()
                        .text("Observation label: " + assistantOnlySentinel + ".")
                        .thoughtSignature(completedAnswerSignature)
                        .build()),
                UserMessage.builder()
                    .content(List.of(TextContent.textContent("What did you just report?")))
                    .build()),
            List.of());

    final var config = converter.toGenerateContentConfig(model(null), null, snapshot);
    final var contents = converter.toContents(snapshot);

    assertThat(config.systemInstruction().orElseThrow().text()).isEqualTo("Use tools when needed.");
    assertThat(contents)
        .extracting(content -> content.role().orElseThrow())
        .containsExactly("user", "model", "user", "model", "user");
    assertThat(contents.get(0).text()).isEqualTo("What is the weather in Berlin?");

    final var firstModelParts = contents.get(1).parts().orElseThrow();
    assertThat(firstModelParts).hasSize(3);
    assertThat(firstModelParts.get(0).thought()).contains(true);
    assertThat(firstModelParts.get(0).text()).contains("I should check the weather.");
    assertThat(firstModelParts.get(0).thoughtSignature()).contains(reasoningSignature);
    assertThat(firstModelParts.get(1).text()).contains("I will look that up.");
    assertThat(firstModelParts.get(1).thoughtSignature()).contains(answerSignature);
    assertThat(firstModelParts.get(2).functionCall().orElseThrow().name()).contains("getWeather");
    assertThat(firstModelParts.get(2).thoughtSignature()).contains(functionCallSignature);

    final var functionResponse =
        contents.get(2).parts().orElseThrow().getFirst().functionResponse().orElseThrow();
    assertThat(functionResponse.id()).contains("call-1");
    assertThat(functionResponse.name()).contains("getWeather");
    assertThat(functionResponse.response()).contains(Map.of("output", "sunny"));

    final var completedAssistantPart = contents.get(3).parts().orElseThrow().getFirst();
    assertThat(completedAssistantPart.text())
        .contains("Observation label: " + assistantOnlySentinel + ".");
    assertThat(completedAssistantPart.thoughtSignature()).contains(completedAnswerSignature);
    assertThat(contents.get(4).text()).isEqualTo("What did you just report?");
    assertThat(List.of(contents.get(0), contents.get(1), contents.get(2), contents.get(4)))
        .allSatisfy(content -> assertThat(content.text()).doesNotContain(assistantOnlySentinel));
  }

  @Test
  void mapsUserMessageToUserRoleContent() {
    final var snapshot =
        new ConversationSnapshot(
            List.of(UserMessage.builder().content(List.of(TextContent.textContent("hi"))).build()),
            List.of());

    final var contents = converter.toContents(snapshot);

    assertThat(contents).hasSize(1);
    assertThat(contents.get(0).role()).contains("user");
    assertThat(contents.get(0).text()).isEqualTo("hi");
  }

  @Test
  void mapsAssistantMessageToModelRoleContentWithToolCallAsFunctionCallPart() {
    final var snapshot =
        new ConversationSnapshot(
            List.of(
                AssistantMessage.builder()
                    .content(List.of(TextContent.textContent("calling tool")))
                    .toolCalls(
                        List.of(
                            ToolCall.builder()
                                .id("call-1")
                                .name("getWeather")
                                .arguments(Map.of("city", "Berlin"))
                                .build()))
                    .build()),
            List.of());

    final var contents = converter.toContents(snapshot);

    assertThat(contents).hasSize(1);
    final var content = contents.get(0);
    assertThat(content.role()).contains("model");
    assertThat(content.parts().orElseThrow()).hasSize(2);
    assertThat(content.parts().orElseThrow().get(0).text()).contains("calling tool");

    final var functionCall = content.parts().orElseThrow().get(1).functionCall().orElseThrow();
    assertThat(functionCall.id()).contains("call-1");
    assertThat(functionCall.name()).contains("getWeather");
    assertThat(functionCall.args().orElseThrow()).isEqualTo(Map.of("city", "Berlin"));
  }

  @Test
  void restoresThoughtSignatureOnReplayedFunctionCallPartWhenPresentOnToolCallMetadata() {
    final var signatureBytes = "sig-bytes".getBytes(StandardCharsets.UTF_8);
    final var metadata =
        Map.<String, Object>of(
            GeminiChatModelConfiguration.GOOGLE_GEMINI_ID,
            Map.of(
                GeminiContentConverter.THOUGHT_SIGNATURE_METADATA_KEY,
                Base64.getEncoder().encodeToString(signatureBytes)));
    final var snapshot =
        new ConversationSnapshot(
            List.of(
                AssistantMessage.builder()
                    .toolCalls(
                        List.of(
                            ToolCall.builder()
                                .id("call-1")
                                .name("getWeather")
                                .arguments(Map.of("city", "Berlin"))
                                .metadata(metadata)
                                .build()))
                    .build()),
            List.of());

    final var contents = converter.toContents(snapshot);

    final var functionCallPart = contents.get(0).parts().orElseThrow().get(0);
    assertThat(functionCallPart.functionCall()).isPresent();
    assertThat(functionCallPart.thoughtSignature().orElseThrow()).isEqualTo(signatureBytes);
  }

  @Test
  void omitsThoughtSignatureOnReplayedFunctionCallPartWhenAbsentFromToolCallMetadata() {
    final var snapshot =
        new ConversationSnapshot(
            List.of(
                AssistantMessage.builder()
                    .toolCalls(
                        List.of(
                            ToolCall.builder()
                                .id("call-1")
                                .name("getWeather")
                                .arguments(Map.of("city", "Berlin"))
                                .build()))
                    .build()),
            List.of());

    final var contents = converter.toContents(snapshot);

    final var functionCallPart = contents.get(0).parts().orElseThrow().get(0);
    assertThat(functionCallPart.functionCall()).isPresent();
    assertThat(functionCallPart.thoughtSignature()).isEmpty();
  }

  @Test
  void restoresThoughtSignatureFromLegacyVertexAiNamespace() {
    final var signatureBytes = "legacy-sig".getBytes(StandardCharsets.UTF_8);
    final var metadata =
        Map.<String, Object>of(
            "google-vertex-ai",
            Map.of(
                GeminiContentConverter.THOUGHT_SIGNATURE_METADATA_KEY,
                Base64.getEncoder().encodeToString(signatureBytes)));

    final var contents = converter.toContents(snapshotWithToolCallMetadata(metadata));

    assertThat(contents)
        .usingRecursiveComparison()
        .isEqualTo(List.of(modelContentWithFunctionCall(signatureBytes)));
  }

  @Test
  void prefersGoogleGeminiNamespaceOverLegacyVertexAiNamespace() {
    final var geminiSignatureBytes = "gemini-sig".getBytes(StandardCharsets.UTF_8);
    final var legacySignatureBytes = "legacy-sig".getBytes(StandardCharsets.UTF_8);
    final var metadata =
        Map.<String, Object>of(
            GeminiChatModelConfiguration.GOOGLE_GEMINI_ID,
            Map.of(
                GeminiContentConverter.THOUGHT_SIGNATURE_METADATA_KEY,
                Base64.getEncoder().encodeToString(geminiSignatureBytes)),
            "google-vertex-ai",
            Map.of(
                GeminiContentConverter.THOUGHT_SIGNATURE_METADATA_KEY,
                Base64.getEncoder().encodeToString(legacySignatureBytes)));

    final var contents = converter.toContents(snapshotWithToolCallMetadata(metadata));

    assertThat(contents)
        .usingRecursiveComparison()
        .isEqualTo(List.of(modelContentWithFunctionCall(geminiSignatureBytes)));
  }

  @Test
  void omitsThoughtSignatureWhenOnlyAnUnrelatedNamespaceIsPresentOnToolCallMetadata() {
    final var metadata =
        Map.<String, Object>of(
            "some-other-provider",
            Map.of(
                GeminiContentConverter.THOUGHT_SIGNATURE_METADATA_KEY,
                Base64.getEncoder().encodeToString("other-sig".getBytes(StandardCharsets.UTF_8))));

    final var contents = converter.toContents(snapshotWithToolCallMetadata(metadata));

    assertThat(contents).containsExactly(modelContentWithFunctionCall(null));
  }

  private static ConversationSnapshot snapshotWithToolCallMetadata(Map<String, Object> metadata) {
    return new ConversationSnapshot(
        List.of(
            AssistantMessage.builder()
                .toolCalls(
                    List.of(
                        ToolCall.builder()
                            .id("call-1")
                            .name("getWeather")
                            .arguments(Map.of("city", "Berlin"))
                            .metadata(metadata)
                            .build()))
                .build()),
        List.of());
  }

  private static Content modelContentWithFunctionCall(byte @Nullable [] thoughtSignature) {
    final var functionCallPart =
        Part.builder()
            .functionCall(
                FunctionCall.builder()
                    .id("call-1")
                    .name("getWeather")
                    .args(Map.of("city", "Berlin"))
                    .build())
            .build();
    return Content.builder()
        .role("model")
        .parts(
            List.of(
                thoughtSignature == null
                    ? functionCallPart
                    : functionCallPart.toBuilder().thoughtSignature(thoughtSignature).build()))
        .build();
  }

  @Test
  void mapsToolCallResultMessageToUserRoleContentWithFunctionResponsePart() {
    final var snapshot =
        new ConversationSnapshot(
            List.of(
                ToolCallResultMessage.builder()
                    .results(
                        List.of(
                            ToolCallResultContent.builder()
                                .id("call-1")
                                .name("getWeather")
                                .content(List.of(TextContent.textContent("sunny")))
                                .build()))
                    .build()),
            List.of());

    final var contents = converter.toContents(snapshot);

    assertThat(contents).hasSize(1);
    final var content = contents.get(0);
    assertThat(content.role()).contains("user");
    assertThat(content.parts().orElseThrow()).hasSize(1);

    final var functionResponse =
        content.parts().orElseThrow().get(0).functionResponse().orElseThrow();
    assertThat(functionResponse.id()).contains("call-1");
    assertThat(functionResponse.name()).contains("getWeather");
    assertThat(functionResponse.response().orElseThrow()).isEqualTo(Map.of("output", "sunny"));
  }

  @Test
  void mergesMultiPartToolResultIntoASingleFunctionResponsePart() {
    final var snapshot =
        new ConversationSnapshot(
            List.of(
                ToolCallResultMessage.builder()
                    .results(
                        List.of(
                            ToolCallResultContent.builder()
                                .id("call-1")
                                .name("multiPart")
                                .content(
                                    List.of(
                                        TextContent.textContent("a"), TextContent.textContent("b")))
                                .build()))
                    .build()),
            List.of());

    final var contents = converter.toContents(snapshot);

    assertThat(contents).hasSize(1);
    final var parts = contents.get(0).parts().orElseThrow();
    assertThat(parts).hasSize(1);

    final var functionResponse = parts.get(0).functionResponse().orElseThrow();
    assertThat(functionResponse.id()).contains("call-1");
    assertThat(functionResponse.name()).contains("multiPart");
    assertThat(functionResponse.response().orElseThrow())
        .isEqualTo(Map.of("output", List.of("a", "b")));
  }

  @Test
  void toolResultWithTextAndDocumentContentMergesIntoSingleFunctionResponse() {
    final var doc = mockDocument("image/png", "ABC".getBytes(StandardCharsets.UTF_8));
    final var snapshot =
        new ConversationSnapshot(
            List.of(
                ToolCallResultMessage.builder()
                    .results(
                        List.of(
                            ToolCallResultContent.builder()
                                .id("call-1")
                                .name("withImage")
                                .content(
                                    List.of(
                                        TextContent.textContent("described"),
                                        new DocumentContent(doc, null)))
                                .build()))
                    .build()),
            List.of());

    final var contents = converter.toContents(snapshot);

    final var parts = contents.get(0).parts().orElseThrow();
    assertThat(parts).hasSize(1);

    // the document is flattened to a JSON reference rather than embedded natively (see
    // GeminiContentConverter#toFunctionResponseParts), but still wrapped in a functionResponse
    // like the text content, so both merge into one functionResponse instead of leaving the
    // document as an uncorrelated sibling part.
    final var functionResponse = parts.get(0).functionResponse().orElseThrow();
    assertThat(functionResponse.id()).contains("call-1");
    assertThat(functionResponse.response().orElseThrow().get("output"))
        .isEqualTo(
            List.of(
                "described",
                "{\"url\":\"https://example.com/document\",\"name\":\"document\","
                    + "\"camunda.document.type\":\"external\"}"));
  }

  @Test
  void toolResultWithOnlyDocumentContentStillClosesOutTheFunctionCall() {
    final var doc = mockDocument("image/png", "ABC".getBytes(StandardCharsets.UTF_8));
    final var snapshot =
        new ConversationSnapshot(
            List.of(
                ToolCallResultMessage.builder()
                    .results(
                        List.of(
                            ToolCallResultContent.builder()
                                .id("call-1")
                                .name("readDocument")
                                .content(List.of(new DocumentContent(doc, null)))
                                .build()))
                    .build()),
            List.of());

    final var contents = converter.toContents(snapshot);

    final var parts = contents.get(0).parts().orElseThrow();
    assertThat(parts).hasSize(1);

    // a document-only result must still produce a functionResponse carrying name/id - a bare
    // text Part here would never correlate with the preceding functionCall
    final var functionResponse = parts.get(0).functionResponse().orElseThrow();
    assertThat(functionResponse.id()).contains("call-1");
    assertThat(functionResponse.name()).contains("readDocument");
    assertThat(functionResponse.response().orElseThrow().get("output"))
        .isEqualTo(
            "{\"url\":\"https://example.com/document\",\"name\":\"document\","
                + "\"camunda.document.type\":\"external\"}");
  }

  @Test
  void toolResultWithEmptyContentStillClosesOutTheFunctionCall() {
    final var snapshot =
        new ConversationSnapshot(
            List.of(
                ToolCallResultMessage.builder()
                    .results(
                        List.of(
                            ToolCallResultContent.builder()
                                .id("call-1")
                                .name("noOpTool")
                                .content(List.of())
                                .build()))
                    .build()),
            List.of());

    final var contents = converter.toContents(snapshot);

    final var parts = contents.get(0).parts().orElseThrow();
    assertThat(parts).hasSize(1);

    // a null/blank tool result normalizes to an empty content list (ToolCallResultContent
    // #contentFromObject); without a fallback, that produces no parts at all here, leaving the
    // preceding functionCall without a correlated response
    final var functionResponse = parts.get(0).functionResponse().orElseThrow();
    assertThat(functionResponse.id()).contains("call-1");
    assertThat(functionResponse.name()).contains("noOpTool");
    assertThat(functionResponse.response().orElseThrow().get("output"))
        .isEqualTo(ToolCallResult.CONTENT_NO_RESULT);
  }

  @Test
  void emptySnapshotReturnsEmptyContentsListNotNull() {
    final var contents = converter.toContents(new ConversationSnapshot(List.of(), List.of()));

    assertThat(contents).isNotNull();
    assertThat(contents).isEmpty();
  }

  @Test
  void assistantMessageWithNoContentAndNoToolCallsEmitsNoContent() {
    final var snapshot =
        new ConversationSnapshot(List.of(AssistantMessage.builder().build()), List.of());

    final var contents = converter.toContents(snapshot);

    assertThat(contents).isEmpty();
  }

  // --- Tools ----------------------------------------------------------------------------------

  @Test
  void mapsToolDefinitionsToASingleToolWithFunctionDeclarations() {
    final Map<String, Object> schema =
        Map.of(
            "type",
            "object",
            "properties",
            Map.of("quantity", Map.of("type", "integer")),
            "required",
            List.of("quantity"));
    final var snapshot =
        new ConversationSnapshot(
            List.of(),
            List.of(
                ToolDefinition.builder()
                    .name("SuperfluxProduct")
                    .description("desc")
                    .inputSchema(schema)
                    .build()));

    final var config = converter.toGenerateContentConfig(model(null), null, snapshot);

    assertThat(config.tools()).isPresent();
    assertThat(config.tools().orElseThrow()).hasSize(1);

    final var declarations =
        config.tools().orElseThrow().get(0).functionDeclarations().orElseThrow();
    assertThat(declarations).hasSize(1);
    assertThat(declarations.get(0).name()).contains("SuperfluxProduct");
    assertThat(declarations.get(0).description()).contains("desc");
    assertThat(declarations.get(0).parametersJsonSchema()).contains(schema);
  }

  @Test
  void passesTheSchemaOfDocumentParametersToGeminiUnchanged() {
    final var properties = new LinkedHashMap<String, Object>();
    properties.put("file", DocumentParameter.documentSchema("The file"));
    properties.put(
        "files", Map.of("type", "array", "items", DocumentParameter.documentSchema("The files")));
    properties.put(
        "message",
        Map.of(
            "type",
            "object",
            "properties",
            Map.of(
                "file",
                DocumentParameter.documentSchema(null),
                "caption",
                Map.of("type", "string"))));
    final Map<String, Object> schema =
        Map.of(
            "type",
            "object",
            "properties",
            properties,
            "required",
            List.of("file", "files", "message"));
    final var snapshot =
        new ConversationSnapshot(
            List.of(), List.of(ToolDefinition.builder().name("send").inputSchema(schema).build()));

    final var config = converter.toGenerateContentConfig(model(null), null, snapshot);

    final var declaration =
        config.tools().orElseThrow().get(0).functionDeclarations().orElseThrow().get(0);
    assertThat(declaration)
        .isEqualTo(FunctionDeclaration.builder().name("send").parametersJsonSchema(schema).build());
  }

  @Test
  void noToolDefinitionsEmitsNoTools() {
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var config = converter.toGenerateContentConfig(model(null), null, snapshot);

    assertThat(config.tools()).isEmpty();
  }

  // --- Structured output -----------------------------------------------------------------------

  @Test
  void configuresStructuredOutputFromJsonSchema() {
    final Map<String, Object> schema =
        Map.of("type", "object", "properties", Map.of("answer", Map.of("type", "string")));
    final var response =
        new AgentTaskResponseConfiguration(
            new JsonResponseFormatConfiguration(schema, "Answer"), null);
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var config = converter.toGenerateContentConfig(model(null), response, snapshot);

    assertThat(config.responseMimeType()).contains("application/json");
    assertThat(config.responseSchema()).isEmpty();
    assertThat(config.responseJsonSchema()).contains(schema);

    // Prove the raw schema actually survives SDK serialization, not just the in-memory getter.
    final String json = config.toJson();
    assertThat(json).contains("\"answer\"");
    assertThat(json).contains("\"responseMimeType\":\"application/json\"");
  }

  @Test
  void configuresJsonResponseFormatWithoutSchema() {
    final var response =
        new AgentTaskResponseConfiguration(
            new JsonResponseFormatConfiguration(null, castToNonNull(null)), null);
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var config = converter.toGenerateContentConfig(model(null), response, snapshot);

    assertThat(config.responseMimeType()).contains("application/json");
    assertThat(config.responseJsonSchema()).isEmpty();
  }

  @Test
  void treatsEmptyJsonSchemaAsNoSchema() {
    final var response =
        new AgentTaskResponseConfiguration(
            new JsonResponseFormatConfiguration(Map.of(), castToNonNull(null)), null);
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var config = converter.toGenerateContentConfig(model(null), response, snapshot);

    assertThat(config.responseMimeType()).contains("application/json");
    assertThat(config.responseJsonSchema()).isEmpty();
  }

  @Test
  void textResponseFormatHasNoRequestSideEffect() {
    final var response =
        new AgentTaskResponseConfiguration(new TextResponseFormatConfiguration(true), null);
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var config = converter.toGenerateContentConfig(model(null), response, snapshot);

    assertThat(config.responseMimeType()).isEmpty();
    assertThat(config.responseJsonSchema()).isEmpty();
  }

  @Test
  void nullResponseConfigurationHasNoRequestSideEffect() {
    final var snapshot = new ConversationSnapshot(List.of(), List.of());

    final var config = converter.toGenerateContentConfig(model(null), null, snapshot);

    assertThat(config.responseMimeType()).isEmpty();
    assertThat(config.responseJsonSchema()).isEmpty();
  }

  private static AssistantMessage returnedAssistant(Part... parts) {
    final var response =
        GenerateContentResponse.builder()
            .candidates(
                List.of(
                    Candidate.builder()
                        .finishReason(FinishReason.Known.STOP)
                        .content(Content.builder().role("model").parts(List.of(parts)).build())
                        .build()))
            .build();
    return new GeminiContentResponseConverter()
        .toResult(response, Duration.ZERO)
        .assistantMessage();
  }
}
