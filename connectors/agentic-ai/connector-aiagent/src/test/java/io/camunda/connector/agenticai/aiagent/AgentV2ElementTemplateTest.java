/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class AgentV2ElementTemplateTest {

  private static final String ELEMENT_KIND_TAG = "^AI Agent (Task|Sub-process): ";

  @ParameterizedTest
  @ValueSource(
      strings = {
        "agenticai-ai-agent-task.v2.json",
        "agenticai-ai-agent-subprocess.v2.json",
        "hybrid/agenticai-ai-agent-task.v2-hybrid.json",
        "hybrid/agenticai-ai-agent-subprocess.v2-hybrid.json"
      })
  void exposesOptionalVertexEndpointWithoutADefault(String file) throws IOException {
    final var endpoint =
        named(
            template(file).get("properties"),
            "id",
            "provider.googleGemini.backend.googleVertexAi.endpoint");
    assertThat(endpoint.get("type").asText()).isEqualTo("String");
    assertThat(endpoint.get("feel").asText()).isEqualTo("optional");
    assertThat(endpoint.get("optional").asBoolean()).isTrue();
    assertThat(endpoint.has("value")).isFalse();
    assertThat(endpoint.get("binding"))
        .isEqualTo(
            JsonNodeFactory.instance
                .objectNode()
                .put("name", "provider.googleGemini.backend.googleVertexAi.endpoint")
                .put("type", "zeebe:input"));
    assertThat(endpoint.get("condition"))
        .isEqualTo(
            ConnectorsObjectMapperSupplier.getCopy()
                .readTree(
                    """
                    {
                      "allMatch": [
                        {
                          "property": "provider.googleGemini.backend.type",
                          "equals": "google-vertex-ai",
                          "type": "simple"
                        },
                        {
                          "property": "provider.type",
                          "equals": "google-gemini",
                          "type": "simple"
                        }
                      ]
                    }
                    """));
    assertThat(template(file).path("metadata").path("migratesFrom").findParents("to"))
        .filteredOn(rule ->
            rule.path("to")
                .asText()
                .equals("provider.googleGemini.backend.googleVertexAi.endpoint"))
        .singleElement()
        .isEqualTo(
            JsonNodeFactory.instance
                .objectNode()
                .put("from", "provider.googleVertexAi.endpoint")
                .put("to", "provider.googleGemini.backend.googleVertexAi.endpoint"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "agenticai-ai-agent-task.v2.json",
        "agenticai-ai-agent-subprocess.v2.json",
        "hybrid/agenticai-ai-agent-task.v2-hybrid.json",
        "hybrid/agenticai-ai-agent-subprocess.v2-hybrid.json"
      })
  void providerStepsAndPresets(String file) throws IOException {
    final var template = withoutElementKindTags(template(file));
    final var task = withoutElementKindTags(template("agenticai-ai-agent-task.v2.json"));
    assertThat(template.get("steps")).isEqualTo(task.get("steps"));
    assertThat(template.get("presets")).isEqualTo(task.get("presets"));
    final var providerNames =
        List.of(
            "Anthropic",
            "AWS Bedrock Converse",
            "OpenAI",
            "OpenAI compatible",
            "Google Gemini",
            "Mistral AI",
            "Custom Implementation (Self-Managed/Hybrid only)");
    assertThat(template.get("steps")).hasSize(providerNames.size());
    for (int i = 0; i < providerNames.size(); i++) {
      assertThat(template.get("steps").get(i).get("name").asText()).isEqualTo(providerNames.get(i));
    }
    assertThat(template.get("presets")).hasSize(16);

    for (var entry :
        Map.of(
                "Anthropic",
                List.of(
                    "provider.anthropic.backend.type",
                    "Anthropic API",
                    "AWS Bedrock Mantle",
                    "Microsoft Foundry (Azure)",
                    "Anthropic custom / compatible endpoint"),
                "OpenAI",
                List.of(
                    "provider.openai.backend.type",
                    "OpenAI API",
                    "Microsoft Foundry (Azure)",
                    "OpenAI custom / compatible endpoint"),
                "Google Gemini",
                List.of(
                    "provider.googleGemini.backend.type",
                    "Google Gemini API",
                    "Enterprise Agent Platform (Vertex AI)"),
                "Mistral AI",
                List.of(
                    "provider.mistral.backend.type",
                    "Mistral API",
                    "Mistral custom / compatible endpoint"))
            .entrySet()) {
      final var group = named(template.get("steps"), "name", entry.getKey());
      assertThat(group.has("keywords")).isFalse();
      assertThat(group.has("presetId")).isFalse();
      final var backendKey = entry.getValue().getFirst();
      assertThat(group.get("steps").findValuesAsText("name"))
          .containsExactlyElementsOf(entry.getValue().subList(1, entry.getValue().size()));
      final var backend = named(template.get("properties"), "id", backendKey);
      final var choices = backend.get("choices");
      for (int i = 0; i < choices.size(); i++) {
        final var leaf = group.get("steps").get(i);
        final var preset = preset(template, leaf.get("presetId").asText());
        assertThat(preset.get(backendKey)).isEqualTo(choices.get(i).get("value"));
        assertThat(preset.get("provider.type")).isEqualTo(backend.get("condition").get("equals"));
        assertThat(leaf.has("description")).isFalse();
        assertThat(leaf.get("keywords")).isNotEmpty();
      }
    }

    for (var entry :
        Map.of("ollama", "http://localhost:11434/v1", "lmstudio", "http://localhost:1234/v1")
            .entrySet()) {
      assertThat(preset(template, "type_openai_type_custom_" + entry.getKey()))
          .isEqualTo(
              JsonNodeFactory.instance
                  .objectNode()
                  .put("provider.type", "openai")
                  .put("provider.openai.backend.type", "custom")
                  .put("provider.openai.api.type", "completions")
                  .put("provider.openai.backend.custom.endpoint", entry.getValue())
                  .put("provider.openai.backend.custom.authentication.type", "none"));
    }
    assertThat(preset(template, "type_openai_type_custom_camunda"))
        .isEqualTo(
            JsonNodeFactory.instance
                .objectNode()
                .put("provider.type", "openai")
                .put("provider.openai.backend.type", "custom")
                .put("provider.openai.api.type", "completions")
                .put(
                    "provider.openai.backend.custom.endpoint",
                    "=camunda.secrets.CAMUNDA_PROVIDED_LLM_API_ENDPOINT")
                .put("provider.openai.backend.custom.authentication.type", "apiKey")
                .put(
                    "provider.openai.backend.custom.authentication.apiKey",
                    "=camunda.secrets.CAMUNDA_PROVIDED_LLM_API_KEY")
                .put(
                    "provider.openai.model.model",
                    "=camunda.secrets.CAMUNDA_PROVIDED_LLM_DEFAULT_MODEL"));
    final var steps = template.get("steps");
    final var compatible = named(steps, "name", "OpenAI compatible");
    assertThat(compatible.has("presetId")).isFalse();
    assertThat(compatible.has("keywords")).isFalse();
    assertThat(compatible.get("description").asText())
        .isEqualTo("Models like Ollama, LM Studio, and Camunda-provided LLM.");
    assertThat(compatible.get("steps").findValuesAsText("name"))
        .containsExactly("Ollama", "LM Studio", "Camunda-provided LLM (SaaS only)");
    assertThat(named(compatible.get("steps"), "name", "Ollama").get("presetId").asText())
        .isEqualTo("type_openai_type_custom_ollama");
    assertThat(named(compatible.get("steps"), "name", "LM Studio").get("presetId").asText())
        .isEqualTo("type_openai_type_custom_lmstudio");
    assertThat(
            named(compatible.get("steps"), "name", "Camunda-provided LLM (SaaS only)")
                .get("presetId")
                .asText())
        .isEqualTo("type_openai_type_custom_camunda");
    assertThat(
            named(compatible.get("steps"), "name", "Camunda-provided LLM (SaaS only)")
                .get("description")
                .asText())
        .isEqualTo("Only on select plans.");
    assertThat(preset(template, "type_bedrock").get("provider.type").asText()).isEqualTo("bedrock");
    assertThat(preset(template, "type_custom").get("provider.type").asText()).isEqualTo("custom");
  }

  @ParameterizedTest
  @CsvSource({
    "agenticai-ai-agent-task.v2.json,'AI Agent Task: '",
    "hybrid/agenticai-ai-agent-task.v2-hybrid.json,'AI Agent Task: '",
    "agenticai-ai-agent-subprocess.v2.json,'AI Agent Sub-process: '",
    "hybrid/agenticai-ai-agent-subprocess.v2-hybrid.json,'AI Agent Sub-process: '"
  })
  void providerStepNamesStartWithElementKind(String file, String kindTag) throws IOException {
    final var leafNames =
        template(file).get("steps").findParents("presetId").stream()
            .map(leaf -> leaf.get("name").asText())
            .toList();
    assertThat(leafNames).isNotEmpty().allSatisfy(name -> assertThat(name).startsWith(kindTag));
  }

  @ParameterizedTest
  @CsvSource({
    "agenticai-ai-agent-task.v2.json,ai-agent-task.v2.migrates-from.json,io.camunda.connectors.agenticai.aiagent.v1",
    "hybrid/agenticai-ai-agent-task.v2-hybrid.json,ai-agent-task.v2-hybrid.migrates-from.json,io.camunda.connectors.agenticai.aiagent.v1-hybrid",
    "agenticai-ai-agent-subprocess.v2.json,ai-agent-subprocess.v2.migrates-from.json,io.camunda.connectors.agenticai.aiagent.jobworker.v1",
    "hybrid/agenticai-ai-agent-subprocess.v2-hybrid.json,ai-agent-subprocess.v2-hybrid.migrates-from.json,io.camunda.connectors.agenticai.aiagent.jobworker.v1-hybrid"
  })
  void migratesFromRecipe(String file, String recipeFile, String sourceTemplateId)
      throws IOException {
    final var recipe =
        (ObjectNode)
            ConnectorsObjectMapperSupplier.getCopy()
                .readTree(Path.of("element-template-overrides", recipeFile).toFile());
    assertThat(recipe.has("$schema")).isTrue();
    recipe.remove("$schema");
    final var migratesFrom = template(file).path("metadata").path("migratesFrom");
    assertThat(migratesFrom).isEqualTo(recipe);
    assertThat(migratesFrom.has("$schema")).isFalse();
    final var sources = migratesFrom.get("sources");
    assertThat(sources).hasSize(2);
    assertThat(sources.get(0).get("sourceTemplateId").asText()).isEqualTo(sourceTemplateId);
    assertThat(sources.get(1).get("sourceTemplateId").asText())
        .isEqualTo(template(file).get("id").asText());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "agenticai-ai-agent-task.v2.json",
        "hybrid/agenticai-ai-agent-task.v2-hybrid.json",
        "agenticai-ai-agent-subprocess.v2.json",
        "hybrid/agenticai-ai-agent-subprocess.v2-hybrid.json"
      })
  void turnsDocumentReferencesOffForEveryUpdatedElement(String file) throws IOException {
    for (JsonNode source : template(file).path("metadata").path("migratesFrom").get("sources")) {
      final var entries = source.get("paths").findParents("to");
      assertThat(entries)
          .filteredOn(entry -> entry.get("to").asText().equals("data.documents.references"))
          .singleElement()
          .satisfies(entry -> {
            assertThat(entry.get("set").isBoolean()).isTrue();
            assertThat(entry.get("set").asBoolean()).isFalse();
            // no guard: an element of the source template never has the property
            assertThat(entry.has("when")).isFalse();
          });
      assertThat(entries)
          .extracting(entry -> entry.get("to").asText())
          .doesNotContain("data.documents.userPromptDelivery");
    }
  }

  private static JsonNode withoutElementKindTags(JsonNode template) {
    final var copy = template.deepCopy();
    for (JsonNode leaf : copy.get("steps").findParents("presetId")) {
      final var name = leaf.get("name").asText();
      ((ObjectNode) leaf).put("name", name.replaceFirst(ELEMENT_KIND_TAG, ""));
    }
    return copy;
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "agenticai-aiagent-outbound-connector.json",
        "agenticai-aiagent-job-worker.json",
        "hybrid/agenticai-aiagent-outbound-connector-hybrid.json",
        "hybrid/agenticai-aiagent-job-worker-hybrid.json"
      })
  void leavesTheDocumentSettingsOutOfTheFrozenV1Templates(String file) throws IOException {
    final var template = template(file);
    assertThat(template.get("properties").findValuesAsText("id"))
        .contains("data.userPrompt.documents")
        .doesNotContain("data.documents.userPromptDelivery", "data.documents.references");
    assertThat(template.get("groups").findValuesAsText("id")).doesNotContain("documents");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "agenticai-ai-agent-task.v2.json",
        "hybrid/agenticai-ai-agent-task.v2-hybrid.json",
        "agenticai-ai-agent-subprocess.v2.json",
        "hybrid/agenticai-ai-agent-subprocess.v2-hybrid.json"
      })
  void addsTheUserPromptDeliveryAfterTheDocumentReferencesToTheV2Templates(String file)
      throws IOException {
    final var properties = template(file).get("properties");
    final var ids = properties.findValuesAsText("id");
    // a condition must not reference a property that comes later
    assertThat(ids.indexOf("data.documents.userPromptDelivery"))
        .isGreaterThan(ids.indexOf("data.documents.references"));
    assertThat(named(properties, "id", "data.documents.userPromptDelivery").get("group").asText())
        .isEqualTo("documents");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "agenticai-ai-agent-task.v2.json",
        "hybrid/agenticai-ai-agent-task.v2-hybrid.json",
        "agenticai-ai-agent-subprocess.v2.json",
        "hybrid/agenticai-ai-agent-subprocess.v2-hybrid.json"
      })
  void turnsDocumentReferencesOnByDefaultInTheV2Templates(String file) throws IOException {
    final var template = template(file);
    final var groups = template.get("groups").findValuesAsText("id");
    assertThat(groups).contains("tools", "documents", "memory");
    assertThat(groups.indexOf("documents")).isEqualTo(groups.indexOf("tools") + 1);

    final var references = named(template.get("properties"), "id", "data.documents.references");
    assertThat(references.get("type").asText()).isEqualTo("Boolean");
    assertThat(references.get("group").asText()).isEqualTo("documents");
    assertThat(references.get("value").asBoolean()).isTrue();
    assertThat(references.get("feel").asText()).isEqualTo("static");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "agenticai-ai-agent-task.v2.json",
        "hybrid/agenticai-ai-agent-task.v2-hybrid.json",
        "agenticai-ai-agent-subprocess.v2.json",
        "hybrid/agenticai-ai-agent-subprocess.v2-hybrid.json"
      })
  void showsTheUserPromptDeliveryOnlyWithDocumentReferences(String file) throws IOException {
    final var condition =
        named(template(file).get("properties"), "id", "data.documents.userPromptDelivery")
            .get("condition");
    assertThat(condition.get("property").asText()).isEqualTo("data.documents.references");
    assertThat(condition.get("equals").isBoolean()).isTrue();
    assertThat(condition.get("equals").asBoolean()).isTrue();
  }

  private static JsonNode preset(JsonNode template, String id) {
    return named(template.get("presets"), "id", id).get("properties");
  }

  private static JsonNode named(JsonNode entries, String key, String value) {
    for (JsonNode entry : entries) {
      if (entry.path(key).asText().equals(value)) {
        return entry;
      }
    }
    throw new AssertionError("Missing " + key + ": " + value);
  }

  private static JsonNode template(String file) throws IOException {
    return ConnectorsObjectMapperSupplier.getCopy()
        .readTree(Path.of("element-templates", file).toFile());
  }
}
