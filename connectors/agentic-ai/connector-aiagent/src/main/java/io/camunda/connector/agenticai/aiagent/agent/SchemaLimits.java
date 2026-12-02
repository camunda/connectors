/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamWriteConstraints;
import com.fasterxml.jackson.core.exc.StreamConstraintsException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import io.camunda.connector.api.error.ConnectorException;
import java.util.Map;
import org.apache.commons.lang3.exception.ExceptionUtils;

/** The limits of the nesting depth and the size of a JSON schema that the process defines. */
final class SchemaLimits {

  private static final int MAX_DEPTH = 64;
  private static final int MAX_BYTES = 256 * 1024;

  private static final ObjectMapper SCHEMA_MAPPER =
      JsonMapper.builder(
              JsonFactory.builder()
                  .streamWriteConstraints(
                      StreamWriteConstraints.builder().maxNestingDepth(MAX_DEPTH).build())
                  .build())
          .build();

  private SchemaLimits() {}

  /**
   * Checks the schema as JSON against the limits. The depth counts each JSON object and array, and
   * the maximum depth is 64. Code that serializes the schema later adds levels around it, so the
   * maximum stays far below the default nesting limit of Jackson. The maximum size is 262144 bytes.
   *
   * @param errorCode the error code of the exception for a schema over a limit
   * @param subject names the schema at the start of the error message, for example {@code The
   *     response JSON schema}
   * @throws ConnectorException with {@code errorCode} when the schema is nested deeper than the
   *     maximum depth or is larger than the maximum size
   * @throws IllegalStateException when the schema cannot be serialized for a different reason
   */
  static void requireWithinLimits(String errorCode, String subject, Map<String, Object> schema) {
    final byte[] json;
    try {
      json = SCHEMA_MAPPER.writeValueAsBytes(schema);
    } catch (JsonProcessingException e) {
      if (ExceptionUtils.throwableOfType(e, StreamConstraintsException.class) != null) {
        throw new ConnectorException(
            errorCode,
            "%s is nested deeper than %d levels. Reduce the nesting of the schema."
                .formatted(subject, MAX_DEPTH),
            e);
      }
      throw new IllegalStateException(
          "Failed to check the schema limits: the schema cannot be serialized", e);
    }
    if (json.length > MAX_BYTES) {
      throw new ConnectorException(
          errorCode,
          "%s has %d bytes as JSON, more than the limit of %d bytes. Reduce the size of the schema."
              .formatted(subject, json.length, MAX_BYTES));
    }
  }
}
