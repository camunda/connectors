/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. Camunda licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.camunda.connector.e2e.agenticai.realllm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.e2e.agenticai.aiagent.fixtures.DocumentSetup;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import uk.org.webcompere.systemstubs.environment.EnvironmentVariables;
import uk.org.webcompere.systemstubs.jupiter.SystemStub;
import uk.org.webcompere.systemstubs.jupiter.SystemStubsExtension;

@ExtendWith(SystemStubsExtension.class)
class RealProviderSelectionTest {

  @SystemStub private final EnvironmentVariables environment = new EnvironmentVariables();

  @Test
  void shouldSelectPromptCachingForManualAndDeterministicShardedRuns() {
    environment
        .set("OPENAI_API_KEY", "key")
        .set("AWS_BEDROCK_API_KEY", "key")
        .remove("ANTHROPIC_BEDROCK_API_KEY")
        .remove("GOOGLE_GEMINI_API_KEY")
        .set("GOOGLE_VERTEX_AI_PROJECT_ID", "project")
        .set("GOOGLE_VERTEX_AI_SERVICE_ACCOUNT_JSON", "{}")
        .set("REAL_LLM_PROVIDER_GROUP", "");

    assertThat(RealProviderApiSmokeSupport.providersWithPromptCaching())
        .extracting(RealProviderApiSmokeSupport.ProviderConfig::label)
        .filteredOn(label -> label.startsWith("openai-") && !label.startsWith("openai-foundry-"))
        .containsExactlyInAnyOrder(
            "openai-responses-v2/gpt-6.1-sol",
            "openai-completions-v2/gpt-5.5",
            "openai-responses-v2/gpt-4.1",
            "openai-completions-v2/gpt-4.1");

    environment.set("REAL_LLM_PROVIDER_GROUP", "openai");

    assertThat(RealProviderApiSmokeSupport.providersWithPromptCaching()).isEmpty();

    environment.set("REAL_LLM_PROVIDER_GROUP", "vertex");

    assertThat(RealProviderApiSmokeSupport.providersWithPromptCaching()).isEmpty();

    environment.set("REAL_LLM_PROVIDER_GROUP", "bedrock");

    assertThat(RealProviderApiSmokeSupport.providersWithPromptCaching())
        .extracting(RealProviderApiSmokeSupport.ProviderConfig::label)
        .containsExactly("bedrock-converse-v2/global.anthropic.claude-sonnet-5-5");
  }

  @Test
  void shouldFailStrictModeWhenASelectedCapabilityHasNoProviders() {
    environment.set("OPENAI_API_KEY", "key");
    environment.set("REAL_LLM_PROVIDER_GROUP", "openai");
    environment.set("REQUIRE_NATIVE_LLM_PROVIDER", "true");

    assertThatThrownBy(() -> RealProviderApiSmokeSupport.providersWithPromptCaching().toList())
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("No enabled real provider supports the prompt-caching capability");
  }

  @Test
  void shouldFailStrictModeWhenSelectedGroupHasNoStructuredOutputProvider() {
    environment
        .set("AWS_BEDROCK_API_KEY", "key")
        .set("REAL_LLM_PROVIDER_GROUP", "bedrock")
        .set("REQUIRE_NATIVE_LLM_PROVIDER", "true");

    assertThatThrownBy(
            () -> RealProviderApiSmokeSupport.providersWithStructuredOutputAndTools().toList())
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("No enabled real provider supports the structured-output capability");
    assertThatThrownBy(
            () -> RealProviderApiSmokeSupport.providersWithStructuredOutputWithoutTools().toList())
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("No enabled real provider supports the structured-output capability");
  }

  @Test
  void shouldFailStrictModeWhenSelectedMistralGroupHasNoCredentials() {
    environment
        .remove("MISTRAL_API_KEY")
        .set("REAL_LLM_PROVIDER_GROUP", "mistral")
        .set("REQUIRE_NATIVE_LLM_PROVIDER", "true");

    assertThatThrownBy(() -> RealProviderApiSmokeSupport.providers().toList())
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(
            "No enabled real providers were selected; check provider credentials and "
                + "REAL_LLM_PROVIDER_GROUP");
  }

  @Test
  void shouldFailStrictModeWhenSelectedMistralGroupHasNoDocumentCredentials() {
    environment
        .remove("MISTRAL_API_KEY")
        .set("REAL_LLM_PROVIDER_GROUP", "mistral")
        .set("REQUIRE_NATIVE_LLM_PROVIDER", "true");

    assertThatThrownBy(() -> DocumentToolCallResultsIT.providers().toList())
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(
            "No enabled real document providers were selected; check provider credentials and "
                + "REAL_LLM_PROVIDER_GROUP");
  }

