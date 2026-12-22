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
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;

class ToolCallResultContentTest {

  private final ObjectMapper objectMapper = ConnectorsObjectMapperSupplier.getCopy();

  @Nested
  class From {

    @Test
    void liftsToolCallResultFieldsAndContent() {
      OffsetDateTime completedAt = OffsetDateTime.parse("2026-07-02T11:55:00.522622+02:00");
      ToolCallResult toolCallResult =
          ToolCallResult.builder()
              .id("call-1")
              .name("search")
              .elementId("search-element")
              .content("Found 3 items")
              .completedAt(completedAt)
              .error(true)
              .properties(Map.of("custom", "value"))
              .build();

      ToolCallResultContent result = ToolCallResultContent.from(toolCallResult);

      assertThat(result.id()).isEqualTo("call-1");
      assertThat(result.name()).isEqualTo("search");
      assertThat(result.elementId()).isEqualTo("search-element");
      assertThat(result.completedAt()).isEqualTo(completedAt);
      assertThat(result.error()).isTrue();
      assertThat(result.properties()).isEqualTo(Map.of("custom", "value"));
      assertThat(result.content()).containsExactly(TextContent.textContent("Found 3 items"));
    }
  }

  @Nested
  class ToolCallError {

    private final ToolCallResultContent unflagged =
        ToolCallResultContent.builder()
            .id("call-1")
            .content(List.of(TextContent.textContent("x")))
            .build();

    @Test
    void anUnflaggedResultWritesNoKeyAndAFlaggedResultRoundTrips() throws Exception {
      ToolCallResultContent flagged = unflagged.withError(true);

      String flaggedJson = objectMapper.writeValueAsString(flagged);

      JSONAssert.assertEquals(
          "{\"id\":\"call-1\",\"content\":[{\"type\":\"text\",\"text\":\"x\"}]}",
          objectMapper.writeValueAsString(unflagged),
          JSONCompareMode.STRICT);
      JSONAssert.assertEquals(
          "{\"id\":\"call-1\",\"content\":[{\"type\":\"text\",\"text\":\"x\"}],"
              + "\"toolCallError\":true}",
          flaggedJson,
          JSONCompareMode.STRICT);
      assertThat(objectMapper.readValue(flaggedJson, ToolCallResultContent.class))
          .isEqualTo(flagged);
    }

    @Test
    void theKeyBindsToTheFlagAndNotToTheProperties() throws Exception {
      String json =
          """
          {"id": "call-1", "content": [{"type": "text", "text": "x"}], "toolCallError": true}
          """;

      ToolCallResultContent result = objectMapper.readValue(json, ToolCallResultContent.class);

      assertThat(result.error()).isTrue();
      assertThat(result.properties()).isEmpty();
    }

    @Test
    void theErrorKeyBindsToThePropertiesAndNotToTheFlag() throws Exception {
      String json =
          """
          {"id": "call-1", "content": [{"type": "text", "text": "x"}], "error": true}
          """;

      ToolCallResultContent result = objectMapper.readValue(json, ToolCallResultContent.class);

      assertThat(result.error()).isFalse();
      assertThat(result.properties()).isEqualTo(Map.of("error", true));
    }

    @ParameterizedTest
    @ValueSource(
        strings = {"\"boom\"", "\"yes\"", "\"1\"", "\"\"", "{\"a\":1}", "1.5", "[true]", "[1,2]"})
    void aValueThatIsNoFlagIsDropped(String value) throws Exception {
      ToolCallResultContent result =
          objectMapper.readValue(jsonWith(value), ToolCallResultContent.class);

      assertThat(result.error()).isFalse();
      assertThat(result.properties()).isEmpty();
      JSONAssert.assertEquals(
          "{\"id\":\"call-1\",\"content\":[{\"type\":\"text\",\"text\":\"x\"}]}",
          objectMapper.writeValueAsString(result),
          JSONCompareMode.STRICT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "\"true\"", "\"TRUE\"", "\" true \"", "1", "2"})
    void aValueThatReadsAsTrueFlagsTheResult(String value) throws Exception {
      ToolCallResultContent result =
          objectMapper.readValue(jsonWith(value), ToolCallResultContent.class);

      assertThat(result.error()).isTrue();
      assertThat(result.properties()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "\"false\"", "\"False\"", "\" false \"", "0", "null"})
    void aValueThatReadsAsFalseLeavesTheResultUnflagged(String value) throws Exception {
      ToolCallResultContent result =
          objectMapper.readValue(jsonWith(value), ToolCallResultContent.class);

      assertThat(result.error()).isFalse();
      assertThat(result.properties()).isEmpty();
    }

