/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TEST_CHAT_MODEL;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TEST_SYSTEM_PROMPT;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.assistantMessage;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.userMessage;
import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static io.camunda.connector.agenticai.testutil.TestDocuments.createDocument;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.api.tool.DiscoveredGatewayTool;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolDefinitionUpdates;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolDiscoveryInitiationResult;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolHandler;
import io.camunda.connector.agenticai.aiagent.conversation.AgentConversation;
import io.camunda.connector.agenticai.aiagent.conversation.TurnReconstructor;
import io.camunda.connector.agenticai.aiagent.document.DocumentParameterResolver;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentMetrics;
import io.camunda.connector.agenticai.aiagent.model.AgentState;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.tool.GatewayToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistryImpl;
import io.camunda.connector.agenticai.aiagent.tool.ToolCallProcessVariable;
import io.camunda.connector.agenticai.testutil.TestAgentFeatures;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import io.camunda.connector.api.document.Document;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A gateway handler that defines its tools itself can declare document parameters in them. The
 * document parameters of a call are resolved on the raw tool call by the definition the model saw,
 * when the call is handed to the process and before the handler transforms it, so the handler
 * receives the resolved documents in the arguments it wraps.
 */
class GatewayToolDocumentParametersTest {

  private static final String UPLOAD_TOOL = "FILES_files___upload";
  private static final List<String> FEATURES = TestAgentFeatures.DOCUMENT_REFERENCES_ON;

  private final Document report = createDocument("report", "report.txt");
  private final AgentDocumentId reportId = AgentDocumentId.of(report);
  private final AgentDocuments documents =
      AgentDocuments.empty()
          .register(
              List.of(AgentDocument.of(report, AgentDocumentOrigin.toolCall("search", "call-1"))));

  private FilesGatewayToolHandler filesHandler;
  private GatewayToolHandlerRegistryImpl gatewayToolHandlers;
  private AgentResponseHandler responseHandler;
  private AgentContext discoveredContext;

  @BeforeEach
  void setUp() {
    filesHandler = new FilesGatewayToolHandler();
    gatewayToolHandlers = new GatewayToolHandlerRegistryImpl(List.of(filesHandler));
    responseHandler =
        new AgentResponseHandlerImpl(
            new ObjectMapper(),
            gatewayToolHandlers,
            new DocumentParameterResolver(TestObjectMapperSupplier.INSTANCE));

    final var discoveryResult =
        ToolCallResult.builder().id("discovery-1").name(FilesGatewayToolHandler.DISCOVERY).build();
    discoveredContext =
        gatewayToolHandlers
            .handleToolDiscoveryResults(
                AgentContext.empty().withFeatures(FEATURES), List.of(discoveryResult))
            .agentContext();
  }

  @Test
  void theHandlerReceivesTheResolvedDocumentOfAKnownHandle() {
    final var call =
        new ToolCall(
            "call-2",
            UPLOAD_TOOL,
            Map.of(
                "document",
                Map.of("type", "camunda.agenticai.documentHandle", "id", reportId.value()),
                "folder",
                "/inbox"));

    final var response = respond(conversation(call));

    final var reference = TestDocuments.referenceJson(documents.find(reportId).orElseThrow());
    final var resolvedArguments = Map.of("document", reference, "folder", "/inbox");

    assertThat(filesHandler.receivedCalls)
        .containsExactly(new ToolCall("call-2", UPLOAD_TOOL, resolvedArguments));

    // the handler wraps the resolved arguments into the call for the gateway element
    assertThat(response.toolCalls())
        .containsExactly(
            new ToolCallProcessVariable(
                "call-2", "files", Map.of("tool", UPLOAD_TOOL, "arguments", resolvedArguments)));
  }

  /** The response for the calls of the last message that the agent leaves to the process. */
  private AgentResponse respond(AgentConversation conversation) {
    return responseHandler.createResponse(conversation);
  }

  private AgentConversation conversation(ToolCall... calls) {
    final var config =
        new AgentConfiguration(
                TEST_CHAT_MODEL, TEST_SYSTEM_PROMPT, castToNonNull(null), null, null, null, null)
            .withToolDefinitions(discoveredContext.toolDefinitions());
    final var context =
        AgentContext.builder()
            .state(AgentState.READY)
            .features(FEATURES)
            .toolDefinitions(discoveredContext.toolDefinitions())
            .documents(documents)
            .build();
    return AgentConversation.rehydrate(
            config,
            context,
            TurnReconstructor.reconstruct(List.of()),
            null,
            List.of(userMessage("hi")))
        .ingest(assistantMessage("calling", List.of(calls)), AgentMetrics.empty());
  }

  /**
   * A gateway handler that defines its tools inline: discovery answers with an upload tool that has
   * a document parameter. It wraps the call of a tool into a call of the gateway element and
   * records the calls it is given.
   */
  private static final class FilesGatewayToolHandler implements GatewayToolHandler {

    static final String DISCOVERY = "FILES_discovery";

    final List<ToolCall> receivedCalls = new ArrayList<>();

    @Override
    public String type() {
      return "files";
    }

    @Override
    public boolean isGatewayManaged(String toolName) {
      return toolName.startsWith("FILES_");
    }

    @Override
    public String resolveElementId(String toolName) {
      return "files";
    }

    @Override
    public GatewayToolDiscoveryInitiationResult initiateToolDiscovery(
        AgentContext agentContext, List<GatewayToolDefinition> gatewayToolDefinitions) {
      return new GatewayToolDiscoveryInitiationResult(agentContext, List.of());
    }

    @Override
    public GatewayToolDefinitionUpdates resolveUpdatedGatewayToolDefinitions(
        AgentContext agentContext, List<GatewayToolDefinition> gatewayToolDefinitions) {
      return GatewayToolDefinitionUpdates.empty();
    }

    @Override
    public boolean allToolDiscoveryResultsPresent(
        AgentContext agentContext, List<ToolCallResult> toolCallResults) {
      return true;
    }

    @Override
    public boolean handlesToolDiscoveryResult(ToolCallResult toolCallResult) {
      return DISCOVERY.equals(toolCallResult.name());
    }

    @Override
    public List<DiscoveredGatewayTool> handleToolDiscoveryResults(
        AgentContext agentContext, List<ToolCallResult> toolCallResults) {
      final var upload = new LinkedHashMap<String, Object>();
      upload.put("type", "object");
      upload.put(
          "properties",
          Map.of(
              "document",
              AgentDocumentHandle.schema("The file to upload."),
              "folder",
              Map.of("type", "string")));
      return List.of(
          new DiscoveredGatewayTool(
              "files",
              ToolDefinition.builder()
                  .name(UPLOAD_TOOL)
                  .description("Uploads a file")
                  .inputSchema(upload)
                  .build()));
    }

    @Override
    public List<ToolCall> transformToolCalls(AgentContext agentContext, List<ToolCall> toolCalls) {
      return toolCalls.stream()
          .map(toolCall -> {
            final var ownedByThisGateway =
                agentContext
                    .toolDefinition(toolCall.name())
                    .flatMap(ToolDefinition::gateway)
                    .filter(gateway -> type().equals(gateway.type()))
                    .isPresent();
            if (!ownedByThisGateway) {
              return toolCall;
            }
            receivedCalls.add(toolCall);
            return new ToolCall(
                toolCall.id(),
                "files",
                Map.of("tool", toolCall.name(), "arguments", toolCall.arguments()));
          })
          .toList();
    }

    @Override
    public List<ToolCallResult> transformToolCallResults(
        AgentContext agentContext, List<ToolCallResult> toolCallResults) {
      return toolCallResults;
    }
  }
}
