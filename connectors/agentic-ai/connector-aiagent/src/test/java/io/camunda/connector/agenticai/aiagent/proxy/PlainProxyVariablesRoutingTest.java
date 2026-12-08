/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.proxy;

import com.azure.core.credential.TokenRequestContext;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.azure.EntraIdTokenCredentialFactory;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.ChatModelHttpProxySupport;
import io.camunda.connector.agenticai.aiagent.configuration.AgenticAiConnectorsConfigurationProperties.ChatModelProperties.AzureProperties.CredentialCacheProperties;
import io.camunda.connector.agenticai.aiagent.memory.conversation.awsagentcore.DefaultBedrockAgentCoreClientFactory;
import io.camunda.connector.agenticai.aiagent.proxy.aws.AwsSdkHttpProxySupport;
import io.camunda.connector.agenticai.aiagent.proxy.azure.AzureHttpProxySupport;
import io.camunda.connector.agenticai.aiagent.request.MemoryStorageTemplateConfiguration.AwsAgentCoreAuthentication.AwsStaticCredentialsAuthentication;
import io.camunda.connector.agenticai.aiagent.request.MemoryStorageTemplateConfiguration.AwsAgentCoreMemoryStorageConfiguration;
import io.camunda.connector.agenticai.common.configuration.AgenticAiCommonAutoConfiguration;
import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.util.function.ThrowingConsumer;
import uk.org.webcompere.systemstubs.environment.EnvironmentVariables;
import uk.org.webcompere.systemstubs.jupiter.SystemStub;
import uk.org.webcompere.systemstubs.jupiter.SystemStubsExtension;

/**
 * Only the {@code CONNECTOR_HTTP_PLAIN_PROXY_*} and {@code CONNECTOR_HTTPS_PLAIN_PROXY_*} variables
 * are set, and the proxy support classes are built from the auto-configured {@link
 * AgenticAiHttpProxySupport}, as the Spring wiring does.
 */
@ExtendWith(SystemStubsExtension.class)
class PlainProxyVariablesRoutingTest {

  @SystemStub private EnvironmentVariables environment;

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          .withConfiguration(AutoConfigurations.of(AgenticAiCommonAutoConfiguration.class));

  @Test
  void jdkHttpClientRoutesThroughPlainProxy() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}")) {
      withPlainProxy(
          fakeProxy,
          httpProxySupport -> {
            final var client = httpProxySupport.getJdkHttpClientProxyConfigurator().newHttpClient();
            fakeProxy.assertRoutes(
                "GET http://192.0.2.1:1/jdk", () -> send(client, "http://192.0.2.1:1/jdk"));
          });
    }
  }

  @Test
  void okHttpClientRoutesThroughPlainProxy() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}")) {
      withPlainProxy(
          fakeProxy,
          httpProxySupport -> {
            final var proxy =
                httpProxySupport
                    .okHttpProxy(URI.create("http://192.0.2.1:1/okhttp"))
                    .orElseThrow()
                    .proxy();
            final var client = new OkHttpClient.Builder().proxy(proxy).build();
            fakeProxy.assertRoutes(
                "GET http://192.0.2.1:1/okhttp",
                () ->
                    client
                        .newCall(new Request.Builder().url("http://192.0.2.1:1/okhttp").build())
                        .execute()
                        .close());
          });
    }
  }

  @Test
  void awsSdkClientRoutesThroughPlainProxy() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}")) {
      withPlainProxy(
          fakeProxy,
          httpProxySupport -> {
            final var factory =
                new DefaultBedrockAgentCoreClientFactory(
                    new AwsSdkHttpProxySupport(httpProxySupport.getProxyConfiguration()));
            final var config =
                new AwsAgentCoreMemoryStorageConfiguration(
                    "us-east-1",
                    "http://192.0.2.1:1",
                    new AwsStaticCredentialsAuthentication("AKIAEXAMPLE", "secretExampleKey"),
                    "memory-id",
                    "actor-id");
            fakeProxy.assertRoutes(
                "GET http://192.0.2.1:1/memories/memory-id/actor/actor-id/sessions/session-id/events/event-id HTTP/1.1",
                () -> {
                  try (var client = factory.createClient(config)) {
                    client.getEvent(request ->
                        request
                            .memoryId("memory-id")
                            .actorId("actor-id")
                            .sessionId("session-id")
                            .eventId("event-id"));
                  }
                });
          });
    }
  }

  @Test
  void azureSdkClientRoutesThroughPlainProxy() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}")) {
      withPlainProxy(
          fakeProxy,
          httpProxySupport -> {
            final var factory =
                new EntraIdTokenCredentialFactory(
                    new AzureHttpProxySupport(httpProxySupport.getProxyConfiguration()),
                    new CredentialCacheProperties(true, 100L, Duration.ofMinutes(10)));
            final var credential =
                factory.clientCredentials(
                    "tenant-id",
                    "client-id",
                    "client-secret",
                    "https://192.0.2.1:1",
                    Duration.ofSeconds(5));
            fakeProxy.assertRoutes(
                "CONNECT ",
                () ->
                    credential.getTokenSync(
                        new TokenRequestContext().addScopes("https://example.com/.default")));
          });
    }
  }

  @Test
  void langChain4JHttpClientRoutesThroughPlainProxy() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}")) {
      withPlainProxy(
          fakeProxy,
          httpProxySupport -> {
            final var httpClient =
                new ChatModelHttpProxySupport(httpProxySupport.getJdkHttpClientProxyConfigurator())
                    .createJdkHttpClientBuilder()
                    .httpClientBuilder()
                    .build();
            fakeProxy.assertRoutes(
                "GET http://192.0.2.1:1/langchain4j",
                () -> send(httpClient, "http://192.0.2.1:1/langchain4j"));
          });
    }
  }

  private void withPlainProxy(
      FakeProxyServer fakeProxy, ThrowingConsumer<AgenticAiHttpProxySupport> test) {
    environment.set("CONNECTOR_HTTP_PLAIN_PROXY_HOST", "127.0.0.1");
    environment.set("CONNECTOR_HTTPS_PLAIN_PROXY_HOST", "127.0.0.1");
    environment.set(
        "CONNECTOR_HTTPS_PLAIN_PROXY_PORT",
        String.valueOf(
            fakeProxy.toProxyConfiguration().getProxyDetails("http").orElseThrow().port()));
    environment.set(
        "CONNECTOR_HTTP_PLAIN_PROXY_PORT",
        String.valueOf(
            fakeProxy.toProxyConfiguration().getProxyDetails("http").orElseThrow().port()));
    contextRunner.run(context -> test.accept(context.getBean(AgenticAiHttpProxySupport.class)));
  }

  private static void send(HttpClient client, String url) throws Exception {
    client.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), BodyHandlers.discarding());
  }
}
