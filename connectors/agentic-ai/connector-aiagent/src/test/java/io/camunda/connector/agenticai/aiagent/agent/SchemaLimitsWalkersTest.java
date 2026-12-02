/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TEST_CHAT_MODEL;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TEST_SYSTEM_PROMPT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic.AnthropicContentConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic.AnthropicMessageRequestConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.jsonschema.JsonSchemaConverter;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.tool.ToolSpecificationConverterImpl;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.openai.OpenAiStrictJsonSchemas;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.request.PromptConfiguration.UserPromptConfiguration;
import io.camunda.connector.agenticai.aiagent.model.tool.DocumentParameter;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicApiBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicConnection;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicModel;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The recursive schema walkers do not overflow the stack of a thread with the default stack size
 * for a schema at the depth limit of {@link SchemaLimits}. A walker may still fail for a different
 * reason.
 */
class SchemaLimitsWalkersTest {

  private static final int DEPTH_LIMIT = 1000;

  private static final JsonSchemaConverter JSON_SCHEMA_CONVERTER =
      new JsonSchemaConverter(TestObjectMapperSupplier.INSTANCE);

  private static final AnthropicMessageRequestConverter ANTHROPIC_CONVERTER =
      new AnthropicMessageRequestConverter(
          new AnthropicContentConverter(TestObjectMapperSupplier.INSTANCE));

  private static final AnthropicChatModelConfiguration ANTHROPIC_MODEL =
      new AnthropicChatModelConfiguration(
          new AnthropicConnection(
              new AnthropicApiBackend(
                  new AnthropicApiBackend.AnthropicApi("sk-ant-test", null, null, null, null)),
              new AnthropicModel("claude-sonnet-4-6", null),
              null));

  static Stream<Arguments> schemasAtTheDepthLimit() {
    return Stream.of(
        Arguments.of(
            Named.of(
                "nested items",
                Map.<String, Object>of(
                    "type",
                    "object",
                    "properties",
                    Map.of("child", SchemaLimitsTest.nestedItems(DEPTH_LIMIT - 2))))),
        Arguments.of(
            Named.of("nested properties", SchemaLimitsTest.nestedProperties(DEPTH_LIMIT))));
  }

  @ParameterizedTest
  @MethodSource("schemasAtTheDepthLimit")
  void noWalkerOverflowsTheStackAtTheDepthLimit(Map<String, Object> schema) {
    final var tool =
        ToolDefinition.builder().name("tool").description("A tool").inputSchema(schema).build();

    assertThatCode(() -> SchemaLimits.requireWithinLimits("CODE", "The schema", schema))
        .doesNotThrowAnyException();

    assertNoStackOverflow(DocumentParameter::fromDocumentType, schema);
    assertNoStackOverflow(DocumentParameter::findAll, schema);
    assertNoStackOverflow(
        t ->
            new AgentConfiguration(
                    TEST_CHAT_MODEL,
                    TEST_SYSTEM_PROMPT,
                    new UserPromptConfiguration("user prompt", List.of()),
                    null,
                    null,
                    null,
                    null)
                .withToolDefinitions(List.of(t))
                .fingerprint(),
        tool);
    assertNoStackOverflow(
        s -> OpenAiStrictJsonSchemas.forStrictMode(s, TestObjectMapperSupplier.INSTANCE), schema);
    assertNoStackOverflow(JSON_SCHEMA_CONVERTER::mapToSchema, schema);
    assertNoStackOverflow(
        t -> {
          final var converter = new ToolSpecificationConverterImpl(JSON_SCHEMA_CONVERTER);
          converter.asToolDefinition(converter.asToolSpecification(t));
        },
        tool);
    assertNoStackOverflow(
        t ->
            ANTHROPIC_CONVERTER.toMessageCreateParams(
                ANTHROPIC_MODEL,
                null,
                new ConversationSnapshot(
                    List.of(
                        UserMessage.builder()
                            .content(List.of(TextContent.textContent("hi")))
                            .build()),
                    List.of(t))),
        tool);
  }

  private static <T> void assertNoStackOverflow(Consumer<T> walker, T input) {
    final var failure = new AtomicReference<Throwable>();
    final var thread =
        new Thread(() -> {
          try {
            walker.accept(input);
          } catch (Throwable t) {
            failure.set(t);
          }
        });
    thread.start();
    try {
      thread.join();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
    assertThat(failure.get() instanceof StackOverflowError)
        .as("the walker overflows the stack: %s", failure.get())
        .isFalse();
  }
}
