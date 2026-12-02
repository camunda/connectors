/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.memory.conversation.awsagentcore;

import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import io.camunda.connector.agenticai.aiagent.proxy.aws.AwsSdkHttpProxySupport;
import io.camunda.connector.agenticai.aiagent.request.MemoryStorageTemplateConfiguration.AwsAgentCoreAuthentication.AwsStaticCredentialsAuthentication;
import io.camunda.connector.agenticai.aiagent.request.MemoryStorageTemplateConfiguration.AwsAgentCoreMemoryStorageConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import java.net.URI;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.http.apache.ApacheHttpClient;

class DefaultBedrockAgentCoreClientFactoryTest {

  private final AwsSdkHttpProxySupport proxySupport =
      spy(new AwsSdkHttpProxySupport(ProxyConfiguration.NONE));
  private final DefaultBedrockAgentCoreClientFactory factory =
      new DefaultBedrockAgentCoreClientFactory(proxySupport);
  private final ApacheHttpClient.Builder httpClientBuilder = mock(ApacheHttpClient.Builder.class);

  @BeforeEach
  void setUp() {
    doReturn(mock(SdkHttpClient.class)).when(httpClientBuilder).buildWithDefaults(any());
  }

  @Test
  void appliesHttpProxySupportWithEndpointOverride() {
    var endpoint = URI.create("https://agentcore.example.com");
    doReturn(httpClientBuilder).when(proxySupport).httpClientBuilder(endpoint);

    factory.createClient(config(endpoint.toString())).close();

    verify(httpClientBuilder).buildWithDefaults(any());
  }

  @Test
  void appliesHttpProxySupportWithoutEndpointOverride() {
    doReturn(httpClientBuilder).when(proxySupport).httpClientBuilder(null);

    factory.createClient(config(castToNonNull(null))).close();

    verify(httpClientBuilder).buildWithDefaults(any());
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
