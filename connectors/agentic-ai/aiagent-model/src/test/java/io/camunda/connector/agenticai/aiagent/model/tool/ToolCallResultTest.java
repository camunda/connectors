/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigInteger;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;

class ToolCallResultTest {

  private final ObjectMapper objectMapper = new ObjectMapper();

  @Test
  void shouldRoundTripProperties() throws Exception {
    // given
    ToolCallResult original =
        ToolCallResult.builder()
            .id("call-1")
            .name("search")
            .content("Found 3 items")
            .properties(Map.of("interrupted", true, "custom", "value"))
            .build();

    // when
    String json = objectMapper.writeValueAsString(original);
    ToolCallResult deserialized = objectMapper.readValue(json, ToolCallResult.class);

    // then
    assertThat(deserialized.id()).isEqualTo("call-1");
    assertThat(deserialized.name()).isEqualTo("search");
    assertThat(deserialized.content()).isEqualTo("Found 3 items");
    assertThat(deserialized.properties()).isEqualTo(Map.of("interrupted", true, "custom", "value"));
  }

  @Test
  void shouldRoundTripWithoutProperties() throws Exception {
    // given
    ToolCallResult original =
        ToolCallResult.builder().id("call-1").name("search").content("result").build();

    // when
    String json = objectMapper.writeValueAsString(original);
    ToolCallResult deserialized = objectMapper.readValue(json, ToolCallResult.class);

    // then
    assertThat(deserialized.id()).isEqualTo("call-1");
    assertThat(deserialized.name()).isEqualTo("search");
    assertThat(deserialized.content()).isEqualTo("result");
    assertThat(deserialized.properties()).isEmpty();
  }

  @Test
  void shouldRoundTripCancelledToolCall() throws Exception {
    // given
    OffsetDateTime completedAt = OffsetDateTime.parse("2026-07-02T11:55:00.522622+02:00");
    ToolCallResult original = ToolCallResult.forCancelledToolCall("call-1", "search", completedAt);

    // when
    String json = objectMapper.writeValueAsString(original);
    ToolCallResult deserialized = objectMapper.readValue(json, ToolCallResult.class);

    // then
    assertThat(deserialized.id()).isEqualTo("call-1");
    assertThat(deserialized.name()).isEqualTo("search");
    assertThat(deserialized.content()).isEqualTo(ToolCallResult.CONTENT_CANCELLED);
    assertThat(deserialized.properties())
        .isEqualTo(Map.of(ToolCallResult.PROPERTY_INTERRUPTED, true));
    // a cancelled result is never seen again by the ingestion normalization step, so its caller
    // must supply a completedAt at creation time to satisfy the "always non-null" invariant
    assertThat(deserialized.completedAt()).isEqualTo(completedAt);
  }

  @Test
  void aCancelledResultIsInterruptedAndNotFlagged() {
    ToolCallResultContent result =
        ToolCallResultContent.from(
            ToolCallResult.forCancelledToolCall(
                "call-1", "search", OffsetDateTime.now(ZoneId.systemDefault())));

    assertThat(result.properties()).isEqualTo(Map.of(ToolCallResult.PROPERTY_INTERRUPTED, true));
    assertThat(result.error()).isFalse();
  }

  @Test
  void anUnflaggedResultWritesNoToolCallErrorKeyAndAFlaggedResultRoundTrips() throws Exception {
    ToolCallResult unflagged = ToolCallResult.builder().id("call-1").content("x").build();
    ToolCallResult flagged = unflagged.withError(true);

    String flaggedJson = objectMapper.writeValueAsString(flagged);

    JSONAssert.assertEquals(
        "{\"id\":\"call-1\",\"content\":\"x\"}",
        objectMapper.writeValueAsString(unflagged),
        JSONCompareMode.STRICT);
    JSONAssert.assertEquals(
        "{\"id\":\"call-1\",\"content\":\"x\",\"toolCallError\":true}",
        flaggedJson,
        JSONCompareMode.STRICT);
    assertThat(objectMapper.readValue(flaggedJson, ToolCallResult.class)).isEqualTo(flagged);
  }