  @Test
  void shouldFailStrictModeWhenSelectedGroupHasNoDocumentProviders() {
    environment
        .remove("ANTHROPIC_API_KEY")
        .set("REAL_LLM_PROVIDER_GROUP", "anthropic")
        .set("REQUIRE_NATIVE_LLM_PROVIDER", "true");

    assertThatThrownBy(() -> DocumentToolCallResultsIT.providers().toList())
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(
            "No enabled real document providers were selected; check provider credentials and "
                + "REAL_LLM_PROVIDER_GROUP");
  }

  @Test
  void shouldSelectVertexDocumentProviderWhenGroupIsVertex() {
    environment
        .remove("GOOGLE_GEMINI_API_KEY")
        .set("GOOGLE_VERTEX_AI_PROJECT_ID", "project")
        .set("GOOGLE_VERTEX_AI_SERVICE_ACCOUNT_JSON", "{}")
        .set("REAL_LLM_PROVIDER_GROUP", "vertex");

    assertThat(DocumentToolCallResultsIT.providers())
        .extracting(DocumentToolCallResultsIT.ProviderConfig::label)
        .containsExactly("google-gemini-vertex-ai-v2/gemini-3.8-flash");
  }

  @Test
  void shouldSelectTheNovaDocumentProviderWhenGroupIsBedrock() {
    environment
        .set("AWS_BEDROCK_ACCESS_KEY", "key")
        .set("AWS_BEDROCK_SECRET_KEY", "secret")
        .set("REAL_LLM_PROVIDER_GROUP", "bedrock");

    assertThat(DocumentToolCallResultsIT.providers())
        .extracting(DocumentToolCallResultsIT.ProviderConfig::label)
        .contains("bedrock-converse-v2/eu.amazon.nova-2-lite-v1:0");
  }

  @Test
  void shouldSelectOnlyIamBackedBedrockDocumentProvidersWithoutApiKeys() {
    environment
        .set("AWS_BEDROCK_ACCESS_KEY", "key")
        .set("AWS_BEDROCK_SECRET_KEY", "secret")
        .remove("AWS_BEDROCK_API_KEY")
        .remove("ANTHROPIC_BEDROCK_API_KEY")
        .set("REAL_LLM_PROVIDER_GROUP", "bedrock")
        .set("REQUIRE_NATIVE_LLM_PROVIDER", "true");

    assertThat(DocumentToolCallResultsIT.providers())
        .extracting(DocumentToolCallResultsIT.ProviderConfig::label)
        .containsExactly(
            "bedrock-v1/global.anthropic.claude-sonnet-5-5",
            "bedrock-v1/eu.anthropic.claude-haiku-4-5-20251001-v1:0",
            "bedrock-converse-v2/global.anthropic.claude-sonnet-5-5",
            "bedrock-converse-v2/eu.anthropic.claude-haiku-4-5-20251001-v1:0",
            "bedrock-converse-v2/eu.amazon.nova-2-lite-v1:0");
  }

  @Test
  void shouldSelectIamAndMantleBedrockDocumentProvidersWhenCredentialsAreAvailable() {
    environment
        .set("AWS_BEDROCK_ACCESS_KEY", "key")
        .set("AWS_BEDROCK_SECRET_KEY", "secret")
        .set("ANTHROPIC_BEDROCK_API_KEY", "key")
        .set("REAL_LLM_PROVIDER_GROUP", "bedrock")
        .set("REQUIRE_NATIVE_LLM_PROVIDER", "true");

    assertThat(DocumentToolCallResultsIT.providers())
        .extracting(DocumentToolCallResultsIT.ProviderConfig::label)
        .containsExactly(
            "anthropic-bedrock-mantle-v2/claude-sonnet-5",
            "anthropic-bedrock-mantle-v2/claude-haiku-4-5",
            "bedrock-v1/global.anthropic.claude-sonnet-5-5",
            "bedrock-v1/eu.anthropic.claude-haiku-4-5-20251001-v1:0",
            "bedrock-converse-v2/global.anthropic.claude-sonnet-5-5",
            "bedrock-converse-v2/eu.anthropic.claude-haiku-4-5-20251001-v1:0",
            "bedrock-converse-v2/eu.amazon.nova-2-lite-v1:0");
  }

