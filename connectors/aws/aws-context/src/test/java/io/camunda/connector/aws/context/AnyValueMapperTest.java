/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.api.error.ConnectorInputException;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.context.model.AnyValue;
import software.amazon.awssdk.services.context.model.SqlValue;

class AnyValueMapperTest {

  @Test
  void convertsProcessValuesToAnyValues() {
    Map<String, Object> input = new LinkedHashMap<>();
    input.put("text", "a");
    input.put("flag", true);
    input.put("int", 3);
    input.put("long", 5_000_000_000L);
    input.put("decimal", new BigDecimal("1.5"));
    input.put("wholeDecimal", new BigDecimal("2.0"));
    input.put("double", 2.25);
    input.put("strings", List.of("x", "y"));
    input.put("numbers", List.of(1, 2L));
    input.put("mixedNumbers", List.of(1, 2.5));
    input.put("wholeDecimals", List.of(new BigDecimal("1.0"), new BigDecimal("2")));
    input.put("preciseDecimals", List.of(new BigDecimal("1"), new BigDecimal("0.1")));
    input.put("flags", List.of(true, false));

    var result = AnyValueMapper.toAnyValues(input);

    assertThat(result)
        .containsEntry("text", AnyValue.fromStringValue("a"))
        .containsEntry("flag", AnyValue.fromBoolValue(true))
        .containsEntry("int", AnyValue.fromLongValue(3L))
        .containsEntry("long", AnyValue.fromLongValue(5_000_000_000L))
        .containsEntry("decimal", AnyValue.fromDoubleValue(1.5))
        .containsEntry("wholeDecimal", AnyValue.fromLongValue(2L))
        .containsEntry("double", AnyValue.fromDoubleValue(2.25))
        .containsEntry("strings", AnyValue.fromStringListValue(List.of("x", "y")))
        .containsEntry("numbers", AnyValue.fromLongListValue(List.of(1L, 2L)))
        .containsEntry("mixedNumbers", AnyValue.fromDoubleListValue(List.of(1.0, 2.5)))
        .containsEntry("wholeDecimals", AnyValue.fromLongListValue(List.of(1L, 2L)))
        .containsEntry("preciseDecimals", AnyValue.fromDoubleListValue(List.of(1.0, 0.1)))
        .containsEntry("flags", AnyValue.fromBoolListValue(List.of(true, false)));
  }

  @Test
  void rejectsEmptyLists() {
    assertThatThrownBy(() -> AnyValueMapper.toAnyValues(Map.of("scores", List.of())))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("'scores'");
  }

  @Test
  void rejectsWholeNumbersBeyondLongRange() {
    assertThatThrownBy(() ->
            AnyValueMapper.toAnyValues(
                Map.of("account", new java.math.BigInteger("123456789012345678901"))))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("'account'");
  }

  @Test
  void rejectsListItemsBeyondLongRange() {
    assertThatThrownBy(() ->
            AnyValueMapper.toAnyValues(
                Map.of("accounts", List.of(new BigDecimal("123456789012345678901")))))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("'accounts'");
  }

  @Test
  void rejectsNestedObjects() {
    assertThatThrownBy(() -> AnyValueMapper.toAnyValues(Map.of("nested", Map.of("a", 1))))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("'nested'");
  }

  @Test
  void rejectsMixedLists() {
    assertThatThrownBy(() -> AnyValueMapper.toAnyValues(Map.of("mixed", List.of("a", 1))))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("'mixed'");
  }

  @Test
  void convertsAnyValuesToProcessValues() {
    assertThat(AnyValueMapper.toObject(AnyValue.fromStringValue("a"))).isEqualTo("a");
    assertThat(AnyValueMapper.toObject(AnyValue.fromIntValue(1))).isEqualTo(1);
    assertThat(AnyValueMapper.toObject(AnyValue.fromDoubleListValue(List.of(1.5))))
        .isEqualTo(List.of(1.5));
  }

  @Test
  void convertsSqlValuesToProcessValues() {
    assertThat(AnyValueMapper.toObject(SqlValue.fromNullValue(true))).isNull();
    assertThat(AnyValueMapper.toObject(SqlValue.fromLongValue(7L))).isEqualTo(7L);
    assertThat(AnyValueMapper.toObject(SqlValue.fromJsonValue("{\"a\":1}")))
        .isEqualTo(Map.of("a", 1));
    assertThat(AnyValueMapper.toObject(SqlValue.fromJsonValue("not json"))).isEqualTo("not json");
    assertThat(AnyValueMapper.toObject(SqlValue.fromBlobValue(SdkBytes.fromUtf8String("hi"))))
        .isEqualTo("aGk=");
  }
}
