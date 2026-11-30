/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.message.content;

import static io.camunda.connector.agenticai.common.test.TestNulls.castToNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;

class ReasoningContentTest {

  private final ObjectMapper objectMapper = new ObjectMapper();

  @Test
  void rejectsNullPayload() {
    assertThatThrownBy(() -> new ReasoningContent("anthropic", castToNonNull(null), null, null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Payload cannot be null");
  }

  @Test
  void roundTripsOpaqueProviderPayload() throws Exception {
    final var payload =
        Map.of(
            "signature", "abc123", "nested", Map.of("thinking", "some internal reasoning trace"));
    final var reasoningContent =
        new ReasoningContent(
            "anthropic", payload, "some internal reasoning trace", Map.of("foo", "bar"));

    final var serialized = objectMapper.writeValueAsString(reasoningContent);

    JSONAssert.assertEquals(
        """
        {
          "type": "reasoning",
          "provider": "anthropic",
          "payload": {
            "signature": "abc123",
            "nested": {
              "thinking": "some internal reasoning trace"
            }
          },
          "text": "some internal reasoning trace",
          "metadata": {
            "foo": "bar"
          }
        }
        """,
        serialized,
        JSONCompareMode.STRICT);

    final var deserialized = objectMapper.readValue(serialized, ReasoningContent.class);
    assertThat(deserialized).isEqualTo(reasoningContent);
  }

  @Test
  void omitsMetadataWhenNullOrEmpty() throws Exception {
    final var nullMetadata =
        new ReasoningContent("anthropic", Map.of("signature", "abc123"), null, null);
    final var emptyMetadata =
        new ReasoningContent("anthropic", Map.of("signature", "abc123"), null, Map.of());

    final var expected =
        """
        {
          "type": "reasoning",
          "provider": "anthropic",
          "payload": {
            "signature": "abc123"
          }
        }
        """;

    JSONAssert.assertEquals(
        expected, objectMapper.writeValueAsString(nullMetadata), JSONCompareMode.STRICT);
    JSONAssert.assertEquals(
        expected, objectMapper.writeValueAsString(emptyMetadata), JSONCompareMode.STRICT);
  }

  @Test
  void omitsTextWhenNull() throws Exception {
    final var withoutText =
        new ReasoningContent("anthropic", Map.of("type", "redacted_thinking"), null, null);

    JSONAssert.assertEquals(
        """
        {
          "type": "reasoning",
          "provider": "anthropic",
          "payload": {
            "type": "redacted_thinking"
          }
        }
        """,
        objectMapper.writeValueAsString(withoutText),
        JSONCompareMode.STRICT);
  }
}
