/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.testutil;

import com.fasterxml.jackson.core.type.TypeReference;
import io.camunda.connector.agenticai.aiagent.agent.DocumentHandlingResolver;
import io.camunda.connector.agenticai.aiagent.agent.ToolCallResultDocumentExtractor;
import io.camunda.connector.agenticai.aiagent.document.DocumentExpander;
import io.camunda.connector.agenticai.aiagent.document.DocumentMarkerCodec;
import io.camunda.connector.agenticai.aiagent.document.DocumentRestorer;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentMarker;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.MessageId;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.AgentDocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistry;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistryImpl;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.document.jackson.DocumentReferenceModel.CamundaDocumentReferenceModel;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class TestDocuments {

  /** The id of the message that a document of a test entered the conversation with. */
  public static final MessageId MESSAGE_ID = MessageId.of("0190a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a2b");

  private TestDocuments() {}

  /** The document factory of the in-memory store, the document factory of a job in a test. */
  public static DocumentFactory documentFactory() {
    return new DocumentFactoryImpl(InMemoryDocumentStore.INSTANCE);
  }

  /** Restores the documents of the in-memory store. */
  public static DocumentRestorer documentRestorer() {
    return new DocumentRestorer(documentFactory());
  }

  /**
   * The metadata of the user message that holds the documents of tool calls: the timestamp of the
   * message and the marker for the documents.
   */
  public static Map<String, Object> toolCallDocumentsMetadata(UserMessage message) {
    return Map.of(
        "timestamp",
        message.metadata().get("timestamp"),
        UserMessage.METADATA_TOOL_CALL_DOCUMENTS,
        true);
  }

  public static DocumentMarkerCodec documentMarkerCodec() {
    return new DocumentMarkerCodec(TestObjectMapperSupplier.INSTANCE);
  }

  /**
   * The document handlings of the auto-configuration, with the gateway tool handlers that extract
   * the documents of an agent instance that does not track its documents.
   */
  public static DocumentHandlingResolver documentHandlingResolver(
      GatewayToolHandlerRegistry gatewayToolHandlers) {
    return new DocumentHandlingResolver(
        documentMarkerCodec(),
        new ToolCallResultDocumentExtractor(gatewayToolHandlers),
        documentExpander());
  }

  /** The document handlings of the auto-configuration, without gateway tool handlers. */
  public static DocumentHandlingResolver documentHandlingResolver() {
    return documentHandlingResolver(new GatewayToolHandlerRegistryImpl(List.of()));
  }

  public static DocumentExpander documentExpander() {
    return new DocumentExpander(documentMarkerCodec());
  }

  /** The handle text the model reads for the document with the given id of the known documents. */
  public static String handleText(AgentDocuments documents, AgentDocumentId id) {
    return documentMarkerCodec().text(AgentDocumentHandle.of(documents, id));
  }

  /** The handle text the model reads for the live document. */
  public static String handleText(Document document) {
    return documentMarkerCodec().text(AgentDocumentHandle.of(document));
  }

  /** The id-only handle text the model reads for a document the agent does not know. */
  public static String unknownHandleText(AgentDocumentId id) {
    return documentMarkerCodec().text(AgentDocumentHandle.of(id));
  }

  /** The handle object that replaces the live document in the object of a tool result. */
  public static Map<String, Object> handleObject(Document document) {
    return TestObjectMapperSupplier.INSTANCE.convertValue(
        documentMarkerCodec().tree(AgentDocumentHandle.of(document)), new TypeReference<>() {});
  }

  /** A {@code text/plain} document with the given content and file name in the in-memory store. */
  public static Document createDocument(String content, String fileName) {
    return new DocumentFactoryImpl(InMemoryDocumentStore.INSTANCE)
        .create(
            DocumentCreationRequest.from(content.getBytes(StandardCharsets.UTF_8))
                .contentType("text/plain")
                .fileName(fileName)
                .build());
  }

  /** The Camunda document reference of a new {@code text/plain} document in the in-memory store. */
  public static CamundaDocumentReferenceModel reference(String content, String fileName) {
    return AgentDocument.of(
            createDocument(content, fileName), AgentDocumentOrigin.userMessage(MESSAGE_ID))
        .reference();
  }

  /** The document reference of an agent document in the JSON format it is persisted in. */
  public static Map<String, Object> referenceJson(AgentDocument document) {
    final var mapper = ConnectorsObjectMapperSupplier.getCopy();
    return mapper.convertValue(
        mapper.valueToTree(document).get("reference"), new TypeReference<>() {});
  }

  /**
   * Messages and the agent context they are stored with.
   *
   * @param messages the messages in their stored form
   * @param agentContext the agent context with the documents of the messages registered
   */
  public record Stored(List<Message> messages, AgentContext agentContext) {}

  /**
   * The messages in the stored form of an agent instance that tracks its documents, the way the
   * agent writes them when they arrive: every document of a document or object block becomes its
   * marker, an agent document block the marker of its id and delivery, and the documents are
   * registered in the agent context. The messages of an instance that does not track its documents
   * stay as they are.
   */
  public static Stored storedForm(List<Message> messages, AgentContext agentContext) {
    if (!agentContext.tracksDocuments()) {
      return new Stored(messages, agentContext);
    }
    final var documents = new ArrayList<AgentDocument>();
    final var stored =
        messages.stream()
            .map(message ->
                switch (message) {
                  case UserMessage userMessage ->
                      (Message)
                          userMessage.withContent(storedContent(userMessage.content(), documents));
                  case ToolCallResultMessage resultMessage ->
                      resultMessage.withResults(
                          resultMessage.results().stream()
                              .map(result ->
                                  result.withContent(storedContent(result.content(), documents)))
                              .toList());
                  default -> message;
                })
            .toList();
    return new Stored(
        stored, agentContext.withDocuments(agentContext.documents().register(documents)));
  }

  private static List<Content> storedContent(
      List<Content> contents, List<AgentDocument> documents) {
    final var origin = AgentDocumentOrigin.userMessage(MESSAGE_ID);
    final var codec = documentMarkerCodec();
    return contents.stream()
        .map(content ->
            switch (content) {
              case AgentDocumentContent block ->
                  (Content)
                      new ObjectContent(
                          new AgentDocumentMarker(block.id(), block.delivery()).toMap(),
                          block.metadata());
              case DocumentContent documentContent -> {
                final var marked =
                    codec.mark(documentContent.document(), origin, DocumentDelivery.REFERENCE);
                documents.addAll(marked.documents());
                yield new ObjectContent(marked.tree(), documentContent.metadata());
              }
              case ObjectContent objectContent
                  when AgentDocumentMarker.from(objectContent.content()).isPresent() ->
                  objectContent;
              case ObjectContent objectContent -> {
                final var marked =
                    codec.mark(objectContent.content(), origin, DocumentDelivery.REFERENCE);
                documents.addAll(marked.documents());
                yield new ObjectContent(marked.tree(), objectContent.metadata());
              }
              default -> content;
            })
        .toList();
  }
}