    @Test
    void aFlaggedResultDropsTheToolCallErrorEntryOfItsProperties() {
      ToolCallResultContent result =
          unflagged
              .withError(true)
              .withProperties(Map.of("toolCallError", "boom", "custom", "value"));

      assertThat(result.error()).isTrue();
      assertThat(result.properties()).isEqualTo(Map.of("custom", "value"));
    }

    @Test
    void aFlaggedResultStaysFlaggedWhenTheToolCallErrorEntryReadsAsFalse() {
      ToolCallResultContent result =
          unflagged.withError(true).withProperties(Map.of("toolCallError", false));

      assertThat(result.error()).isTrue();
      assertThat(result.properties()).isEmpty();
    }

    @Test
    void fromCarriesTheFlagOfTheResult() {
      ToolCallResult result =
          ToolCallResult.builder()
              .id("call-1")
              .content("x")
              .properties(Map.of("toolCallError", "true"))
              .build();

      ToolCallResultContent lifted = ToolCallResultContent.from(result);

      assertThat(lifted.error()).isTrue();
      assertThat(lifted.properties()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "\"true\"", "1"})
    void aBuiltEntryThatReadsAsTrueFlagsTheResultAndEqualsItsRoundTrip(String value)
        throws Exception {
      Object entry = objectMapper.readValue(value, Object.class);

      ToolCallResultContent result =
          ToolCallResultContent.builder()
              .id("call-1")
              .content(List.of())
              .properties(Map.of("toolCallError", entry))
              .build();

      assertThat(result.error()).isTrue();
      assertThat(result.properties()).isEmpty();
      assertThat(
              objectMapper.readValue(
                  objectMapper.writeValueAsString(result), ToolCallResultContent.class))
          .isEqualTo(result);
    }

    @Test
    void aBuiltEntryThatReadsAsFalseIsDroppedAndEqualsItsRoundTrip() throws Exception {
      ToolCallResultContent result =
          ToolCallResultContent.builder()
              .id("call-1")
              .content(List.of())
              .properties(Map.of("toolCallError", "false"))
              .build();

      assertThat(result.error()).isFalse();
      assertThat(result.properties()).isEmpty();
      assertThat(
              objectMapper.readValue(
                  objectMapper.writeValueAsString(result), ToolCallResultContent.class))
          .isEqualTo(result);
    }

    @Test
    void aBuiltEntryThatIsNoFlagIsDroppedAndEqualsItsRoundTrip() throws Exception {
      ToolCallResultContent result =
          ToolCallResultContent.builder()
              .id("call-1")
              .content(List.of())
              .properties(Map.of("toolCallError", "boom"))
              .build();

      assertThat(result.error()).isFalse();
      assertThat(result.properties()).isEmpty();
      assertThat(
              objectMapper.readValue(
                  objectMapper.writeValueAsString(result), ToolCallResultContent.class))
          .isEqualTo(result);
    }

    private static String jsonWith(String value) {
      return "{\"id\":\"call-1\",\"content\":[{\"type\":\"text\",\"text\":\"x\"}],"
          + "\"toolCallError\":"
          + value
          + "}";
    }
  }

  @Nested
  class NullValues {

    private final List<Content> content = List.of(TextContent.textContent("x"));

    @Test
    void aTopLevelKeyWithANullValueIsKeptInTheProperties() throws Exception {
      ToolCallResultContent result =
          objectMapper.readValue(
              """
              {"id": "call-1", "content": [{"type": "text", "text": "x"}], "extra": null}
              """,
              ToolCallResultContent.class);

      assertThat(result.properties()).containsOnlyKeys("extra").containsEntry("extra", null);
    }

    @Test
    void aNullValueIsKeptNextToOtherUnknownKeys() throws Exception {
      ToolCallResultContent result =
          objectMapper.readValue(
              """
              {"id": "call-1", "content": [], "extra": null, "interrupted": true, "custom": "value"}
              """,
              ToolCallResultContent.class);

      assertThat(result.properties())
          .containsOnlyKeys("extra", "interrupted", "custom")
          .containsEntry("extra", null)
          .containsEntry("interrupted", true)
          .containsEntry("custom", "value");
    }

