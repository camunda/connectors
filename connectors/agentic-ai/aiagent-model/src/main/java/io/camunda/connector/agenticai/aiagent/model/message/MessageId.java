/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.message;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.UUID;

/**
 * A {@link Message}'s self-generated id. Serializes as a bare JSON string, matching the persisted
 * format used before this type existed. Accepts any valid UUID on parse, not only version 7, so ids
 * persisted before this type was introduced keep deserializing unchanged.
 *
 * @param value the UUID of the id
 */
public record MessageId(@JsonValue UUID value) {

  /** The UUID as a string. */
  @Override
  public String toString() {
    return value.toString();
  }

  /**
   * The id with the UUID the string holds.
   *
   * @param value the UUID as a string
   * @return the id
   * @throws IllegalArgumentException if {@code value} is not a valid UUID
   */
  @JsonCreator
  public static MessageId of(String value) {
    return new MessageId(UUID.fromString(value));
  }

  /**
   * The id with the given UUID.
   *
   * @param value the UUID
   * @return the id
   */
  public static MessageId of(UUID value) {
    return new MessageId(value);
  }
}
