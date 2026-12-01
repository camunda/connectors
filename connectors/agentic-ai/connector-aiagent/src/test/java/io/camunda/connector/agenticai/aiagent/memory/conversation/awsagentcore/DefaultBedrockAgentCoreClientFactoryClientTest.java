/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.memory.conversation.awsagentcore;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.agenticai.aiagent.proxy.aws.AwsSdkHttpProxySupport;
import io.camunda.connector.agenticai.aiagent.request.MemoryStorageTemplateConfiguration.AwsAgentCoreAuthentication.AwsStaticCredentialsAuthentication;
import io.camunda.connector.agenticai.aiagent.request.MemoryStorageTemplateConfiguration.AwsAgentCoreMemoryStorageConfiguration;
import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import org.junit.jupiter.api.Test;

class DefaultBedrockAgentCoreClientFactoryClientTest {

  @Test
  void appliesConfiguredProxyToBuiltClient() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}")) {
      final var factory =
          new DefaultBedrockAgentCoreClientFactory(
              new AwsSdkHttpProxySupport(fakeProxy.toProxyConfiguration()));
      final var config =
          new AwsAgentCoreMemoryStorageConfiguration(
              "us-east-1",
              "http://192.0.2.1:1",
              new AwsStaticCredentialsAuthentication("AKIAEXAMPLE", "secretExampleKey"),
              "memory-id",
              "actor-id");

      try (var client = factory.createClient(config)) {
        try {
          client.getEvent(request ->
              request
                  .memoryId("memory-id")
                  .actorId("actor-id")
                  .sessionId("session-id")
                  .eventId("event-id"));
        } catch (RuntimeException expected) {
          // the fake proxy answers with a body that is not a valid AgentCore response
        }
      }

      assertThat(fakeProxy.lastRequestLine())
          .isEqualTo(
              "GET http://192.0.2.1:1/memories/memory-id/actor/actor-id/sessions/session-id/events/event-id HTTP/1.1");
    }
  }
}
