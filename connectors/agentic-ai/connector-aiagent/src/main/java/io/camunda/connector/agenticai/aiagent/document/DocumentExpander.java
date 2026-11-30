/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.document;

import static io.camunda.connector.agenticai.aiagent.model.message.content.TextContent.textContent;

import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentMarker;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.MessageId;
import io.camunda.connector.agenticai.aiagent.model.message.MessageUtil;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.AgentDocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ProviderContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ReasoningContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.api.document.DocumentFactory;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Expands the stored conversation of an agent instance that tracks its documents into the form the
 * chat model providers see, so that no provider has document specific code. The document handling
 * of an instance that does not track its documents ({@code UntrackedDocumentHandling}) hands the
 * messages to the model as they are.
 *
 * <p>A document is stored as its {@link AgentDocumentMarker} (see {@link DocumentMarkerCodec}). A
 * marker that is the whole object of a content block becomes the handle text of its document; a
 * marker nested in an object becomes the handle object in place; a literal becomes the object it
 * wraps. Where the content of a document with the delivery {@link DocumentDelivery#CONTENT} goes is
 * a fixed rule of the expansion, never stored: for a marker in a tool call result, into a derived
 * message after the tool call result message ({@link #withDerivedMessages}); for a marker in any
 * other message, right after its handle. A document the agent does not know gets the id-only handle
 * and no content.
 *
 * <p>The expansion of a message depends only on the message and the agent documents, never on time,
 * call order or later messages, so it is stable across requests (prompt caching). Nothing that is
 * stored is changed.
 */
public class DocumentExpander {

  private static final Logger LOGGER = LoggerFactory.getLogger(DocumentExpander.class);

  /** The first block of the derived message with the content of the documents of tool results. */
  private static final String DERIVED_CONTENT_PREAMBLE =
      "Content of the documents from the tool results above (added by the system):";

  private final DocumentMarkerCodec documentMarkerCodec;

  public DocumentExpander(DocumentMarkerCodec documentMarkerCodec) {
    this.documentMarkerCodec = documentMarkerCodec;
  }

  /**
   * The snapshot the model is called with: the messages of {@code window} with their derived
   * messages ({@link #withDerivedMessages}), each expanded with the documents of {@code
   * agentContext}.
   *
   * @param documentFactory the document factory of the job, which restores the documents in the
   *     document store of the physical tenant of the job
   */
  public ConversationSnapshot expand(
      ConversationSnapshot window, AgentContext agentContext, DocumentFactory documentFactory) {
    return window.withMessages(
        expandMessages(window.messages(), agentContext.documents(), documentFactory));
  }

  /**
   * The messages with their derived messages: after each tool call result message whose results
   * hold markers with the delivery {@code content}, one user message that starts with the text
   * "Content of the documents from the tool results above (added by the system):" and holds the
   * marker of each such document with the delivery {@code content}, once, in the order of the first
   * marker. The derived message is in the stored form; its id is derived from the id of the first
   * result of its tool call result message, so it is the same in every job; a message whose first
   * result has no id gets a random id. It is the one builder of derived messages, for the expansion
   * and for the history view.
   */
  public List<Message> withDerivedMessages(List<Message> messages) {
    final var withDerived = new ArrayList<Message>(messages.size());
    for (final var message : messages) {
      withDerived.add(message);
      if (message instanceof ToolCallResultMessage resultMessage) {
        derivedMessage(resultMessage).ifPresent(withDerived::add);
      }
    }
    return List.copyOf(withDerived);
  }

  List<Message> expandMessages(
      List<Message> messages, AgentDocuments documents, DocumentFactory documentFactory) {
    final var restorer = new DocumentRestorer(documentFactory);
    return withDerivedMessages(messages).stream()
        .map(message -> expandMessage(message, documents, restorer))
        .toList();
  }

  private Message expandMessage(
      Message message, AgentDocuments documents, DocumentRestorer restorer) {
    return switch (message) {
      case UserMessage userMessage ->
          userMessage.withContent(
              expandContent(userMessage, userMessage.content(), documents, restorer));
      case ToolCallResultMessage resultMessage ->
          resultMessage.withResults(
              resultMessage.results().stream()
                  .map(result ->
                      result.withContent(
                          expandContent(resultMessage, result.content(), documents, restorer)))
                  .toList());
      default -> message;
    };
  }

  /**
   * The content blocks of a message expanded: a block that is a marker becomes the handle text, an
   * object its rendered object. The content of each document with the delivery content whose
   * content goes next to its handle follows the block that holds the marker.
   */
  private List<Content> expandContent(
      Message message,
      List<Content> contents,
      AgentDocuments documents,
      DocumentRestorer restorer) {
    final var expanded = new ArrayList<Content>(contents.size());
    for (final var content : contents) {
      switch (content) {
        case ObjectContent objectContent -> {
          final var rendered = documentMarkerCodec.render(objectContent.content(), documents);
          expanded.add(
              AgentDocumentMarker.from(objectContent.content())
                  .<Content>map(marker ->
                      new TextContent(
                          documentMarkerCodec.text(AgentDocumentHandle.of(documents, marker.id())),
                          objectContent.metadata()))
                  .orElseGet(() -> new ObjectContent(rendered.tree(), objectContent.metadata())));
          contentNextToHandle(message, rendered.markers()).stream()
              .map(id -> restorer.restore(documents, id))
              .flatMap(Optional::stream)
              .map(DocumentContent::documentContent)
              .forEach(expanded::add);
        }
        case AgentDocumentContent block ->
            throw new IllegalArgumentException(
                "The conversation holds no agent document block, but got one of the document '%s'"
                    .formatted(block.id()));
        case TextContent textContent -> expanded.add(textContent);
        case DocumentContent documentContent -> expanded.add(documentContent);
        case ReasoningContent reasoningContent -> expanded.add(reasoningContent);
        case ProviderContent providerContent -> expanded.add(providerContent);
      }
    }
    return List.copyOf(expanded);
  }

  /**
   * The documents of the markers with the delivery content whose content goes next to their handle,
   * each once: none in a tool call result message, whose content goes into its derived message.
   */
  private static List<AgentDocumentId> contentNextToHandle(
      Message message, List<AgentDocumentMarker> markers) {
    if (message instanceof ToolCallResultMessage) {
      return List.of();
    }
    final var ids = new LinkedHashSet<AgentDocumentId>();
    for (final var marker : markers) {
      if (marker.delivery() == DocumentDelivery.CONTENT) {
        ids.add(marker.id());
      }
    }
    return List.copyOf(ids);
  }

  private Optional<UserMessage> derivedMessage(ToolCallResultMessage message) {
    final var ids = new LinkedHashSet<AgentDocumentId>();
    for (final ToolCallResultContent result : message.results()) {
      for (final var content : result.content()) {
        if (content instanceof ObjectContent objectContent) {
          for (final var marker :
              documentMarkerCodec
                  .render(objectContent.content(), AgentDocuments.empty())
                  .markers()) {
            if (marker.delivery() == DocumentDelivery.CONTENT) {
              ids.add(marker.id());
            }
          }
        }
      }
    }
    if (ids.isEmpty()) {
      return Optional.empty();
    }
    final var content = new ArrayList<Content>();
    content.add(textContent(DERIVED_CONTENT_PREAMBLE));
    ids.forEach(
        id -> content.add(ObjectContent.objectContent(documentMarkerCodec.contentMarker(id))));
    return Optional.of(
        UserMessage.builder()
            .id(derivedMessageId(message))
            .content(content)
            .metadata(Map.of(UserMessage.METADATA_TOOL_CALL_DOCUMENTS, true))
            .build());
  }

  /**
   * The id of the derived message after a tool call result message: the name-based UUID of the id
   * of its first result followed by {@code :documents}, or a random id when the first result has no
   * id.
   */
  private static MessageId derivedMessageId(ToolCallResultMessage message) {
    final var firstResultId = message.results().getFirst().id();
    if (firstResultId == null) {
      LOGGER.warn(
          "The first result of tool call result message {} has no id; its derived message gets a random id, so a retried job writes it to the agent instance history again",
          message.id());
      return MessageUtil.generateId();
    }
    return MessageId.of(
        UUID.nameUUIDFromBytes((firstResultId + ":documents").getBytes(StandardCharsets.UTF_8)));
  }
}
