/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model;

import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TEST_CHAT_MODEL;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TEST_SYSTEM_PROMPT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.agenticai.aiagent.model.request.DocumentsConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.PromptConfiguration.UserPromptConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.ResponseConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.ResponseFormatConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.ResponseFormatConfiguration.JsonResponseFormatConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.ResponseFormatConfiguration.TextResponseFormatConfiguration;
import io.camunda.connector.agenticai.aiagent.request.AgentTaskResponseConfiguration;
import io.camunda.connector.api.error.ConnectorException;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class AgentConfigurationFromContextDataTest {

  private static final UserPromptConfiguration USER_PROMPT =
      new UserPromptConfiguration("user prompt", List.of());

  private static AgentConfiguration fromContextData(@Nullable ResponseConfiguration response) {
    return AgentConfiguration.fromContextData(
        TEST_CHAT_MODEL,
        TEST_SYSTEM_PROMPT,
        USER_PROMPT,
        DocumentsConfiguration.REFERENCES_OFF,
        null,
        null,
        null,
        response);
  }

  private static ResponseConfiguration response(ResponseFormatConfiguration format) {
    return new AgentTaskResponseConfiguration(format, null);
  }

  @Test
  void buildsTheConfigurationFromTheContextDataWithoutToolDefinitions() {
    final var response =
        response(
            new JsonResponseFormatConfiguration(
                Map.of("type", "string"), JsonResponseFormatConfiguration.DEFAULT_SCHEMA_NAME));

    assertThat(fromContextData(response))
        .isEqualTo(
            new AgentConfiguration(
                TEST_CHAT_MODEL,
                TEST_SYSTEM_PROMPT,
                USER_PROMPT,
                DocumentsConfiguration.REFERENCES_OFF,
                null,
                null,
                null,
                response,
                List.of()));
  }

  @Test
  void failsOnAResponseSchemaOverTheSizeLimit() {
    final var response =
        response(
            new JsonResponseFormatConfiguration(
                Map.of("type", "string", "description", "a".repeat(262_144)),
                JsonResponseFormatConfiguration.DEFAULT_SCHEMA_NAME));

    assertThatThrownBy(() -> fromContextData(response))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e -> {
              assertThat(e.getErrorCode()).isEqualTo("RESPONSE_SCHEMA_INVALID");
              assertThat(e.getMessage())
                  .isEqualTo(
                      "The response JSON schema is larger than the limit of 262144 bytes as JSON. Reduce the size of the schema.");
            });
  }

  @Test
  void failsOnAResponseSchemaOverTheDepthLimit() {
    Map<String, Object> schema = Map.of("type", "string");
    for (int level = 1; level < 65; level++) {
      schema = Map.of("type", "array", "items", schema);
    }
    final var response =
        response(
            new JsonResponseFormatConfiguration(
                schema, JsonResponseFormatConfiguration.DEFAULT_SCHEMA_NAME));

    assertThatThrownBy(() -> fromContextData(response))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e -> {
              assertThat(e.getErrorCode()).isEqualTo("RESPONSE_SCHEMA_INVALID");
              assertThat(e.getMessage())
                  .isEqualTo(
                      "The response JSON schema is nested deeper than 64 levels. Reduce the nesting of the schema.");
            });
  }

  @Test
  void acceptsAResponseSchemaAtTheSizeLimit() {
    final var overhead = "{\"type\":\"string\",\"description\":\"\"}".length();
    final var response =
        response(
            new JsonResponseFormatConfiguration(
                Map.of("type", "string", "description", "a".repeat(262_144 - overhead)),
                JsonResponseFormatConfiguration.DEFAULT_SCHEMA_NAME));

    assertThatCode(() -> fromContextData(response)).doesNotThrowAnyException();
  }

  @Test
  void acceptsAJsonResponseFormatWithoutASchema() {
    assertThatCode(() ->
            fromContextData(
                response(
                    new JsonResponseFormatConfiguration(
                        null, JsonResponseFormatConfiguration.DEFAULT_SCHEMA_NAME))))
        .doesNotThrowAnyException();
  }

  @Test
  void acceptsATextResponseFormat() {
    assertThatCode(() -> fromContextData(response(new TextResponseFormatConfiguration(null))))
        .doesNotThrowAnyException();
  }

  @Test
  void acceptsNoResponseConfiguration() {
    assertThatCode(() -> fromContextData(null)).doesNotThrowAnyException();
  }
}
