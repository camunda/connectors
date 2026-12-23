/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.AD_HOC_TOOL_ELEMENTS;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TEST_CHAT_MODEL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Answers.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.aiagent.model.AgentFeatures;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.agenticai.aiagent.model.request.DocumentsConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.ResponseFormatConfiguration.JsonResponseFormatConfiguration;
import io.camunda.connector.agenticai.aiagent.request.AgentTaskRequestData;
import io.camunda.connector.agenticai.aiagent.request.AgentTaskResponseConfiguration;
import io.camunda.connector.agenticai.aiagent.request.ToolsConfiguration;
import io.camunda.connector.agenticai.testutil.TestAgentFeatures;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.agenticai.tools.schema.processdefinition.ProcessDefinitionAdHocToolElementsResolver;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.outbound.JobContext;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AgentTaskExecutionContextTest {

  private static final Long PROCESS_DEFINITION_KEY = 123456789L;
  private static final String CONTAINER_ELEMENT_ID = "test-container-element-id";

  private static final DocumentsConfiguration DOCUMENTS =
      new DocumentsConfiguration(true, DocumentDelivery.REFERENCE);

  @Mock(answer = RETURNS_DEEP_STUBS)
  private JobContext jobContext;

  @Mock(answer = RETURNS_DEEP_STUBS)
  private AgentTaskRequestData agentRequestData;

  @Mock private ProcessDefinitionAdHocToolElementsResolver toolElementsResolver;

  private AgentTaskExecutionContext executionContext;

  @BeforeEach
  void setUp() {
    lenient().when(agentRequestData.response()).thenReturn(null);
    executionContext =
        new AgentTaskExecutionContext(
            jobContext,
            TestDocuments.documentFactory(),
            agentRequestData,
            TEST_CHAT_MODEL,
            toolElementsResolver,
            TestAgentFeatures.DOCUMENT_REFERENCES_ON);
  }

  @Test
  void exposesTheNewInstanceFeaturesItWasCreatedWith() {
    assertThat(executionContext.newInstanceFeatures())
        .containsExactly(AgentFeatures.RUNTIME_TOOLS, AgentFeatures.DOCUMENTS);

    final var withoutFeatures =
        new AgentTaskExecutionContext(
            jobContext,
            TestDocuments.documentFactory(),
            agentRequestData,
            TEST_CHAT_MODEL,
            toolElementsResolver,
            List.of());

    assertThat(withoutFeatures.newInstanceFeatures()).isEmpty();
  }

  @Test
  void takesTheDocumentConfigurationFromTheRequestData() {
    when(agentRequestData.documents()).thenReturn(DOCUMENTS);
    final var context =
        new AgentTaskExecutionContext(
            jobContext,
            TestDocuments.documentFactory(),
            agentRequestData,
            TEST_CHAT_MODEL,
            toolElementsResolver,
            List.of());

    assertThat(context.configuration().documents()).isEqualTo(DOCUMENTS);
  }

  @Test
  void exposesTheDocumentFactoryOfTheJob() {
    final var documentFactory = mock(DocumentFactory.class);
    final var context =
        new AgentTaskExecutionContext(
            jobContext,
            documentFactory,
            agentRequestData,
            TEST_CHAT_MODEL,
            toolElementsResolver,
            TestAgentFeatures.DOCUMENT_REFERENCES_ON);

    assertThat(context.documentFactory()).isSameAs(documentFactory);
  }

  @ParameterizedTest
  @MethodSource("missingToolCallResults")
  void returnsEmptyInitialToolCallResultsWhenToolCallResultsAreMissing(
      ToolsConfiguration toolsConfiguration) {
    when(agentRequestData.tools()).thenReturn(toolsConfiguration);

    assertThat(executionContext.initialToolCallResults()).isEmpty();
  }

  @ParameterizedTest
  @MethodSource("missingToolElementId")
  void returnsEmptyToolElementsWhenToolElementIdIsNotConfigured(
      ToolsConfiguration toolsConfiguration) {
    when(agentRequestData.tools()).thenReturn(toolsConfiguration);

    assertThat(executionContext.toolElements()).isEmpty();
  }

  @Test
  void loadsToolElementsFromProcessDefinition() {
    when(agentRequestData.tools())
        .thenReturn(new ToolsConfiguration(CONTAINER_ELEMENT_ID, List.of()));
    when(jobContext.getProcessDefinitionKey()).thenReturn(PROCESS_DEFINITION_KEY);

    when(toolElementsResolver.resolveToolElements(
            null, PROCESS_DEFINITION_KEY, CONTAINER_ELEMENT_ID))
        .thenReturn(AD_HOC_TOOL_ELEMENTS);

    assertThat(executionContext.toolElements()).containsExactlyElementsOf(AD_HOC_TOOL_ELEMENTS);
  }

  @Test
  void doesNotLoadToolElementsMultipleTimes() {
    when(agentRequestData.tools())
        .thenReturn(new ToolsConfiguration(CONTAINER_ELEMENT_ID, List.of()));
    when(jobContext.getProcessDefinitionKey()).thenReturn(PROCESS_DEFINITION_KEY);

    when(toolElementsResolver.resolveToolElements(
            null, PROCESS_DEFINITION_KEY, CONTAINER_ELEMENT_ID))
        .thenReturn(AD_HOC_TOOL_ELEMENTS);

    final var toolElements1 = executionContext.toolElements();
    final var toolElements2 = executionContext.toolElements();
    assertThat(toolElements1)
        .containsExactlyElementsOf(toolElements2)
        .containsExactlyElementsOf(AD_HOC_TOOL_ELEMENTS);

    verify(toolElementsResolver, times(1))
        .resolveToolElements(null, PROCESS_DEFINITION_KEY, CONTAINER_ELEMENT_ID);
  }

  @Test
  void failsWhenTheResponseSchemaIsOverTheLimits() {
    when(agentRequestData.response())
        .thenReturn(
            new AgentTaskResponseConfiguration(
                new JsonResponseFormatConfiguration(
                    Map.of("type", "string", "description", "a".repeat(262_144)),
                    JsonResponseFormatConfiguration.DEFAULT_SCHEMA_NAME),
                null));

    assertThatThrownBy(this::newExecutionContext)
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e -> {
              assertThat(e.getErrorCode())
                  .isEqualTo(AgentErrorCodes.ERROR_CODE_RESPONSE_SCHEMA_INVALID);
              assertThat(e.getMessage())
                  .isEqualTo(
                      "The response JSON schema is larger than the limit of 262144 bytes as JSON. Reduce the size of the schema.");
            });
  }

  private AgentTaskExecutionContext newExecutionContext() {
    return new AgentTaskExecutionContext(
        jobContext,
        TestDocuments.documentFactory(),
        agentRequestData,
        TEST_CHAT_MODEL,
        toolElementsResolver,
        List.of());
  }

  static Stream<ToolsConfiguration> missingToolCallResults() {
    return Stream.of(
        null,
        new ToolsConfiguration(CONTAINER_ELEMENT_ID, null),
        new ToolsConfiguration(CONTAINER_ELEMENT_ID, List.of()));
  }

  static Stream<ToolsConfiguration> missingToolElementId() {
    return Stream.of(
        null,
        new ToolsConfiguration(null, List.of()),
        new ToolsConfiguration("", List.of()),
        new ToolsConfiguration("  ", List.of()));
  }
}
