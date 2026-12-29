/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk;

import io.a2a.client.Client;
import io.a2a.client.ClientEvent;
import io.a2a.client.config.ClientConfig;
import io.a2a.client.http.A2AHttpClient;
import io.a2a.client.transport.grpc.GrpcTransport;
import io.a2a.client.transport.grpc.GrpcTransportConfig;
import io.a2a.client.transport.jsonrpc.JSONRPCTransport;
import io.a2a.client.transport.jsonrpc.JSONRPCTransportConfig;
import io.a2a.client.transport.rest.RestTransport;
import io.a2a.client.transport.rest.RestTransportConfig;
import io.a2a.spec.A2AClientException;
import io.a2a.spec.AgentCard;
import io.a2a.spec.PushNotificationAuthenticationInfo;
import io.a2a.spec.PushNotificationConfig;
import io.camunda.connector.agenticai.a2a.client.common.configuration.A2aClientCommonConfigurationProperties.TransportConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.sdk.grpc.ManagedChannelFactory;
import io.camunda.connector.agenticai.a2a.client.common.sdk.http.A2aHttpClientFactory;
import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
import java.util.function.BiConsumer;
import org.apache.commons.lang3.StringUtils;

public class A2aSdkClientFactoryImpl implements A2aSdkClientFactory {
  private final JSONRPCTransportConfig jsonrpcTransportConfig;
  private final RestTransportConfig restTransportConfig;
  private final TransportConfiguration transportConfiguration;
  private final AgenticAiHttpProxySupport proxySupport;

  public A2aSdkClientFactoryImpl(
      TransportConfiguration transportConfiguration,
      A2aHttpClientFactory httpClientFactory,
      AgenticAiHttpProxySupport proxySupport) {
    this.transportConfiguration = transportConfiguration;
    this.proxySupport = proxySupport;
    A2AHttpClient httpClient = httpClientFactory.createHttpClient();
    this.jsonrpcTransportConfig = new JSONRPCTransportConfig(httpClient);
    this.restTransportConfig = new RestTransportConfig(httpClient);
  }

  @Override
  public A2aSdkClient buildClient(
      AgentCard agentCard, BiConsumer<ClientEvent, AgentCard> consumer, A2aSdkClientConfig config) {
    // Create a channel factory that will create and track gRPC channels
    final ManagedChannelFactory managedChannelFactory =
        new ManagedChannelFactory(transportConfiguration.grpc().useTls(), proxySupport);
    final GrpcTransportConfig grpcTransportConfig =
        new GrpcTransportConfig(managedChannelFactory::create);

    final var clientConfigBuilder =
        new ClientConfig.Builder()
            .setStreaming(false)
            .setPolling(!config.blocking())
            .setHistoryLength(config.historyLength());
    final var pushNotificationConfig = config.pushNotificationConfig();
    if (pushNotificationConfig != null) {
      final var token =
          StringUtils.isBlank(pushNotificationConfig.token())
              ? null
              : pushNotificationConfig.token();
      final var authenticationInfo =
          new PushNotificationAuthenticationInfo(
              pushNotificationConfig.authSchemes(), pushNotificationConfig.credentials());
      clientConfigBuilder.setPushNotificationConfig(
          new PushNotificationConfig.Builder()
              .url(pushNotificationConfig.url())
              .token(token)
              .authenticationInfo(authenticationInfo)
              .build());
    }
    try {
      Client client =
          Client.builder(agentCard)
              .clientConfig(clientConfigBuilder.build())
              .addConsumer(consumer)
              .withTransport(JSONRPCTransport.class, jsonrpcTransportConfig)
              .withTransport(RestTransport.class, restTransportConfig)
              .withTransport(GrpcTransport.class, grpcTransportConfig)
              .build();
      return new A2aSdkClient(client, managedChannelFactory);
    } catch (A2AClientException e) {
      // Ensure cleanup on early failures
      managedChannelFactory.close();
      throw new RuntimeException(e);
    }
  }
}