    @Test
    void aNullValueIsKeptNextToAToolCallError() throws Exception {
      ToolCallResultContent result =
          objectMapper.readValue(
              """
              {"id": "call-1", "content": [], "toolCallError": true, "extra": null}
              """,
              ToolCallResultContent.class);

      assertThat(result.error()).isTrue();
      assertThat(result.properties()).containsOnlyKeys("extra").containsEntry("extra", null);
    }

    @Test
    void aNullValueIsKeptNextToAToolCallErrorThatIsNoFlag() throws Exception {
      ToolCallResultContent result =
          objectMapper.readValue(
              """
              {"id": "call-1", "content": [], "toolCallError": "boom", "extra": null}
              """,
              ToolCallResultContent.class);

      assertThat(result.error()).isFalse();
      assertThat(result.properties()).containsOnlyKeys("extra").containsEntry("extra", null);
    }

    @Test
    void aNullToolCallErrorLeavesTheResultUnflaggedAndIsNotKept() throws Exception {
      ToolCallResultContent result =
          objectMapper.readValue(
              """
              {"id": "call-1", "content": [], "toolCallError": null, "extra": null}
              """,
              ToolCallResultContent.class);

      assertThat(result.error()).isFalse();
      assertThat(result.properties()).containsOnlyKeys("extra").containsEntry("extra", null);
    }

    @Test
    void theBuilderKeepsANullValueInTheProperties() {
      var builder = ToolCallResultContent.builder().id("call-1").content(content);

      ToolCallResultContent result = builder.properties(nullEntry("extra")).build();

      assertThat(result.properties()).containsOnlyKeys("extra").containsEntry("extra", null);
      assertThat(builder.properties()).containsOnlyKeys("extra").containsEntry("extra", null);
    }

    @Test
    void aBuiltToolCallErrorEntryWithANullEntryKeepsTheNullEntry() {
      var properties = new HashMap<String, Object>();
      properties.put("toolCallError", true);
      properties.put("extra", null);

      ToolCallResultContent result =
          ToolCallResultContent.builder()
              .id("call-1")
              .content(content)
              .properties(properties)
              .build();

      assertThat(result.error()).isTrue();
      assertThat(result.properties()).containsOnlyKeys("extra").containsEntry("extra", null);
    }

    @Test
    void theWithMethodsKeepANullValueInTheProperties() {
      ToolCallResultContent result =
          ToolCallResultContent.builder()
              .id("call-1")
              .content(content)
              .properties(nullEntry("extra"))
              .build();

      assertThat(result.withName("search").properties()).containsEntry("extra", null);
      assertThat(result.withError(true).properties()).containsEntry("extra", null);
      assertThat(result.with().build()).isEqualTo(result);
      assertThat(result.with(builder -> builder.name("search")).properties())
          .containsEntry("extra", null);
      assertThat(
              ToolCallResultContent.builder()
                  .id("call-1")
                  .content(content)
                  .build()
                  .withProperties(nullEntry("extra"))
                  .properties())
          .containsOnlyKeys("extra")
          .containsEntry("extra", null);
    }

    @Test
    void fromKeepsANullValueOfTheResult() {
      ToolCallResult toolCallResult =
          ToolCallResult.builder().id("call-1").content("x").properties(nullEntry("extra")).build();

      ToolCallResultContent result = ToolCallResultContent.from(toolCallResult);

      assertThat(result.properties()).containsOnlyKeys("extra").containsEntry("extra", null);
    }

    @Test
    void thePropertiesStayUnmodifiable() {
      ToolCallResultContent result =
          ToolCallResultContent.builder()
              .id("call-1")
              .content(content)
              .properties(nullEntry("extra"))
              .build();

      assertThatThrownBy(() -> result.properties().put("other", "value"))
          .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void aNullValueRoundTripsToTheSameResult() throws Exception {
      ToolCallResultContent original =
          ToolCallResultContent.builder()
              .id("call-1")
              .content(content)
              .properties(nullEntry("extra"))
              .build();

      ToolCallResultContent roundTripped =
          objectMapper.readValue(
              objectMapper.writeValueAsString(original), ToolCallResultContent.class);

      assertThat(roundTripped).isEqualTo(original);
    }

    @Test
    void aNullValueIsWrittenAsANullField() throws Exception {
      ToolCallResultContent result =
          ToolCallResultContent.builder()
              .id("call-1")
              .content(content)
              .properties(nullEntry("extra"))
              .build();

      JSONAssert.assertEquals(
          """
          {"id": "call-1", "content": [{"type": "text", "text": "x"}], "extra": null}
          """,
          objectMapper.writeValueAsString(result),
          JSONCompareMode.STRICT);
    }

    private static Map<String, Object> nullEntry(String key) {
      return Collections.singletonMap(key, null);
    }
  }

