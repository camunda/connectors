/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk;

import io.camunda.connector.agenticai.a2a.client.common.configuration.A2aClientCommonConfigurationProperties.TransportConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.sdk.auth.A2aAuthenticationHeadersResolver;
import io.camunda.connector.agenticai.a2a.client.common.sdk.auth.A2aAuthenticationInterceptor;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aDocumentToPartConverter;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aSdkObjectConverter;
import io.camunda.connector.agenticai.a2a.client.common.sdk.grpc.ManagedChannelFactory;
import io.camunda.connector.agenticai.a2a.client.common.sdk.http.A2aHttpClientFactory;
import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
import io.camunda.connector.api.error.ConnectorInputException;
import java.util.List;
import java.util.function.BiConsumer;
import org.a2aproject.sdk.client.Client;
import org.a2aproject.sdk.client.ClientEvent;
import org.a2aproject.sdk.client.config.ClientConfig;
import org.a2aproject.sdk.client.http.A2AHttpClient;
import org.a2aproject.sdk.client.transport.grpc.GrpcTransport;
import org.a2aproject.sdk.client.transport.grpc.GrpcTransportConfig;
import org.a2aproject.sdk.client.transport.jsonrpc.JSONRPCTransport;
import org.a2aproject.sdk.client.transport.jsonrpc.JSONRPCTransportConfig;
import org.a2aproject.sdk.client.transport.rest.RestTransport;
import org.a2aproject.sdk.client.transport.rest.RestTransportConfig;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallInterceptor;
import org.a2aproject.sdk.spec.A2AClientException;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AuthenticationInfo;
import org.a2aproject.sdk.spec.TaskPushNotificationConfig;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;

public class A2aSdkClientFactoryImpl implements A2aSdkClientFactory {

  private final A2AHttpClient httpClient;
  private final TransportConfiguration transportConfiguration;
  private final AgenticAiHttpProxySupport proxySupport;
  private final A2aSendMessageResponseHandler responseHandler;
  private final A2aDocumentToPartConverter documentToPartConverter;
  private final A2aSdkObjectConverter sdkObjectConverter;
  private final A2aAuthenticationHeadersResolver authenticationHeadersResolver;

  public A2aSdkClientFactoryImpl(
      TransportConfiguration transportConfiguration,
      A2aHttpClientFactory httpClientFactory,
      AgenticAiHttpProxySupport proxySupport,
      A2aSendMessageResponseHandler responseHandler,
      A2aDocumentToPartConverter documentToPartConverter,
      A2aSdkObjectConverter sdkObjectConverter,
      A2aAuthenticationHeadersResolver authenticationHeadersResolver) {
    this.transportConfiguration = transportConfiguration;
    this.proxySupport = proxySupport;
    this.responseHandler = responseHandler;
    this.documentToPartConverter = documentToPartConverter;
    this.sdkObjectConverter = sdkObjectConverter;
    this.authenticationHeadersResolver = authenticationHeadersResolver;
    this.httpClient = httpClientFactory.createHttpClient();
  }

  @Override
  public A2aSdkClient buildClient(
      A2aSdkAgentCard agentCard, A2aSdkClientListener listener, A2aSdkClientConfig config) {
    // Create a channel factory that will create and track gRPC channels
    final ManagedChannelFactory managedChannelFactory =
        new ManagedChannelFactory(transportConfiguration.grpc().useTls(), proxySupport);
    final GrpcTransportConfig grpcTransportConfig =
        new GrpcTransportConfig(managedChannelFactory::create);
    final var jsonrpcTransportConfig = new JSONRPCTransportConfig(httpClient, true);
    final var restTransportConfig = new RestTransportConfig(httpClient, true);
    final var interceptors =
        List.<ClientCallInterceptor>of(
            new A2aAuthenticationInterceptor(
                authenticationHeadersResolver, config.authentication()));
    grpcTransportConfig.setInterceptors(interceptors);
    jsonrpcTransportConfig.setInterceptors(interceptors);
    restTransportConfig.setInterceptors(interceptors);

    final var clientConfigBuilder =
        new ClientConfig.Builder()
            .setStreaming(false)
            .setPolling(!config.blocking())
            .setHistoryLength(config.historyLength());
    final var pushNotificationConfig = config.pushNotificationConfig();
    if (pushNotificationConfig != null) {
      clientConfigBuilder.setTaskPushNotificationConfig(
          createPushNotificationConfig(pushNotificationConfig));
    }

    BiConsumer<ClientEvent, AgentCard> consumer =
        (event, ignore) -> {
          try {
            listener.onResult(responseHandler.handleClientEvent(event));
          } catch (Exception e) {
            listener.onError(e);
          }
        };

    try {
      Client client =
          Client.builder(agentCard.sdkAgentCard())
              .clientConfig(clientConfigBuilder.build())
              .addConsumer(consumer)
              .withTransport(JSONRPCTransport.class, jsonrpcTransportConfig)
              .withTransport(RestTransport.class, restTransportConfig)
              .withTransport(GrpcTransport.class, grpcTransportConfig)
              .build();
      return new A2aSdkClient(
          client, agentCard, managedChannelFactory, documentToPartConverter, sdkObjectConverter);
    } catch (A2AClientException e) {
      // Ensure cleanup on early failures
      managedChannelFactory.close();
      throw new RuntimeException(e);
    }
  }

  private static TaskPushNotificationConfig createPushNotificationConfig(
      A2aSdkClientConfig.PushNotificationConfig config) {
    final var token = StringUtils.isBlank(config.token()) ? null : config.token();

    // A2A 1.0 supports a single authentication scheme per push notification configuration.
    AuthenticationInfo authentication = null;
    final var schemes = config.authSchemes();
    if (CollectionUtils.isNotEmpty(schemes)) {
      if (schemes.size() > 1) {
        throw new ConnectorInputException(
            "A2A 1.0 supports one push notification authentication scheme, but %d are set. Set one scheme in 'Authentication schemes'."
                .formatted(schemes.size()));
      }
      authentication = new AuthenticationInfo(schemes.getFirst(), config.credentials());
    }

    return new TaskPushNotificationConfig(null, null, config.url(), token, authentication, null);
  }
}
