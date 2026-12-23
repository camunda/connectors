/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.document;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Wraps one incoming object of the stored conversation whose {@code type} is a reserved value
 * ({@link #isReserved(Map)}), so that it stays data, e.g.
 *
 * <pre>{@code
 * {"type":"camunda.agenticai.literal","value":{"type":"camunda.agenticai.documentMarker","id":"doc_0123456789ab"}}
 * }</pre>
 *
 * <p>A literal escapes this one object, not its subtree: the fields of the wrapped object hold
 * markers and further literals like any other data. The model sees the wrapped object with its own
 * {@code type} and fields. In the stored data a literal is a plain map ({@link #toMap()}).
 *
 * @param value the wrapped object, with its fields in their stored form
 */
public record ReservedTypeLiteral(Map<?, ?> value) {

  /** The value of the {@code type} of every literal. */
  public static final String TYPE = "camunda.agenticai.literal";

  private static final String FIELD_TYPE = "type";
  private static final String FIELD_VALUE = "value";
  private static final Set<String> RESERVED_TYPES = Set.of(AgentDocumentMarker.TYPE, TYPE);

  /**
   * Whether an incoming map has a reserved {@code type}: the type of a marker or of a literal. Such
   * a map is wrapped in a literal when it enters the conversation.
   */
  public static boolean isReserved(Map<?, ?> map) {
    return map.get(FIELD_TYPE) instanceof String type && RESERVED_TYPES.contains(type);
  }

  /**
   * The literal a map of the stored data is, or empty when the map is no literal: its {@code type}
   * is not {@link #TYPE} or its {@code value} is not a map.
   */
  public static Optional<ReservedTypeLiteral> from(Map<?, ?> map) {
    return TYPE.equals(map.get(FIELD_TYPE)) && map.get(FIELD_VALUE) instanceof Map<?, ?> value
        ? Optional.of(new ReservedTypeLiteral(value))
        : Optional.empty();
  }

  /** The literal as it is stored: a map with the keys in the order {@code type}, {@code value}. */
  public Map<String, Object> toMap() {
    final var map = new LinkedHashMap<String, Object>();
    map.put(FIELD_TYPE, TYPE);
    map.put(FIELD_VALUE, value);
    return map;
  }
}