  @Nested
  class ForRejectedToolCall {

    @Test
    void theRejectionIsTheContent() {
      OffsetDateTime completedAt = OffsetDateTime.parse("2026-07-02T11:55:00.522622+02:00");
      ToolCall toolCall =
          new ToolCall("call-1", "acme_unknown", Map.of())
              .withRejection("The tool 'acme_unknown' does not exist.");

      assertThat(ToolCallResultContent.forRejectedToolCall(toolCall, completedAt))
          .isEqualTo(
              ToolCallResultContent.builder()
                  .id("call-1")
                  .name("acme_unknown")
                  .content(
                      List.of(TextContent.textContent("The tool 'acme_unknown' does not exist.")))
                  .completedAt(completedAt)
                  .error(true)
                  .build());
    }

    @Test
    void aCallWithoutRejectionIsNotAccepted() {
      ToolCall toolCall = new ToolCall("call-1", "search", Map.of());

      assertThatThrownBy(() ->
              ToolCallResultContent.forRejectedToolCall(
                  toolCall, OffsetDateTime.now(ZoneId.systemDefault())))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("The tool call 'call-1' is not rejected");
    }
  }

  @Nested
  class JacksonRoundTrip {

    @Test
    void newFormatContentRoundTrips() throws Exception {
      ToolCallResultContent original =
          ToolCallResultContent.builder()
              .id("call-1")
              .name("search")
              .content(List.of(TextContent.textContent("hi")))
              .build();

      String json = objectMapper.writeValueAsString(original);
      ToolCallResultContent deserialized =
          objectMapper.readValue(json, ToolCallResultContent.class);

      assertThat(deserialized).isEqualTo(original);
    }

    @Test
    void unknownTopLevelPropertyIsPreservedWhenContentIsCurrentShape() throws Exception {
      // the @JsonAnySetter mechanism for flattened 8.9 top-level properties (e.g. interrupted)
      // is independent of the content shape and must keep working once content is current-shape
      String json =
          """
          {
            "id": "call-1",
            "name": "search",
            "content": [{"type": "text", "text": "x"}],
            "interrupted": true
          }
          """;

      ToolCallResultContent deserialized =
          objectMapper.readValue(json, ToolCallResultContent.class);

      assertThat(deserialized.id()).isEqualTo("call-1");
      assertThat(deserialized.name()).isEqualTo("search");
      assertThat(deserialized.properties()).containsEntry("interrupted", true);
      assertThat(deserialized.content()).containsExactly(TextContent.textContent("x"));
    }

    @Test
    void legacyFlatContentFailsToDeserializeDirectly() {
      // ToolCallResultContent's own `content` field only binds the current structured shape now
      // (see AgentContextSchemaMigrationTest for the lift-on-read coverage of legacy shapes); a
      // legacy flat value reaching this type un-upcasted is the intended safety net firing loud
      String json = "{\"id\": \"call-1\", \"name\": \"search\", \"content\": \"x\"}";

      assertThatThrownBy(() -> objectMapper.readValue(json, ToolCallResultContent.class))
          .isInstanceOf(MismatchedInputException.class);
    }

    @Test
    void completedAtRoundTrips() throws Exception {
      OffsetDateTime completedAt = OffsetDateTime.parse("2026-07-02T11:55:00.522622+02:00");
      ToolCallResultContent original =
          ToolCallResultContent.builder()
              .id("call-1")
              .content(List.of(TextContent.textContent("done")))
              .completedAt(completedAt)
              .build();

      String json = objectMapper.writeValueAsString(original);
      ToolCallResultContent deserialized =
          objectMapper.readValue(json, ToolCallResultContent.class);

      assertThat(deserialized.completedAt()).isEqualTo(completedAt);
    }
  }
}
