/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agentinstance;

import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.api.document.Document;
import java.util.Map;
import java.util.Optional;

/**
 * The document block of the agent instance history view: a {@link DocumentContent} whose {@link
 * DocumentContent#metadata() metadata} holds the handle that the model read for the document and
 * the {@link Delivery} of the document. The history view of a tracked agent instance writes the
 * blocks, and {@link AgentInstanceHistoryMapper} reads them into the {@code handle} and the {@code
 * delivery} of the document block of the agent instance history ({@code agent-instance.md}). A
 * {@code DocumentContent} without them is a block of an instance that does not track its documents.
 * The model request does not read them: they exist only in the history view.
 */
public final class HistoryDocumentBlock {

  /** The metadata key of the handle that the model read for the document. */
  public static final String METADATA_HANDLE = "documentHandle";

  /** The metadata key of the {@link Delivery} of the document. */
  public static final String METADATA_DELIVERY = "documentDelivery";

  /**
   * What the model got of a document in the message of its block. It is the delivery of the history
   * block, not the {@code DocumentDelivery} of a prompt.
   */
  public enum Delivery {
    /**
     * The content of the document is next to its handle, or in the derived message that follows.
     */
    CONTENT,
    /** The model got the handle only. */
    REFERENCE
  }

  private HistoryDocumentBlock() {}

  /**
   * The block of a document.
   *
   * @param handle the handle that the model read for the document
   */
  public static DocumentContent documentBlock(
      Document document, AgentDocumentHandle handle, Delivery delivery) {
    return new DocumentContent(
        document, Map.of(METADATA_HANDLE, handle, METADATA_DELIVERY, delivery));
  }

  /** The handle of the block, empty for a block that carries none. */
  public static Optional<AgentDocumentHandle> handleOf(DocumentContent block) {
    final var metadata = block.metadata();
    return metadata != null && metadata.get(METADATA_HANDLE) instanceof AgentDocumentHandle handle
        ? Optional.of(handle)
        : Optional.empty();
  }

  /** The delivery of the block, empty for a block that carries none. */
  public static Optional<Delivery> deliveryOf(DocumentContent block) {
    final var metadata = block.metadata();
    return metadata != null && metadata.get(METADATA_DELIVERY) instanceof Delivery delivery
        ? Optional.of(delivery)
        : Optional.empty();
  }
}
