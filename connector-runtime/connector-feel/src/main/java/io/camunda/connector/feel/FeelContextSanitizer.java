/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. Camunda licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.camunda.connector.feel;

import io.camunda.connector.api.document.Document;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import scala.jdk.javaapi.CollectionConverters;

/**
 * Reduces a FEEL evaluation context to JSON-shaped values before it reaches the embedded FEEL
 * engine.
 *
 * <p>The engine's default value mapper wraps any value it does not recognise in a context that
 * exposes the object's properties and public methods by reflection. From a raw {@code byte[]} an
 * expression could walk to a class loader and run arbitrary code in the runtime. Jackson's {@code
 * convertValue} keeps binary values as {@code byte[]}, so connector responses carrying binary data
 * (DynamoDB, AMQP headers, Avro, JDBC, ...) would otherwise reach the engine as Java objects.
 *
 * <p>Only strings, booleans, numbers, {@code null}, maps, lists, documents and {@code byte[]} are
 * kept. Any other value becomes {@code null}. A {@code byte[]} is not encoded here: {@link
 * CustomValueMapper} turns it into its Base64 string when the expression reads it, so that large
 * binary values the expression does not use take no extra memory.
 */
final class FeelContextSanitizer {

  private static final Logger LOG = LoggerFactory.getLogger(FeelContextSanitizer.class);

  private FeelContextSanitizer() {}

  static Map<String, Object> sanitize(final Map<String, Object> context) {
    final Map<String, Object> result = new LinkedHashMap<>();
    context.forEach((key, value) -> result.put(key, sanitizeValue(value)));
    return result;
  }

  private static Object sanitizeValue(final Object value) {
    return switch (value) {
      case null -> null;
      case String s -> s;
      case Boolean b -> b;
      case Byte b -> b.intValue();
      case Number n when isSupportedNumber(n) -> n;
      case byte[] bytes -> bytes;
      case Document document -> document;
      case Map<?, ?> map -> {
        final Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((k, v) -> result.put(String.valueOf(k), sanitizeValue(v)));
        yield result;
      }
      case Collection<?> collection -> {
        final List<Object> result = new ArrayList<>(collection.size());
        collection.forEach(v -> result.add(sanitizeValue(v)));
        yield result;
      }
      // The evaluator's ObjectMapper registers the Scala module, so nested values can be Scala
      // collections
      case scala.collection.Map<?, ?> scalaMap ->
          sanitizeValue(CollectionConverters.asJava(scalaMap));
      case scala.collection.Iterable<?> scalaIterable -> {
        final List<Object> result = new ArrayList<>();
        CollectionConverters.asJava(scalaIterable).forEach(v -> result.add(sanitizeValue(v)));
        yield result;
      }
      default -> {
        LOG.debug(
            "Value of type {} is not supported in a FEEL context and is mapped to null",
            value.getClass().getName());
        yield null;
      }
    };
  }

  private static boolean isSupportedNumber(final Number number) {
    return number instanceof Integer
        || number instanceof Long
        || number instanceof Short
        || number instanceof Double
        || number instanceof Float
        || number instanceof BigDecimal
        || number instanceof BigInteger;
  }
}
