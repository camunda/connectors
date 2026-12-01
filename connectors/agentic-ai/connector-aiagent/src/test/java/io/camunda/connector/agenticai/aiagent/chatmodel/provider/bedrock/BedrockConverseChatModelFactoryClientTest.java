/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.bedrock;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.configuration.AgenticAiConnectorsConfigurationProperties.ChatModelProperties;
import io.camunda.connector.agenticai.aiagent.configuration.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.ApiProperties;
import io.camunda.connector.agenticai.aiagent.configuration.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.AzureProperties;
import io.camunda.connector.agenticai.aiagent.configuration.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.AzureProperties.CredentialCacheProperties;
import io.camunda.connector.agenticai.aiagent.proxy.aws.AwsSdkHttpProxySupport;
import io.camunda.connector.agenticai.aiagent.request.shared.TimeoutConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.AwsAuthentication;
import io.camunda.connector.agenticai.aiagent.request.v2.BedrockConverseChatModelConfiguration.BedrockConverseConnection;
import io.camunda.connector.agenticai.aiagent.request.v2.BedrockConverseChatModelConfiguration.BedrockConverseModel;
import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ConversationRole;
import software.amazon.awssdk.services.bedrockruntime.model.Message;

class BedrockConverseChatModelFactoryClientTest {

  private final ChatModelProperties chatModelProperties =
      new ChatModelProperties(
          new ApiProperties(Duration.ofMinutes(3)),
          new AzureProperties(new CredentialCacheProperties(true, 100L, Duration.ofMinutes(10))));

  @Test
  void appliesConfiguredProxyToBuiltClient() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}")) {
      final var factory =
          new BedrockConverseChatModelFactory(
              chatModelProperties,
              new AwsSdkHttpProxySupport(fakeProxy.toProxyConfiguration()),
              new BedrockConverseRequestConverter(
                  new BedrockConverseContentConverter(new ObjectMapper()), new ObjectMapper()),
              new BedrockConverseResponseConverter(),
              new ObjectMapper());
      final var connection =
          new BedrockConverseConnection(
              "eu-central-1",
              "http://192.0.2.1:1",
              new AwsAuthentication.AwsStaticCredentialsAuthentication(
                  "AKIAEXAMPLE", "secretExampleKey"),
              null,
              null,
              null,
              new TimeoutConfiguration(Duration.ofSeconds(5)),
              new BedrockConverseModel("us.amazon.nova-2-lite-v1:0", null));

      final var client = factory.buildAsyncClient(connection);
      try {
        final var call =
            client.converse(request ->
                request
                    .modelId("us.amazon.nova-2-lite-v1:0")
                    .messages(
                        Message.builder()
                            .role(ConversationRole.USER)
                            .content(ContentBlock.fromText("hi"))
                            .build()));

        assertThat(
                fakeProxy.awaitRequestLineContaining(
                    "CONNECT 192.0.2.1:1 HTTP/1.1", Duration.ofSeconds(5)))
            .isTrue();
        call.cancel(true);
      } finally {
        CompletableFuture.runAsync(client::close);
      }
    }
  }
}