  @Test
  void shouldSelectOpenRouterDocumentProvidersOnlyWhenGroupIsOpenRouter() {
    environment.set("OPENROUTER_API_KEY", "key").set("REAL_LLM_PROVIDER_GROUP", "openrouter");

    assertThat(DocumentToolCallResultsIT.providers())
        .extracting(DocumentToolCallResultsIT.ProviderConfig::label)
        .containsExactly(
            "openrouter-v2/openai/gpt-oss-20b",
            "openrouter-v2/qwen/qwen3.8-27b",
            "openrouter-v2/google/gemma-4-31b-it",
            "openrouter-v2/z-ai/glm-5.3-flash");

    environment.set("REAL_LLM_PROVIDER_GROUP", "openai").set("OPENAI_API_KEY", "key");

    assertThat(DocumentToolCallResultsIT.providers())
        .extracting(DocumentToolCallResultsIT.ProviderConfig::label)
        .noneMatch(label -> label.startsWith("openrouter-v2/"));
  }

  @Test
  void shouldSelectMistralRowsOnlyWhenGroupIsMistral() {
    environment.set("MISTRAL_API_KEY", "key");
    environment.set("REAL_LLM_PROVIDER_GROUP", "mistral");

    assertThat(RealProviderApiSmokeSupport.providers())
        .extracting(RealProviderApiSmokeSupport.ProviderConfig::label)
        .containsExactly(
            "mistral-v2/mistral-large-2512",
            "mistral-v2/mistral-medium-3-5",
            "mistral-v2/ministral-14b-2512");
    assertThat(DocumentToolCallResultsIT.providers())
        .extracting(DocumentToolCallResultsIT.ProviderConfig::label)
        .containsExactly(
            "mistral-v2/mistral-large-2512",
            "mistral-v2/mistral-medium-3-5",
            "mistral-v2/ministral-14b-2512");

    environment.set("REAL_LLM_PROVIDER_GROUP", "openai");

    assertThat(RealProviderApiSmokeSupport.providers())
        .extracting(RealProviderApiSmokeSupport.ProviderConfig::label)
        .noneMatch(label -> label.startsWith("mistral-v2/"));
    assertThat(DocumentToolCallResultsIT.providers())
        .extracting(DocumentToolCallResultsIT.ProviderConfig::label)
        .noneMatch(label -> label.startsWith("mistral-v2/"));
  }

  @Test
  void shouldUseGlobalEndpointForVertexGemini38InShardedRuns() {
    environment
        .remove("GOOGLE_GEMINI_API_KEY")
        .set("GOOGLE_VERTEX_AI_PROJECT_ID", "project")
        .set("GOOGLE_VERTEX_AI_SERVICE_ACCOUNT_JSON", "{}")
        .set("REAL_LLM_PROVIDER_GROUP", "vertex");

    assertThat(RealProviderApiSmokeSupport.providers())
        .singleElement()
        .extracting(provider ->
            provider.properties().get("provider.googleGemini.backend.googleVertexAi.region"))
        .isEqualTo("global");
  }

  @Test
  void shouldSelectVertexStructuredOutputWithoutToolOrchestration() {
    environment
        .remove("GOOGLE_GEMINI_API_KEY")
        .set("GOOGLE_VERTEX_AI_PROJECT_ID", "project")
        .set("GOOGLE_VERTEX_AI_SERVICE_ACCOUNT_JSON", "{}")
        .set("REAL_LLM_PROVIDER_GROUP", "vertex")
        .set("REQUIRE_NATIVE_LLM_PROVIDER", "true");

    assertThat(RealProviderApiSmokeSupport.providersWithStructuredOutputAndTools()).isEmpty();
    assertThat(RealProviderApiSmokeSupport.providersWithStructuredOutputWithoutTools())
        .singleElement()
        .satisfies(provider -> {
          assertThat(provider.label()).isEqualTo("google-gemini-vertex-ai-v2/gemini-3.8-flash");
          assertThat(
                  provider.propertiesFor(RealProviderApiSmokeSupport.Capability.STRUCTURED_OUTPUT))
              .isEqualTo(DocumentSetup.REFERENCES_OFF.properties());
        });
  }

  @Test
  void shouldSelectOpenAiStructuredOutputWithToolOrchestration() {
    environment
        .set("OPENAI_API_KEY", "key")
        .remove("OPENAI_FOUNDRY_API_KEY")
        .remove("OPENAI_FOUNDRY_ENDPOINT")
        .set("REAL_LLM_PROVIDER_GROUP", "openai")
        .set("REQUIRE_NATIVE_LLM_PROVIDER", "true");

    assertThat(RealProviderApiSmokeSupport.providersWithStructuredOutputAndTools())
        .extracting(RealProviderApiSmokeSupport.ProviderConfig::label)
        .containsExactly(
            "openai-responses-v2/gpt-6.1-sol",
            "openai-completions-v2/gpt-5.5",
            "openai-responses-v2/gpt-4.1",
            "openai-completions-v2/gpt-4.1");
    assertThat(RealProviderApiSmokeSupport.providersWithStructuredOutputWithoutTools()).isEmpty();
  }

