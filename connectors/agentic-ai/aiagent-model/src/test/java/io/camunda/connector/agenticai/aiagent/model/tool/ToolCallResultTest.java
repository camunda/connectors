/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.tool;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
  void aToolCallErrorValueThatIsNoFlagStaysInThePropertiesAndRoundTrips(String value)
      throws Exception {
    String json = "{\"id\":\"call-1\",\"content\":\"x\",\"toolCallError\":" + value + "}";

    ToolCallResult result = objectMapper.readValue(json, ToolCallResult.class);

    assertThat(result.error()).isFalse();
    assertThat(result.properties()).containsOnlyKeys("toolCallError");
    JSONAssert.assertEquals(json, objectMapper.writeValueAsString(result), JSONCompareMode.STRICT);
  }

  @ParameterizedTest
  @ValueSource(strings = {"true", "\"true\"", "\"TRUE\"", "\" true \"", "1", "2"})
  void aToolCallErrorValueThatReadsAsTrueFlagsTheResult(String value) throws Exception {
    ToolCallResult result =
        objectMapper.readValue(
            "{\"id\":\"call-1\",\"content\":\"x\",\"toolCallError\":" + value + "}",
            ToolCallResult.class);

    assertThat(result.error()).isTrue();
    assertThat(result.properties()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"false", "\"false\"", "\"False\"", "\" false \"", "0", "null"})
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

    assertThat(result.properties()).isEqualTo(Map.of("custom", "value"));
  }

  @Test
  void withMissingValuesFromWritesOneToolCallErrorKeyWhenThisResultIsFlaggedAndTheInputHoldsAValue()
      throws Exception {
    ToolCallResult input =
        ToolCallResult.builder().id("call-1").properties(Map.of("toolCallError", "boom")).build();
    ToolCallResult result = ToolCallResult.builder().id("call-1").error(true).build();

    ToolCallResult merged = result.withMissingValuesFrom(input);

    assertThat(merged.error()).isTrue();
    assertThat(merged.properties()).isEmpty();
    JSONAssert.assertEquals(
        "{\"id\":\"call-1\",\"toolCallError\":true}",
        objectMapper.writeValueAsString(merged),
        JSONCompareMode.STRICT);
  }

  @Test
  void withMissingValuesFromWritesOneToolCallErrorKeyWhenTheInputIsFlaggedAndThisResultHoldsAValue()
      throws Exception {
    ToolCallResult input = ToolCallResult.builder().id("call-1").error(true).build();
    ToolCallResult result =
        ToolCallResult.builder().id("call-1").properties(Map.of("toolCallError", "boom")).build();

    ToolCallResult merged = result.withMissingValuesFrom(input);

    assertThat(merged.error()).isTrue();
    assertThat(merged.properties()).isEmpty();
    JSONAssert.assertEquals(
        "{\"id\":\"call-1\",\"toolCallError\":true}",
        objectMapper.writeValueAsString(merged),
        JSONCompareMode.STRICT);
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
  void aBuiltToolCallErrorEntryThatIsNoFlagStaysAndEqualsItsRoundTrip() throws Exception {
    ToolCallResult result =
        ToolCallResult.builder().id("call-1").properties(Map.of("toolCallError", "boom")).build();

    assertThat(result.error()).isFalse();
    assertThat(result.properties()).isEqualTo(Map.of("toolCallError", "boom"));
    assertThat(
            objectMapper.readValue(objectMapper.writeValueAsString(result), ToolCallResult.class))
        .isEqualTo(result);
  }
}
