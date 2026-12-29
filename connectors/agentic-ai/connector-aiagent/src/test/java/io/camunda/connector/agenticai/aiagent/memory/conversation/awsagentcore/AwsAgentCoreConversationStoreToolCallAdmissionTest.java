/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.memory.conversation.awsagentcore;

import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.aiagent.TestAgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationStore;
import io.camunda.connector.agenticai.aiagent.memory.conversation.ConversationStoreToolCallAdmissionTest;
import io.camunda.connector.agenticai.aiagent.memory.conversation.awsagentcore.mapping.AwsAgentCoreConversationMapper;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.request.MemoryStorageTemplateConfiguration.AwsAgentCoreAuthentication;
import io.camunda.connector.agenticai.aiagent.request.MemoryStorageTemplateConfiguration.AwsAgentCoreMemoryStorageConfiguration;
import io.camunda.connector.agenticai.aiagent.request.MemoryTemplateConfiguration;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import java.util.ArrayList;
import java.util.List;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreClient;
import software.amazon.awssdk.services.bedrockagentcore.model.CreateEventRequest;
import software.amazon.awssdk.services.bedrockagentcore.model.CreateEventResponse;
import software.amazon.awssdk.services.bedrockagentcore.model.Event;
import software.amazon.awssdk.services.bedrockagentcore.model.ListEventsRequest;
import software.amazon.awssdk.services.bedrockagentcore.paginators.ListEventsIterable;

class AwsAgentCoreConversationStoreToolCallAdmissionTest
    extends ConversationStoreToolCallAdmissionTest {

  @Override
  protected ConversationStore store() {
    final var client = recordingClient(new ArrayList<>());
    return new AwsAgentCoreConversationStore(
        config -> client, new AwsAgentCoreConversationMapper(TestObjectMapperSupplier.INSTANCE));
  }

  @Override
  protected AgentExecutionContext executionContext() {
    final var storage =
        new AwsAgentCoreMemoryStorageConfiguration(
            "us-east-1",
            castToNonNull(null),
            new AwsAgentCoreAuthentication.AwsStaticCredentialsAuthentication("k", "s"),
            "memory",
            "actor");
    return TestAgentExecutionContext.withConfiguration(
        new AgentConfiguration(
            castToNonNull(null),
            castToNonNull(null),
            castToNonNull(null),
            new MemoryTemplateConfiguration(storage, 20),
            null,
            null,
            null));
  }

  private static BedrockAgentCoreClient recordingClient(List<Event> events) {
    final var client = mock(BedrockAgentCoreClient.class);
    when(client.createEvent(any(CreateEventRequest.class)))
        .thenAnswer(invocation -> {
          final CreateEventRequest request = invocation.getArgument(0);
          final var event =
              Event.builder()
                  .eventId("evt-" + (events.size() + 1))
                  .eventTimestamp(request.eventTimestamp())
                  .payload(request.payload())
                  .metadata(request.metadata())
                  .build();
          events.add(event);
          return CreateEventResponse.builder().event(event).build();
        });
    final var page = mock(ListEventsIterable.class);
    when(page.events()).thenReturn(events::iterator);
    when(client.listEventsPaginator(any(ListEventsRequest.class))).thenReturn(page);
    return client;
  }
}
