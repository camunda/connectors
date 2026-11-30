/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.chatmodel;

import io.camunda.connector.agenticai.aiagent.model.chatmodel.ChatModelConfiguration;

/**
 * Builds a {@link ChatModel} for the {@link ChatModelConfiguration}s it supports. Each provider
 * contributes one factory; the registry routes a configuration to the single factory whose {@link
 * #supports} returns true.
 *
 * <p>A factory that creates an HTTP client MUST apply the configured proxy support, so that the
 * client honors the {@code CONNECTOR_HTTP_PROXY_*} and {@code CONNECTOR_HTTPS_PROXY_*} settings,
 * and the {@code CONNECTOR_HTTP_PLAIN_PROXY_*} and {@code CONNECTOR_HTTPS_PLAIN_PROXY_*} settings
 * when they are configured. JDK HTTP clients cannot use proxies that run on https, so they need the
 * plain proxy variables. Use {@code AgenticAiHttpProxySupport} (module {@code agentic-ai-common})
 * for JDK and OkHttp clients, {@code AwsSdkHttpProxySupport} for AWS SDK clients, {@code
 * AzureHttpProxySupport} for Azure SDK clients and {@code ChatModelHttpProxySupport} for
 * LangChain4j. {@code ProxySupportArchTest} enforces this for the providers in this repository.
 */
public interface ChatModelFactory {

  /**
   * Whether this factory can serve the given configuration.
   *
   * @param configuration the chat model configuration of the agent
   * @return {@code true} when this factory can create a chat model for the configuration
   */
  boolean supports(ChatModelConfiguration configuration);

  /**
   * Builds the chat model. Only called when {@link #supports(ChatModelConfiguration)} is true.
   *
   * @param configuration the chat model configuration of the agent
   * @return a new chat model for the configuration
   */
  ChatModel create(ChatModelConfiguration configuration);
}
