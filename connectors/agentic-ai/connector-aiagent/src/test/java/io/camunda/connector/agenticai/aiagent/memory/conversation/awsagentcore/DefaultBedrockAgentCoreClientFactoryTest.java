/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.memory.conversation.awsagentcore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import io.camunda.connector.agenticai.aiagent.proxy.aws.AwsSdkHttpProxySupport;
import io.camunda.connector.agenticai.aiagent.request.MemoryStorageTemplateConfiguration.AwsAgentCoreAuthentication.AwsStaticCredentialsAuthentication;
import io.camunda.connector.agenticai.aiagent.request.MemoryStorageTemplateConfiguration.AwsAgentCoreMemoryStorageConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import java.net.URI;
import org.junit.jupiter.api.Test;

class DefaultBedrockAgentCoreClientFactoryTest {

  private final AwsSdkHttpProxySupport proxySupport =
      spy(new AwsSdkHttpProxySupport(ProxyConfiguration.NONE));
  private final DefaultBedrockAgentCoreClientFactory factory =
      new DefaultBedrockAgentCoreClientFactory(proxySupport);

  @Test
  void appliesHttpProxySupportWithEndpointOverride() {
    var config = config("https://agentcore.example.com");

    try (var client = factory.createClient(config)) {
      assertThat(client).isNotNull();
    }

    verify(proxySupport).httpClientBuilder(URI.create("https://agentcore.example.com"));
  }

  @Test
  void appliesHttpProxySupportWithoutEndpointOverride() {
    try (var client = factory.createClient(config(null))) {
      assertThat(client).isNotNull();
    }

    verify(proxySupport).httpClientBuilder(null);
  }

  private static AwsAgentCoreMemoryStorageConfiguration config(String endpoint) {
    return new AwsAgentCoreMemoryStorageConfiguration(
        "us-east-1",
        endpoint,
        new AwsStaticCredentialsAuthentication("accessKey", "secretKey"),
        "memory-id",
        "actor-id");
  }
}
