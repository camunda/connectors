/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.document;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Where a document sits in the stored conversation of an agent instance that tracks its documents:
 * a JSON object that names the agent document by its id, and how it reaches the model, e.g.
 *
 * <pre>{@code
 * {"type":"camunda.agenticai.documentMarker","id":"doc_0123456789ab"}
 * {"type":"camunda.agenticai.documentMarker","id":"doc_0123456789ab","delivery":"content"}
 * }</pre>
 *
 * <p>The keys are written in the order {@code type}, {@code id}, {@code delivery}; {@code delivery}
 * is written for {@link DocumentDelivery#CONTENT} only. A marker holds no file name, content type
 * or placement: the agent documents hold what is known about the document, and the expansion
 * decides where its content goes. In the stored data a marker is a plain map ({@link #toMap()}), at
 * the top level of an object content or nested at any depth of an object.
 *
 * <p>The {@link #TYPE} is reserved: incoming data with this type is wrapped in a {@link
 * ReservedTypeLiteral}, so a map with this type in the stored data is a marker the agent wrote.
 *
 * @param id the id of the agent document
 * @param delivery how the document reaches the model
 */
public record AgentDocumentMarker(AgentDocumentId id, DocumentDelivery delivery) {

  /** The value of the {@code type} of every marker. */
  public static final String TYPE = "camunda.agenticai.documentMarker";

  private static final String FIELD_TYPE = "type";
  private static final String FIELD_ID = "id";
  private static final String FIELD_DELIVERY = "delivery";
  private static final String DELIVERY_CONTENT = "content";

  public AgentDocumentMarker {
    Objects.requireNonNull(id, "id must not be null");
    Objects.requireNonNull(delivery, "delivery must not be null");
  }

  /**
   * The marker of a document whose content a tool call result asks for: the document with the
   * delivery {@link DocumentDelivery#CONTENT}.
   */
  public static AgentDocumentMarker content(AgentDocumentId id) {
    return new AgentDocumentMarker(id, DocumentDelivery.CONTENT);
  }

  /**
   * The marker a value of the stored data is, or empty when the value is no marker: it is not a
   * map, its {@code type} is not {@link #TYPE} or its {@code id} is not a text that is not blank. A
   * {@code delivery} other than {@code content} reads as {@link DocumentDelivery#REFERENCE}.
   */
  public static Optional<AgentDocumentMarker> from(@Nullable Object value) {
    if (!(value instanceof Map<?, ?> map)
        || !TYPE.equals(map.get(FIELD_TYPE))
        || !(map.get(FIELD_ID) instanceof String id)
        || id.isBlank()) {
      return Optional.empty();
    }
    return Optional.of(
        new AgentDocumentMarker(
            AgentDocumentId.of(id),
            DELIVERY_CONTENT.equals(map.get(FIELD_DELIVERY))
                ? DocumentDelivery.CONTENT
                : DocumentDelivery.REFERENCE));
  }

  /**
   * The marker as it is stored: a map with the keys in the order {@code type}, {@code id}, {@code
   * delivery}.
   */
  public Map<String, Object> toMap() {
    final var map = new LinkedHashMap<String, Object>();
    map.put(FIELD_TYPE, TYPE);
    map.put(FIELD_ID, id.value());
    if (delivery == DocumentDelivery.CONTENT) {
      map.put(FIELD_DELIVERY, DELIVERY_CONTENT);
    }
    return map;
  }
}