  @Test
  void shouldDisablePromptCachingOnlyForNativeBedrockDocumentProviders() {
    var promptCachingProperty = "provider.bedrock.model.parameters.promptCaching.enabled";

    assertThat(DocumentToolCallResultsIT.bedrockV1("model").properties())
        .doesNotContainKey(promptCachingProperty);
    assertThat(DocumentToolCallResultsIT.bedrockV2("model").properties())
        .containsEntry(promptCachingProperty, "false");
  }

  @Test
  void shouldSelectTheExpectedRowsForEachCapabilitySuite() {
    setAllProviderCredentials();
    environment.set("REAL_LLM_PROVIDER_GROUP", "");

    assertThat(labels(RealProviderApiSmokeSupport.providers()))
        .containsExactlyInAnyOrder(
            "anthropic-v2/claude-sonnet-4-6",
            "anthropic-v2/claude-sonnet-5-5",
            "anthropic-bedrock-mantle-v2/claude-sonnet-5",
            "anthropic-foundry-v2/claude-sonnet-5-5",
            "anthropic-foundry-client-credentials-v2/claude-sonnet-5-5",
            "bedrock-converse-v2/openai.gpt-oss-120b-1:0",
            "bedrock-converse-v2/global.anthropic.claude-sonnet-5-5",
            "openai-responses-v2/gpt-6.1-sol",
            "openai-completions-v2/gpt-5.5",
            "openai-responses-v2/gpt-4.1",
            "openai-completions-v2/gpt-4.1",
            "openai-foundry-responses-v2/gpt-6.1-sol",
            "openai-foundry-completions-v2/gpt-5.5",
            "openai-foundry-responses-v2/gpt-4.1",
            "openai-foundry-completions-v2/gpt-4.1",
            "mistral-v2/mistral-large-2512",
            "mistral-v2/mistral-medium-3-5",
            "mistral-v2/ministral-14b-2512",
            "google-gemini-v2/gemini-3.8-flash",
            "google-gemini-vertex-ai-v2/gemini-3.8-flash");

    assertThat(labels(RealProviderApiSmokeSupport.providersWithStructuredOutput()))
        .containsExactlyInAnyOrder(
            "anthropic-v2/claude-sonnet-4-6",
            "anthropic-v2/claude-sonnet-5-5",
            "anthropic-foundry-v2/claude-sonnet-5-5",
            "openai-responses-v2/gpt-6.1-sol",
            "openai-completions-v2/gpt-5.5",
            "openai-responses-v2/gpt-4.1",
            "openai-completions-v2/gpt-4.1",
            "openai-foundry-responses-v2/gpt-6.1-sol",
            "openai-foundry-completions-v2/gpt-5.5",
            "openai-foundry-responses-v2/gpt-4.1",
            "openai-foundry-completions-v2/gpt-4.1",
            "mistral-v2/mistral-large-2512",
            "mistral-v2/ministral-14b-2512",
            "google-gemini-v2/gemini-3.8-flash",
            "google-gemini-vertex-ai-v2/gemini-3.8-flash");

    assertThat(labels(RealProviderApiSmokeSupport.providersWithStructuredOutputAndTools()))
        .containsExactlyInAnyOrder(
            "anthropic-v2/claude-sonnet-4-6",
            "anthropic-v2/claude-sonnet-5-5",
            "anthropic-foundry-v2/claude-sonnet-5-5",
            "openai-responses-v2/gpt-6.1-sol",
            "openai-completions-v2/gpt-5.5",
            "openai-responses-v2/gpt-4.1",
            "openai-completions-v2/gpt-4.1",
            "openai-foundry-responses-v2/gpt-6.1-sol",
            "openai-foundry-completions-v2/gpt-5.5",
            "openai-foundry-responses-v2/gpt-4.1",
            "openai-foundry-completions-v2/gpt-4.1",
            "mistral-v2/mistral-large-2512",
            "mistral-v2/ministral-14b-2512");

    assertThat(labels(RealProviderApiSmokeSupport.providersWithStructuredOutputWithoutTools()))
        .containsExactlyInAnyOrder(
            "google-gemini-v2/gemini-3.8-flash", "google-gemini-vertex-ai-v2/gemini-3.8-flash");

    assertThat(labels(RealProviderApiSmokeSupport.providersWithReasoning()))
        .containsExactlyInAnyOrder(
            "anthropic-v2/claude-sonnet-4-6",
            "anthropic-v2/claude-sonnet-5-5",
            "anthropic-bedrock-mantle-v2/claude-sonnet-5",
            "anthropic-foundry-v2/claude-sonnet-5-5",
            "bedrock-converse-v2/openai.gpt-oss-120b-1:0",
            "openai-responses-v2/gpt-6.1-sol",
            "openai-foundry-responses-v2/gpt-6.1-sol",
            "mistral-v2/mistral-medium-3-5",
            "google-gemini-v2/gemini-3.8-flash",
            "google-gemini-vertex-ai-v2/gemini-3.8-flash");

    assertThat(labels(RealProviderApiSmokeSupport.providersWithPromptCaching()))
        .containsExactlyInAnyOrder(
            "anthropic-v2/claude-sonnet-4-6",
            "anthropic-v2/claude-sonnet-5-5",
            "anthropic-bedrock-mantle-v2/claude-sonnet-5",
            "anthropic-foundry-v2/claude-sonnet-5-5",
            "bedrock-converse-v2/global.anthropic.claude-sonnet-5-5",
            "openai-responses-v2/gpt-6.1-sol",
            "openai-completions-v2/gpt-5.5",
            "openai-responses-v2/gpt-4.1",
            "openai-completions-v2/gpt-4.1",
            "openai-foundry-responses-v2/gpt-6.1-sol",
            "openai-foundry-completions-v2/gpt-5.5",
            "openai-foundry-responses-v2/gpt-4.1",
            "openai-foundry-completions-v2/gpt-4.1",
            "google-gemini-v2/gemini-3.8-flash",
            "google-gemini-vertex-ai-v2/gemini-3.8-flash");

    assertThat(labels(RealProviderApiSmokeSupport.providersWithMultimodalUserMessage()))
        .containsExactlyInAnyOrder(
            "anthropic-v2/claude-sonnet-4-6",
            "anthropic-v2/claude-sonnet-5-5",
            "anthropic-bedrock-mantle-v2/claude-sonnet-5",
            "anthropic-foundry-v2/claude-sonnet-5-5",
            "bedrock-converse-v2/global.anthropic.claude-sonnet-5-5",
            "openai-responses-v2/gpt-6.1-sol",
            "openai-completions-v2/gpt-5.5",
            "openai-responses-v2/gpt-4.1",
            "openai-completions-v2/gpt-4.1",
            "openai-foundry-responses-v2/gpt-6.1-sol",
            "openai-foundry-completions-v2/gpt-5.5",
            "openai-foundry-responses-v2/gpt-4.1",
            "openai-foundry-completions-v2/gpt-4.1",
            "mistral-v2/mistral-large-2512",
            "mistral-v2/mistral-medium-3-5",
            "mistral-v2/ministral-14b-2512",
            "google-gemini-v2/gemini-3.8-flash",
            "google-gemini-vertex-ai-v2/gemini-3.8-flash");
  }

