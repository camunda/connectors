/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider;

import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.userMessage;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import dev.langchain4j.agent.tool.ToolSpecification;
import io.camunda.connector.agenticai.aiagent.agent.ToolCallAdmission;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic.AnthropicContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic.AnthropicMessageRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.jsonschema.JsonSchemaConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.tool.ToolSpecificationConverterImpl;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.tool.ToolSpecificationConverterImpl.ParseSchemaException;
import io.camunda.connector.agenticai.aiagent.document.DocumentParameterResolver;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicApiBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicConnection;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistry;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A tool whose input schema does not compile is left out of the request of the LangChain4j and the
 * Anthropic converters. The schema of the fixture breaks the check of the arguments and the
 * LangChain4j conversion.
 */
class BrokenToolSchemaRequestTest {

  private static final ToolDefinition USABLE_TOOL =
      new ToolDefinition("usable", "Usable", Map.of("type", "object"));

  private static final ToolDefinition BROKEN_TOOL =
      new ToolDefinition(
          "broken",
          "Broken",
          Map.of("type", "object", "properties", Map.of("code", Map.of("pattern", "(["))));

  private final ToolSpecificationConverterImpl toolSpecificationConverter =
      new ToolSpecificationConverterImpl(
          new JsonSchemaConverter(TestObjectMapperSupplier.INSTANCE));

  @Test
  void theLangChain4jAndAnthropicRequestsCarryOnlyTheUsableTool() {
    final var admission =
        new ToolCallAdmission(
            new DocumentParameterResolver(TestObjectMapperSupplier.INSTANCE),
            mock(GatewayToolHandlerRegistry.class),
            true);
    final var snapshot =
        admission
            .compile(List.of(BROKEN_TOOL, USABLE_TOOL))
            .withUsableTools(
                new ConversationSnapshot(
                    List.of(userMessage("hi")), List.of(BROKEN_TOOL, USABLE_TOOL)));

    final var langChain4jTools =
        toolSpecificationConverter.asToolSpecifications(snapshot.toolDefinitions());
    final var anthropicTools = anthropicToolNames(snapshot);

    assertThat(langChain4jTools).extracting(ToolSpecification::name).containsExactly("usable");
    assertThat(anthropicTools).containsExactly("usable");
  }

  private List<String> anthropicToolNames(ConversationSnapshot snapshot) {
    final var converter =
        new AnthropicMessageRequestConverter(
            new AnthropicContentConverter(TestObjectMapperSupplier.INSTANCE));
    final var model =
        new AnthropicChatModelConfiguration(
            new AnthropicConnection(
                new AnthropicApiBackend(
                    new AnthropicApiBackend.AnthropicApi("sk-ant-test", null, null, null, null)),
                new AnthropicModel("claude-sonnet-4-6", null),
                null));
    return converter.toMessageCreateParams(model, null, snapshot).tools().orElseThrow().stream()
        .map(tool -> tool.asTool().name())
        .toList();
  }

  @Test
  void theBrokenSchemaFailsTheLangChain4jConversion() {
    assertThatThrownBy(() -> toolSpecificationConverter.asToolSpecification(BROKEN_TOOL))
        .isInstanceOf(ParseSchemaException.class);
  }
}
