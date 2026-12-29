/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TEST_CHAT_MODEL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Answers.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.request.ResponseFormatConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.ResponseFormatConfiguration.JsonResponseFormatConfiguration;
import io.camunda.connector.agenticai.aiagent.request.AgentSubProcessRequestData;
import io.camunda.connector.agenticai.aiagent.request.AgentSubProcessResponseConfiguration;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.outbound.JobContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AgentSubProcessExecutionContextTest {

  @Mock private JobContext jobContext;

  @Mock(answer = RETURNS_DEEP_STUBS)
  private AgentSubProcessRequestData requestData;

  @Test
  void failsWhenTheResponseSchemaIsOverTheLimits() {
    when(requestData.response())
        .thenReturn(
            response(
                new JsonResponseFormatConfiguration(
                    Map.of("type", "string", "description", "a".repeat(262_144)),
                    JsonResponseFormatConfiguration.DEFAULT_SCHEMA_NAME)));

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

  private static AgentSubProcessResponseConfiguration response(ResponseFormatConfiguration format) {
    return new AgentSubProcessResponseConfiguration(format, null, null);
  }

  private AgentSubProcessExecutionContext newExecutionContext() {
    return new AgentSubProcessExecutionContext(
        jobContext,
        TestDocuments.documentFactory(),
        requestData,
        AgentContext.empty(),
        List.of(),
        List.of(),
        TEST_CHAT_MODEL,
        List.of());
  }
}
