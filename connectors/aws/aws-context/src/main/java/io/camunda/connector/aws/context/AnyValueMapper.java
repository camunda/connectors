/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.aws.ObjectMapperSupplier;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import software.amazon.awssdk.services.context.model.AnyValue;
import software.amazon.awssdk.services.context.model.SqlValue;

/** Converts between process variable values and AWS Context's typed property and SQL values. */
final class AnyValueMapper {

  private AnyValueMapper() {}

  static Map<String, Object> toObjects(Map<String, AnyValue> properties) {
    Map<String, Object> result = new LinkedHashMap<>();
    properties.forEach((key, value) -> result.put(key, toObject(value)));
    return result;
  }

  static Object toObject(AnyValue value) {
    if (value == null || value.type() == null) {
      return null;
    }
    return switch (value.type()) {
      case STRING_VALUE -> value.stringValue();
      case INT_VALUE -> value.intValue();
      case LONG_VALUE -> value.longValue();
      case BOOL_VALUE -> value.boolValue();
      case FLOAT_VALUE -> value.floatValue();
      case DOUBLE_VALUE -> value.doubleValue();
      case STRING_LIST_VALUE -> value.stringListValue();
      case INT_LIST_VALUE -> value.intListValue();
      case LONG_LIST_VALUE -> value.longListValue();
      case FLOAT_LIST_VALUE -> value.floatListValue();
      case DOUBLE_LIST_VALUE -> value.doubleListValue();
      case BOOL_LIST_VALUE -> value.boolListValue();
      case UNKNOWN_TO_SDK_VERSION -> null;
    };
  }

  static Object toObject(SqlValue value) {
    if (value == null || value.type() == null) {
      return null;
    }
    return switch (value.type()) {
      case NULL_VALUE, UNKNOWN_TO_SDK_VERSION -> null;
      case BOOLEAN_VALUE -> value.booleanValue();
      case LONG_VALUE -> value.longValue();
      case DOUBLE_VALUE -> value.doubleValue();
      case STRING_VALUE -> value.stringValue();
      case BLOB_VALUE -> Base64.getEncoder().encodeToString(value.blobValue().asByteArray());
      case JSON_VALUE -> parseJson(value.jsonValue());
    };
  }

  private static Object parseJson(String json) {
    try {
      return ObjectMapperSupplier.getMapperInstance().readValue(json, Object.class);
    } catch (JsonProcessingException e) {
      return json;
    }
  }

  /** Whole numbers are always sent as long values, so a property keeps one type. */
  static Map<String, AnyValue> toAnyValues(Map<String, Object> properties) {
    Map<String, AnyValue> result = new LinkedHashMap<>();
    properties.forEach((key, value) -> result.put(key, toAnyValue(key, value)));
    return result;
  }

  private static AnyValue toAnyValue(String key, Object value) {
    return switch (value) {
      case String s -> AnyValue.fromStringValue(s);
      case Boolean b -> AnyValue.fromBoolValue(b);
      case Number n when isWhole(n) -> AnyValue.fromLongValue(toLong(key, n));
      case Number n -> AnyValue.fromDoubleValue(n.doubleValue());
      case List<?> list -> toAnyListValue(key, list);
      case null, default -> throw unsupported(key);
    };
  }

  private static AnyValue toAnyListValue(String key, List<?> list) {
    if (list.isEmpty()) {
      // An empty list has no item to infer a type from. It is sent as a string list, which
      // clears the property.
      return AnyValue.fromStringListValue(List.of());
    }
    if (list.stream().allMatch(String.class::isInstance)) {
      return AnyValue.fromStringListValue(list.stream().map(String.class::cast).toList());
    }
    if (list.stream().allMatch(Boolean.class::isInstance)) {
      return AnyValue.fromBoolListValue(list.stream().map(Boolean.class::cast).toList());
    }
    if (list.stream().allMatch(item -> item instanceof Number n && isWhole(n))) {
      return AnyValue.fromLongListValue(
          list.stream().map(item -> toLong(key, (Number) item)).toList());
    }
    if (list.stream().allMatch(Number.class::isInstance)) {
      return AnyValue.fromDoubleListValue(
          list.stream().map(item -> ((Number) item).doubleValue()).toList());
    }
    throw unsupported(key);
  }

  /** Converts a whole number to a long, rejecting values outside the 64-bit range. */
  private static long toLong(String key, Number value) {
    try {
      return switch (value) {
        case BigInteger i -> i.longValueExact();
        case BigDecimal d -> d.toBigIntegerExact().longValueExact();
        default -> value.longValue();
      };
    } catch (ArithmeticException e) {
      throw new ConnectorInputException(
          "Property '" + key + "' is too large. Whole numbers must fit in a 64-bit integer.");
    }
  }

  /**
   * Integer types, and decimals with no fractional part such as 2.0, count as whole. The runtime
   * reads every decimal as a BigDecimal, so this keeps lists and single values consistent.
   */
  private static boolean isWhole(Number value) {
    if (value instanceof BigDecimal d) {
      return d.stripTrailingZeros().scale() <= 0;
    }
    return value instanceof Integer
        || value instanceof Long
        || value instanceof Short
        || value instanceof Byte
        || value instanceof BigInteger;
  }

  private static ConnectorInputException unsupported(String key) {
    return new ConnectorInputException(
        "Property '"
            + key
            + "' must be a string, number, boolean, or a list of one of these types.");
  }
}
