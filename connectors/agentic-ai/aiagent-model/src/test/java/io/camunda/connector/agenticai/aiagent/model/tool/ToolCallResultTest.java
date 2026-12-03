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
    assertThat(result.isToolCallError()).isFalse();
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
  void withMissingValuesFromTakesCompletedAtAndPropertiesOfTheInputWhenThisResultHasNone() {
    // given
    OffsetDateTime completedAt = OffsetDateTime.parse("2026-07-02T11:55:00.522622+02:00");
    ToolCallResult input =
        ToolCallResult.builder()
            .id("call-1")
            .name("gateway")
            .elementId("gatewayElement")
            .content("raw result")
            .completedAt(completedAt)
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
}