  @Test
  void theToolCallErrorKeyBindsToTheFlagAndNotToTheProperties() throws Exception {
    ToolCallResult result =
        objectMapper.readValue(
            "{\"id\":\"call-1\",\"content\":\"x\",\"toolCallError\":true}", ToolCallResult.class);

    assertThat(result.error()).isTrue();
    assertThat(result.properties()).isEmpty();
  }

  @Test
  void theErrorKeyBindsToThePropertiesAndNotToTheFlag() throws Exception {
    ToolCallResult result =
        objectMapper.readValue(
            "{\"id\":\"call-1\",\"content\":\"x\",\"error\":true}", ToolCallResult.class);

    assertThat(result.error()).isFalse();
    assertThat(result.properties()).isEqualTo(Map.of("error", true));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"\"boom\"", "\"yes\"", "\"1\"", "\"\"", "{\"a\":1}", "1.5", "[true]", "[1,2]"})
  void aToolCallErrorValueThatIsNoFlagIsDropped(String value) throws Exception {
    String json = "{\"id\":\"call-1\",\"content\":\"x\",\"toolCallError\":" + value + "}";

    ToolCallResult result = objectMapper.readValue(json, ToolCallResult.class);

    assertThat(result.error()).isFalse();
    assertThat(result.properties()).isEmpty();
    JSONAssert.assertEquals(
        "{\"id\":\"call-1\",\"content\":\"x\"}",
        objectMapper.writeValueAsString(result),
        JSONCompareMode.STRICT);
  }

  @ParameterizedTest
  @ValueSource(strings = {"true", "\"true\"", "\"True\"", "\"TRUE\"", "\" true \"", "1", "2", "-1"})
  void aToolCallErrorValueThatReadsAsTrueFlagsTheResult(String value) throws Exception {
    ToolCallResult result =
        objectMapper.readValue(
            "{\"id\":\"call-1\",\"content\":\"x\",\"toolCallError\":" + value + "}",
            ToolCallResult.class);

    assertThat(result.error()).isTrue();
    assertThat(result.properties()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"false", "\"false\"", "\"False\"", "\"FALSE\"", "\" false \"", "0", "null"})
  void aToolCallErrorValueThatReadsAsFalseLeavesTheResultUnflagged(String value) throws Exception {
    ToolCallResult result =
        objectMapper.readValue(
            "{\"id\":\"call-1\",\"content\":\"x\",\"toolCallError\":" + value + "}",
            ToolCallResult.class);

    assertThat(result.error()).isFalse();
    assertThat(result.properties()).isEmpty();
  }

  @Test
  void aFlaggedResultDropsTheToolCallErrorEntryOfItsProperties() {
    ToolCallResult result =
        ToolCallResult.builder()
            .id("call-1")
            .error(true)
            .properties(Map.of("toolCallError", "boom", "custom", "value"))
            .build();

    assertThat(result.error()).isTrue();
    assertThat(result.properties()).isEqualTo(Map.of("custom", "value"));
  }

  @Test
  void aFlaggedResultStaysFlaggedWhenTheToolCallErrorEntryReadsAsFalse() {
    ToolCallResult result =
        ToolCallResult.builder()
            .id("call-1")
            .error(true)
            .properties(Map.of("toolCallError", false))
            .build();

    assertThat(result.error()).isTrue();
    assertThat(result.properties()).isEmpty();
  }

  @Test
  void shouldRoundTripCompletedAt() throws Exception {
    // given
    OffsetDateTime completedAt = OffsetDateTime.parse("2026-07-02T11:55:00.522622+02:00");
    ToolCallResult original =
        ToolCallResult.builder()
            .id("call-1")
            .name("search")
            .content("result")
            .completedAt(completedAt)
            .build();

    // when
    String json = objectMapper.writeValueAsString(original);
    ToolCallResult deserialized = objectMapper.readValue(json, ToolCallResult.class);

    // then
    assertThat(deserialized.completedAt()).isEqualTo(completedAt);
  }

  @Test
  void shouldRoundTripWithoutCompletedAt() throws Exception {
    // given
    ToolCallResult original =
        ToolCallResult.builder().id("call-1").name("search").content("result").build();

    // when
    String json = objectMapper.writeValueAsString(original);
    ToolCallResult deserialized = objectMapper.readValue(json, ToolCallResult.class);

    // then
    assertThat(deserialized.completedAt()).isNull();
  }

  @Test
  void withMissingValuesFromTakesCompletedAtFlagAndPropertiesOfTheInputWhenThisResultHasNone() {
    // given
    OffsetDateTime completedAt = OffsetDateTime.parse("2026-07-02T11:55:00.522622+02:00");
    ToolCallResult input =
        ToolCallResult.builder()
            .id("call-1")
            .name("gateway")
            .elementId("gatewayElement")
            .content("raw result")
            .completedAt(completedAt)
            .error(true)
            .properties(Map.of("custom", "value"))
            .build();
    ToolCallResult result =
        ToolCallResult.builder().id("call-1").name("search").content("result").build();

    // when
    ToolCallResult merged = result.withMissingValuesFrom(input);

    // then
    assertThat(merged)
        .isEqualTo(
            ToolCallResult.builder()
                .id("call-1")
                .name("search")
                .content("result")
                .completedAt(completedAt)
                .error(true)
                .properties(Map.of("custom", "value"))
                .build());
  }

  @Test
  void withMissingValuesFromKeepsTheValuesOfThisResult() {
    // given
    ToolCallResult input =
        ToolCallResult.builder()
            .id("call-1")
            .name("gateway")
            .content("raw result")
            .completedAt(OffsetDateTime.parse("2026-07-02T11:55:00+02:00"))
            .properties(Map.of("shared", "input", "inputOnly", "input"))
            .build();
    OffsetDateTime completedAt = OffsetDateTime.parse("2026-07-02T12:00:00+02:00");
    ToolCallResult result =
        ToolCallResult.builder()
            .id("call-1")
            .name("search")
            .content("result")
            .completedAt(completedAt)
            .properties(Map.of("shared", "result", "resultOnly", "result"))
            .build();

    // when
    ToolCallResult merged = result.withMissingValuesFrom(input);

    // then
    assertThat(merged)
        .isEqualTo(
            ToolCallResult.builder()
                .id("call-1")
                .name("search")
                .content("result")
                .completedAt(completedAt)
                .properties(
                    Map.of("shared", "result", "resultOnly", "result", "inputOnly", "input"))
                .build());
  }

  @Test
  void shouldDeserializeCompletedAtFromEngineBracketedZoneForm() throws Exception {
    // given: the FEEL now() string form produced by the AHSP outputElement on a real broker
    // (offset + bracketed zone id), which java.time.OffsetDateTime.parse(text) cannot parse
    String json =
        """
        {
          "id": "call-1",
          "name": "search",
          "content": "result",
          "completedAt": "2026-07-02T11:55:00.522622+02:00[Europe/Berlin]"
        }
        """;

    // when
    ToolCallResult deserialized = objectMapper.readValue(json, ToolCallResult.class);

    // then
    assertThat(deserialized.completedAt())
        .isEqualTo(OffsetDateTime.parse("2026-07-02T11:55:00.522622+02:00"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"true", "\"true\"", "1"})
  void aBuiltToolCallErrorEntryThatReadsAsTrueFlagsTheResultAndEqualsItsRoundTrip(String value)
      throws Exception {
    Object entry = objectMapper.readValue(value, Object.class);

    ToolCallResult result =
        ToolCallResult.builder().id("call-1").properties(Map.of("toolCallError", entry)).build();

    assertThat(result.error()).isTrue();
    assertThat(result.properties()).isEmpty();
    assertThat(
            objectMapper.readValue(objectMapper.writeValueAsString(result), ToolCallResult.class))
        .isEqualTo(result);
  }

  @Test
  void aBuiltToolCallErrorEntryThatReadsAsFalseIsDroppedAndEqualsItsRoundTrip() throws Exception {
    ToolCallResult result =
        ToolCallResult.builder().id("call-1").properties(Map.of("toolCallError", "false")).build();

    assertThat(result.error()).isFalse();
    assertThat(result.properties()).isEmpty();
    assertThat(
            objectMapper.readValue(objectMapper.writeValueAsString(result), ToolCallResult.class))
        .isEqualTo(result);
  }

  @Test
  void aBuiltToolCallErrorEntryThatIsNoFlagIsDroppedAndEqualsItsRoundTrip() throws Exception {
    ToolCallResult result =
        ToolCallResult.builder().id("call-1").properties(Map.of("toolCallError", "boom")).build();

    assertThat(result.error()).isFalse();
    assertThat(result.properties()).isEmpty();
    assertThat(
            objectMapper.readValue(objectMapper.writeValueAsString(result), ToolCallResult.class))
        .isEqualTo(result);
  }

  @ParameterizedTest
  @MethodSource("integersOfEachType")
  void aBuiltIntegerToolCallErrorEntryOfEachTypeFlagsTheResult(Object entry) {
    ToolCallResult result =
        ToolCallResult.builder().id("call-1").properties(Map.of("toolCallError", entry)).build();

    assertThat(result.error()).isTrue();
    assertThat(result.properties()).isEmpty();
  }

  @Test
  void aTopLevelKeyWithANullValueIsKeptInTheProperties() throws Exception {
    ToolCallResult result =
        objectMapper.readValue(
            """
            {"id": "call-1", "name": "search", "content": "result", "extra": null}
            """,
            ToolCallResult.class);

    assertThat(result.properties()).containsOnlyKeys("extra").containsEntry("extra", null);
  }

  @Test
  void aNullValueIsKeptNextToOtherUnknownKeys() throws Exception {
    ToolCallResult result =
        objectMapper.readValue(
            """
            {"id": "call-1", "extra": null, "interrupted": true, "custom": "value"}
            """,
            ToolCallResult.class);

    assertThat(result.properties())
        .containsOnlyKeys("extra", "interrupted", "custom")
        .containsEntry("extra", null)
        .containsEntry("interrupted", true)
        .containsEntry("custom", "value");
  }

  @Test
  void aNullValueIsKeptNextToAToolCallError() throws Exception {
    ToolCallResult result =
        objectMapper.readValue(
            """
            {"id": "call-1", "toolCallError": true, "extra": null}
            """,
            ToolCallResult.class);

    assertThat(result.error()).isTrue();
    assertThat(result.properties()).containsOnlyKeys("extra").containsEntry("extra", null);
  }

  @Test
  void aNullValueIsKeptNextToAToolCallErrorThatIsNoFlag() throws Exception {
    ToolCallResult result =
        objectMapper.readValue(
            """
            {"id": "call-1", "toolCallError": "boom", "extra": null}
            """,
            ToolCallResult.class);

    assertThat(result.error()).isFalse();
    assertThat(result.properties()).containsOnlyKeys("extra").containsEntry("extra", null);
  }

  @Test
  void aNullToolCallErrorLeavesTheResultUnflaggedAndIsNotKept() throws Exception {
    ToolCallResult result =
        objectMapper.readValue(
            """
            {"id": "call-1", "toolCallError": null, "extra": null}
            """,
            ToolCallResult.class);

    assertThat(result.error()).isFalse();
    assertThat(result.properties()).containsOnlyKeys("extra").containsEntry("extra", null);
  }

  @Test
  void theBuilderKeepsANullValueInTheProperties() {
    ToolCallResult result =
        ToolCallResult.builder()
            .id("call-1")
            .properties(Collections.singletonMap("extra", null))
            .build();

    assertThat(result.properties()).containsOnlyKeys("extra").containsEntry("extra", null);
  }

  @Test
  void theBuilderGetterKeepsANullValueInTheProperties() {
    var builder = ToolCallResult.builder().properties(Collections.singletonMap("extra", null));

    assertThat(builder.properties()).containsOnlyKeys("extra").containsEntry("extra", null);
  }

  @Test
  void aBuiltToolCallErrorEntryWithANullEntryKeepsTheNullEntry() {
    var properties = new HashMap<String, Object>();
    properties.put("toolCallError", true);
    properties.put("extra", null);

    ToolCallResult result = ToolCallResult.builder().id("call-1").properties(properties).build();

    assertThat(result.error()).isTrue();
    assertThat(result.properties()).containsOnlyKeys("extra").containsEntry("extra", null);
  }

  @Test
  void theWithMethodsKeepANullValueInTheProperties() {
    ToolCallResult result =
        ToolCallResult.builder()
            .id("call-1")
            .properties(Collections.singletonMap("extra", null))
            .build();

    assertThat(result.withName("search").properties()).containsEntry("extra", null);
    assertThat(result.withContent("content").properties()).containsEntry("extra", null);
    assertThat(result.withError(true).properties()).containsEntry("extra", null);
    assertThat(result.with().build()).isEqualTo(result);
    assertThat(result.with(builder -> builder.name("search")).properties())
        .containsEntry("extra", null);
  }

  @Test
  void withPropertiesKeepsANullValue() {
    ToolCallResult result =
        ToolCallResult.builder().id("call-1").build().withProperties(nullEntry("extra"));

    assertThat(result.properties()).containsOnlyKeys("extra").containsEntry("extra", null);
  }

  @Test
  void aNullValueEntersEqualsAndHashCode() {
    ToolCallResult withNull =
        ToolCallResult.builder().id("call-1").properties(nullEntry("extra")).build();
    ToolCallResult withNullToo =
        ToolCallResult.builder().id("call-1").properties(nullEntry("extra")).build();
    ToolCallResult without = ToolCallResult.builder().id("call-1").build();

    assertThat(withNull).isEqualTo(withNullToo).hasSameHashCodeAs(withNullToo);
    assertThat(withNull).isNotEqualTo(without);
  }

  @Test
  void thePropertiesStayUnmodifiableAndDoNotFollowTheMapThatWasPassedIn() {
    var source = new HashMap<String, Object>();
    source.put("extra", null);
    ToolCallResult result = ToolCallResult.builder().id("call-1").properties(source).build();
    source.put("later", "value");

    assertThat(result.properties()).containsOnlyKeys("extra");
    assertThatThrownBy(() -> result.properties().put("other", "value"))
        .isInstanceOf(UnsupportedOperationException.class);
    assertThatThrownBy(() -> result.properties().remove("extra"))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void withMissingValuesFromKeepsANullValueOfTheInput() {
    ToolCallResult input =
        ToolCallResult.builder().id("call-1").properties(nullEntry("inputOnly")).build();
    ToolCallResult result = ToolCallResult.builder().id("call-1").content("result").build();

    ToolCallResult merged = result.withMissingValuesFrom(input);

    assertThat(merged.properties()).containsOnlyKeys("inputOnly").containsEntry("inputOnly", null);
  }

  @Test
  void withMissingValuesFromKeepsANullValueOfThisResult() {
    ToolCallResult input =
        ToolCallResult.builder().id("call-1").properties(Map.of("inputOnly", "input")).build();
    ToolCallResult result =
        ToolCallResult.builder().id("call-1").properties(nullEntry("resultOnly")).build();

    ToolCallResult merged = result.withMissingValuesFrom(input);

    assertThat(merged.properties())
        .containsOnlyKeys("inputOnly", "resultOnly")
        .containsEntry("inputOnly", "input")
        .containsEntry("resultOnly", null);
  }

  @Test
  void aNullValueOfThisResultWinsOverAValueOfTheInputOnTheSameKey() {
    ToolCallResult input =
        ToolCallResult.builder().id("call-1").properties(Map.of("shared", "input")).build();
    ToolCallResult result =
        ToolCallResult.builder().id("call-1").properties(nullEntry("shared")).build();

    ToolCallResult merged = result.withMissingValuesFrom(input);

    assertThat(merged.properties()).containsOnlyKeys("shared").containsEntry("shared", null);
  }

  @Test
  void aNullValueRoundTripsToTheSameResult() throws Exception {
    ToolCallResult original =
        ToolCallResult.builder()
            .id("call-1")
            .name("search")
            .content("result")
            .properties(nullEntry("extra"))
            .build();

    ToolCallResult roundTripped =
        objectMapper.readValue(objectMapper.writeValueAsString(original), ToolCallResult.class);

    assertThat(roundTripped.properties()).containsOnlyKeys("extra").containsEntry("extra", null);
    assertThat(roundTripped).isEqualTo(original);
  }

  @Test
  void aNullValueIsWrittenAsANullField() throws Exception {
    ToolCallResult result =
        ToolCallResult.builder().id("call-1").properties(nullEntry("extra")).build();

    String json = objectMapper.writeValueAsString(result);

    JSONAssert.assertEquals(
        """
        {"id": "call-1", "extra": null}
        """,
        json,
        JSONCompareMode.STRICT);
  }

  private static Map<String, Object> nullEntry(String key) {
    return Collections.singletonMap(key, null);
  }

  static Stream<Object> integersOfEachType() {
    return Stream.of((byte) 1, (short) 1, 1, 1L, BigInteger.ONE);
  }
}
