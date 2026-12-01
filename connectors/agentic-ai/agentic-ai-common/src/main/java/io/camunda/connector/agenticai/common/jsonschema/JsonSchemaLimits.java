/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.common.jsonschema;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Map;

/**
 * The limits for the nesting depth and the size of a JSON schema document.
 *
 * <p>The depth is the JSON nesting depth of the document: a map or a list at the root has depth 1,
 * and each map or list inside a map or a list adds 1. The size is the number of UTF-8 bytes of the
 * document written as compact JSON. Both count every value of every map and every element of every
 * collection, whatever the keyword, so {@code default}, {@code const} and {@code enum} values count
 * too.
 *
 * @param propertyPrefix the prefix of the properties that set the limits, named in the error text
 * @param maxNestingDepth the largest allowed depth, at least 1
 * @param maxSizeBytes the largest allowed size in bytes, at least 1
 */
public record JsonSchemaLimits(String propertyPrefix, int maxNestingDepth, long maxSizeBytes) {

  public JsonSchemaLimits {
    if (maxNestingDepth < 1) {
      throw new IllegalArgumentException(
          "The property %s.max-nesting-depth must be at least 1, but is %d."
              .formatted(propertyPrefix, maxNestingDepth));
    }
    if (maxSizeBytes < 1) {
      throw new IllegalArgumentException(
          "The property %s.max-size must be at least 1 byte, but is %d bytes."
              .formatted(propertyPrefix, maxSizeBytes));
    }
  }

  /**
   * Checks the depth first and then the size of the schema. The walk is iterative, so a schema of
   * any depth cannot overflow the stack. It does not change the schema and does not follow a {@code
   * $ref}. It does not end for a schema that contains itself.
   *
   * @param subject the name of the schema, the start of the error message
   * @throws IllegalArgumentException when the depth or the size is over its limit. The message
   *     names the subject, the actual value, the limit and the property that raises it. It never
   *     contains a value of the schema.
   */
  public void requireWithin(String subject, Map<String, Object> schema) {
    final var walk = new Walk(schema);
    if (walk.depth > maxNestingDepth) {
      throw new IllegalArgumentException(
          ("%s is nested %d levels deep, more than the limit of %d. Reduce the nesting of the"
                  + " schema, or raise the limit with the property %s.max-nesting-depth.")
              .formatted(subject, walk.depth, maxNestingDepth, propertyPrefix));
    }
    if (walk.size > maxSizeBytes) {
      throw new IllegalArgumentException(
          ("%s has %d bytes as compact JSON, more than the limit of %d bytes. Reduce the size of"
                  + " the schema, or raise the limit with the property %s.max-size.")
              .formatted(subject, walk.size, maxSizeBytes, propertyPrefix));
    }
  }

  private static final class Walk {

    private record Node(Object value, int depth) {}

    private int depth;
    private long size;

    private Walk(Map<String, Object> schema) {
      final var pending = new ArrayDeque<Node>();
      pending.push(new Node(schema, 1));
      while (!pending.isEmpty()) {
        final var node = pending.pop();
        switch (node.value) {
          case Map<?, ?> map -> {
            enter(node, map.size());
            map.forEach((key, value) -> {
              size += stringSize(String.valueOf(key)) + 1;
              pending.push(new Node(value, node.depth + 1));
            });
          }
          case Collection<?> collection -> {
            enter(node, collection.size());
            collection.forEach(value -> pending.push(new Node(value, node.depth + 1)));
          }
          case null -> size += 4;
          case Number number -> size += String.valueOf(number).length();
          case Boolean flag -> size += String.valueOf(flag).length();
          default -> size += stringSize(String.valueOf(node.value));
        }
      }
    }

    private void enter(Node node, int children) {
      depth = Math.max(depth, node.depth);
      size += 2 + Math.max(0, children - 1);
    }

    private static long stringSize(String text) {
      long bytes = 2;
      for (int i = 0; i < text.length(); i++) {
        final char c = text.charAt(i);
        if (c == '"' || c == '\\' || c == '\b' || c == '\f' || c == '\n' || c == '\r'
            || c == '\t') {
          bytes += 2;
        } else if (c < 0x20) {
          bytes += 6;
        } else if (c < 0x80) {
          bytes += 1;
        } else if (c < 0x800) {
          bytes += 2;
        } else if (Character.isHighSurrogate(c)
            && i + 1 < text.length()
            && Character.isLowSurrogate(text.charAt(i + 1))) {
          bytes += 4;
          i++;
        } else {
          bytes += 3;
        }
      }
      return bytes;
    }
  }
}
