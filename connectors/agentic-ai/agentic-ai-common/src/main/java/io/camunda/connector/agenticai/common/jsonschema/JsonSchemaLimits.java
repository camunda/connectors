/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.common.jsonschema;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamWriteConstraints;
import com.fasterxml.jackson.core.exc.StreamConstraintsException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.util.Map;

/**
 * The limits of the nesting depth and the size of a JSON schema that the agent sends to a model.
 */
public final class JsonSchemaLimits {

  private static final int MAX_DEPTH = 64;
  private static final int MAX_BYTES = 256 * 1024;

  private static final ObjectMapper SCHEMA_MAPPER =
      JsonMapper.builder(
              JsonFactory.builder()
                  .streamWriteConstraints(
                      StreamWriteConstraints.builder().maxNestingDepth(MAX_DEPTH).build())
                  .build())
          .build();

  private JsonSchemaLimits() {}

  /**
   * Checks the schema as JSON against the limits. The depth counts each JSON object and array, and
   * the maximum depth is 64. The maximum size is 262144 bytes.
   *
   * @param subject names the schema at the start of the error message, for example {@code The
   *     response JSON schema}
   * @throws IllegalArgumentException with a message that starts with {@code subject}, when the
   *     schema is nested deeper than the maximum depth or is larger than the maximum size
   * @throws IllegalStateException when the schema cannot be serialized for a different reason
   */
  public static void requireWithinLimits(String subject, Map<String, Object> schema) {
    final byte[] json;
    try {
      json = SCHEMA_MAPPER.writeValueAsBytes(schema);
    } catch (JsonProcessingException e) {
      if (hasCause(e, StreamConstraintsException.class)) {
        throw new IllegalArgumentException(
            "%s is nested deeper than %d levels. Reduce the nesting of the schema."
                .formatted(subject, MAX_DEPTH),
            e);
      }
      throw new IllegalStateException(
          "Failed to check the schema limits: the schema cannot be serialized", e);
    }
    if (json.length > MAX_BYTES) {
      throw new IllegalArgumentException(
          "%s has %d bytes as JSON, more than the limit of %d bytes. Reduce the size of the schema."
              .formatted(subject, json.length, MAX_BYTES));
    }
  }

  private static boolean hasCause(Throwable throwable, Class<? extends Throwable> type) {
    for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
      if (type.isInstance(cause)) {
        return true;
      }
    }
    return false;
  }
}