  private void setAllProviderCredentials() {
    environment
        .set("OPENAI_API_KEY", "key")
        .set("OPENAI_FOUNDRY_API_KEY", "key")
        .set("OPENAI_FOUNDRY_ENDPOINT", "https://example.invalid")
        .set("ANTHROPIC_API_KEY", "key")
        .set("ANTHROPIC_BEDROCK_API_KEY", "key")
        .set("ANTHROPIC_FOUNDRY_API_KEY", "key")
        .set("ANTHROPIC_FOUNDRY_ENDPOINT", "https://example.invalid")
        .set("ANTHROPIC_FOUNDRY_TENANT_ID", "tenant")
        .set("ANTHROPIC_FOUNDRY_CLIENT_ID", "client")
        .set("ANTHROPIC_FOUNDRY_CLIENT_SECRET", "secret")
        .set("AWS_BEDROCK_API_KEY", "key")
        .set("MISTRAL_API_KEY", "key")
        .set("GOOGLE_GEMINI_API_KEY", "key")
        .set("GOOGLE_VERTEX_AI_PROJECT_ID", "project")
        .set("GOOGLE_VERTEX_AI_REGION", "region")
        .set("GOOGLE_VERTEX_AI_SERVICE_ACCOUNT_JSON", "{}");
  }

  private static List<String> labels(Stream<RealProviderApiSmokeSupport.ProviderConfig> rows) {
    return rows.map(RealProviderApiSmokeSupport.ProviderConfig::label).toList();
  }
}
