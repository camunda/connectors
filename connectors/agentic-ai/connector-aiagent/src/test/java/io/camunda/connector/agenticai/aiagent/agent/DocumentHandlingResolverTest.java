/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolHandler;
import io.camunda.connector.agenticai.aiagent.document.DocumentReferenceXmlTag;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistry;
import io.camunda.connector.agenticai.testutil.TestAgentFeatures;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.document.jackson.DocumentReferenceModel.ExternalDocumentReferenceModel;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class DocumentHandlingResolverTest {

  private static final AgentContext TRACKED =
      AgentContext.empty().withFeatures(TestAgentFeatures.DOCUMENT_REFERENCES_ON);
  private static final AgentContext UNTRACKED = AgentContext.empty();

  private static final ToolDefinition LOOKUP_TOOL =
      ToolDefinition.builder()
          .name("lookup")
          .inputSchema(
              Map.of("type", "object", "properties", Map.of("id", Map.of("type", "string"))))
          .build();

  private static final ToolDefinition ATTACH_TOOL =
      ToolDefinition.builder()
          .name("attach")
          .inputSchema(
              Map.of(
                  "type",
                  "object",
                  "properties",
                  Map.of("attachments", AgentDocumentHandle.schema("The files"))))
          .build();

  private static final ToolDefinition UPLOAD_RUNTIME_TOOL =
      ToolDefinition.runtime(
          "acme_upload",
          null,
          Map.of(
              "type",
              "object",
              "properties",
              Map.of("doc", AgentDocumentHandle.schema("The file"))));

  @Test
  void resolvesTheDocumentHandlingOfAnAgentInstanceByItsDocumentsFeature() {
    final var documentHandlingResolver = TestDocuments.documentHandlingResolver();

    assertThat(documentHandlingResolver.resolve(TRACKED))
        .isInstanceOf(TrackedDocumentHandling.class);
    assertThat(documentHandlingResolver.resolve(UNTRACKED))
        .isInstanceOf(UntrackedDocumentHandling.class);
  }

  @Test
  void theHandlingOfAnUntrackedInstanceKeepsOnlyTheCamundaDocumentsOfAGatewayToolResult() {
    final var document = TestDocuments.createDocument("report", "report.txt");
    final var external = mock(Document.class);
    when(external.reference())
        .thenReturn(new ExternalDocumentReferenceModel("https://example.com/report.txt", "report"));
    final var result =
        ToolCallResult.builder()
            .id("call-1")
            .name("MCP_server")
            .content(Map.of("report", document, "link", external))
            .build();
    final var gatewayToolHandlers = mock(GatewayToolHandlerRegistry.class);
    when(gatewayToolHandlers.handlerForToolDefinition("MCP_server"))
        .thenReturn(Optional.of(mock(GatewayToolHandler.class)));

    final var arrived =
        TestDocuments.documentHandlingResolver(gatewayToolHandlers)
            .resolve(UNTRACKED)
            .processToolCallEntry(result);

    assertThat(arrived.documents().documentMessagePairs())
        .containsExactly(
            TextContent.textContent(
                DocumentReferenceXmlTag.from(document, "call-1", "MCP_server").toXml()),
            DocumentContent.documentContent(document));
    assertThat(arrived.documents().documents()).isEmpty();
  }

  @Test
  void theHandlingOfAnUntrackedInstanceHandsTheWindowToTheModelAsItIs() {
    final var window =
        new ConversationSnapshot(
            List.of(
                UserMessage.builder()
                    .content(
                        List.of(
                            DocumentContent.documentContent(
                                TestDocuments.createDocument("hello", "hello.txt"))))
                    .build()),
            List.of());

    assertThat(
            TestDocuments.documentHandlingResolver()
                .resolve(UNTRACKED)
                .forModel(window, UNTRACKED, TestDocuments.documentFactory()))
        .isSameAs(window);
  }

  @Test
  void theHandlingOfATrackedInstanceSupportsEveryOfferedTool() {
    final var handling = TestDocuments.documentHandlingResolver().resolve(TRACKED);

    assertThatCode(() ->
            handling.requireSupportedDocumentParameters(
                List.of(LOOKUP_TOOL, ATTACH_TOOL, UPLOAD_RUNTIME_TOOL)))
        .doesNotThrowAnyException();
  }

  @Test
  void theHandlingOfAnUntrackedInstanceSupportsOfferedToolsWithoutDocumentParameters() {
    final var handling = TestDocuments.documentHandlingResolver().resolve(UNTRACKED);

    assertThatCode(() -> handling.requireSupportedDocumentParameters(List.of(LOOKUP_TOOL)))
        .doesNotThrowAnyException();
  }

  @Test
  void theHandlingOfAnUntrackedInstanceRejectsTheFirstOfferedToolWithADocumentParameter() {
    final var handling = TestDocuments.documentHandlingResolver().resolve(UNTRACKED);

    assertThatThrownBy(() ->
            handling.requireSupportedDocumentParameters(
                List.of(LOOKUP_TOOL, UPLOAD_RUNTIME_TOOL, ATTACH_TOOL)))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e -> {
              assertThat(e.getErrorCode())
                  .isEqualTo(AgentErrorCodes.ERROR_CODE_DOCUMENT_PARAMETER_NOT_SUPPORTED);
              assertThat(e.getMessage())
                  .isEqualTo(
                      "Invalid tool 'acme_upload'. Parameter 'doc' takes a document, which requires an agent instance with document reference support.");
            });
  }

  @Test
  void theHandlingOfAnUntrackedInstanceNamesNoParameterWhenTheInputSchemaIsAnArrayOfDocuments() {
    final var handling = TestDocuments.documentHandlingResolver().resolve(UNTRACKED);
    final var arrayTool =
        ToolDefinition.builder()
            .name("files")
            .inputSchema(Map.of("type", "array", "items", AgentDocumentHandle.schema("A file")))
            .build();

    assertThatThrownBy(() -> handling.requireSupportedDocumentParameters(List.of(arrayTool)))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e ->
                assertThat(e.getMessage())
                    .isEqualTo(
                        "Invalid tool 'files'. The tool takes a document, which requires an agent instance with document reference support."));
  }
}
