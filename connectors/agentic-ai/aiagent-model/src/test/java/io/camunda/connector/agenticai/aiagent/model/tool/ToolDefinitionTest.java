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
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ToolDefinitionTest {

  private final ObjectMapper objectMapper = ConnectorsObjectMapperSupplier.getCopy();

  @Test
  void aProcessDefinitionIsSerializedWithoutKind() throws Exception {
    final var definition = new ToolDefinition("lookup", "Looks up", Map.of("type", "object"));

    final var json = objectMapper.writeValueAsString(definition);

    assertThat(json)
        .isEqualTo(
            "{\"name\":\"lookup\",\"description\":\"Looks up\",\"inputSchema\":{\"type\":\"object\"}}");
    assertThat(objectMapper.readValue(json, ToolDefinition.class)).isEqualTo(definition);
  }

  @Test
  void aRuntimeDefinitionIsSerializedWithKindAndRoundTrips() throws Exception {
    final var definition = ToolDefinition.runtime("lookup", "Looks up", Map.of("type", "object"));

    final var json = objectMapper.writeValueAsString(definition);

    assertThat(json).contains("\"kind\":\"runtime\"");
    assertThat(objectMapper.readValue(json, ToolDefinition.class)).isEqualTo(definition);
  }

  @Test
  void aGatewayDefinitionIsSerializedWithItsGatewayAndRoundTrips() throws Exception {
    final var definition =
        new ToolDefinition("MCP_files___read", null, Map.of("type", "object"))
            .withGateway("mcpClient", "files");

    final var json = objectMapper.writeValueAsString(definition);
    final var restored = objectMapper.readValue(json, ToolDefinition.class);

    assertThat(json)
        .isEqualTo(
            "{\"name\":\"MCP_files___read\",\"inputSchema\":{\"type\":\"object\"},\"metadata\":{\"gateway\":{\"type\":\"mcpClient\",\"elementId\":\"files\"}}}");
    assertThat(restored).isEqualTo(definition);
    assertThat(restored.gateway()).contains(new GatewayToolMetadata("mcpClient", "files"));
  }

  @Test
  void aDefinitionWithoutMetadataKeepsItsJsonAndHasNoGateway() throws Exception {
    final var withoutMetadata = new ToolDefinition("lookup", null, Map.of());
    final var withEmptyMetadata = withoutMetadata.withMetadata(Map.of());

    final var json = "{\"name\":\"lookup\",\"inputSchema\":{}}";
    assertThat(objectMapper.writeValueAsString(withoutMetadata)).isEqualTo(json);
    assertThat(objectMapper.writeValueAsString(withEmptyMetadata)).isEqualTo(json);
    assertThat(objectMapper.readValue(json, ToolDefinition.class).gateway()).isEmpty();
  }

  @Test
  void theGatewayKeepsTheOtherMetadata() {
    final var definition =
        new ToolDefinition("lookup", null, Map.of())
            .withMetadata(Map.of("other", "value"))
            .withGateway("mcpClient", "files");

    assertThat(definition.metadata()).containsEntry("other", "value").containsKey("gateway");
    assertThat(definition.gateway()).contains(new GatewayToolMetadata("mcpClient", "files"));
  }

  @Test
  void malformedGatewayMetadataFailsWithAMessageNamingTheToolAndTheField() {
    final var notAnObject =
        new ToolDefinition("lookup", null, Map.of()).withMetadata(Map.of("gateway", "files"));
    final var noElementId =
        new ToolDefinition("lookup", null, Map.of())
            .withMetadata(Map.of("gateway", Map.of("type", "mcpClient")));

    assertThatThrownBy(notAnObject::gateway)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("'lookup'")
        .hasMessageContaining("not an object");
    assertThatThrownBy(noElementId::gateway)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("'lookup'")
        .hasMessageContaining("'elementId'");
  }

  @Test
  void jsonWithoutKindReadsAsProcess() throws Exception {
    final var json = "{\"name\": \"lookup\", \"inputSchema\": {}}";

    assertThat(objectMapper.readValue(json, ToolDefinition.class).kind())
        .isEqualTo(ToolKind.PROCESS);
  }

  @Test
  void theBuilderAndTheConstructorDefaultToProcess() {
    assertThat(ToolDefinition.builder().name("n").inputSchema(Map.of()).build().kind())
        .isEqualTo(ToolKind.PROCESS);
    assertThat(new ToolDefinition("n", null, Map.of()).kind()).isEqualTo(ToolKind.PROCESS);
    assertThat(ToolDefinition.runtime("n", null, Map.of()).kind()).isEqualTo(ToolKind.RUNTIME);
  }

  private static final Map<String, Object> HANDLE_SCHEMA =
      Map.of(
          "type",
          "object",
          "properties",
          Map.of(
              "type", Map.of("type", "string", "enum", List.of("camunda.agenticai.documentHandle")),
              "id", Map.of("type", "string")),
          "required",
          List.of("type", "id"));

  @Test
  void roundTripsDocumentParametersWithTheHandleSchema() throws Exception {
    final var toolDefinition =
        ToolDefinition.builder()
            .name("tool")
            .inputSchema(
                Map.of(
                    "type",
                    "object",
                    "properties",
                    Map.of(
                        "doc",
                        HANDLE_SCHEMA,
                        "docs",
                        Map.of("type", "array", "items", HANDLE_SCHEMA))))
            .build();

    final var json = objectMapper.writeValueAsString(toolDefinition);
    final var restored = objectMapper.readValue(json, ToolDefinition.class);

    final var handle =
        """
        {
          "type": "object",
          "properties": {
            "type": {"type": "string", "enum": ["camunda.agenticai.documentHandle"]},
            "id": {"type": "string"}
          },
          "required": ["type", "id"]
        }
        """;
    assertThat(objectMapper.readTree(json))
        .isEqualTo(
            objectMapper.readTree(
                """
                {
                  "name": "tool",
                  "inputSchema": {
                    "type": "object",
                    "properties": {
                      "doc": %s,
                      "docs": {"type": "array", "items": %s}
                    }
                  }
                }
                """
                    .formatted(handle, handle)));
    assertThat(restored).isEqualTo(toolDefinition);
    assertThat(restored.documentParameters())
        .containsExactlyInAnyOrder(
            new DocumentParameter(List.of(new DocumentParameter.Step.Property("doc"))),
            new DocumentParameter(
                List.of(
                    new DocumentParameter.Step.Property("docs"),
                    new DocumentParameter.Step.Items())));
  }
}
