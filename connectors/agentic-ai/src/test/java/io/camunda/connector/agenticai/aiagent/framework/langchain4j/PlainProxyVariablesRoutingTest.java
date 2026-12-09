/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.framework.langchain4j;

import static org.assertj.core.api.Assertions.assertThat;

import com.azure.core.credential.TokenCredential;
import com.azure.core.credential.TokenRequestContext;
import dev.langchain4j.model.azure.AzureOpenAiChatModel;
import io.camunda.connector.agenticai.aiagent.framework.langchain4j.configuration.AgenticAiLangchain4JFrameworkConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.provider.AnthropicProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.provider.AnthropicProviderConfiguration.AnthropicAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.provider.AnthropicProviderConfiguration.AnthropicConnection;
import io.camunda.connector.agenticai.aiagent.model.request.provider.AnthropicProviderConfiguration.AnthropicModel;
import io.camunda.connector.agenticai.aiagent.model.request.provider.AzureOpenAiProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.provider.AzureOpenAiProviderConfiguration.AzureAuthentication.AzureApiKeyAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.provider.AzureOpenAiProviderConfiguration.AzureAuthentication.AzureClientCredentialsAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.provider.AzureOpenAiProviderConfiguration.AzureOpenAiConnection;
import io.camunda.connector.agenticai.aiagent.model.request.provider.BedrockProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.provider.BedrockProviderConfiguration.AwsAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.provider.BedrockProviderConfiguration.BedrockConnection;
import io.camunda.connector.agenticai.aiagent.model.request.provider.BedrockProviderConfiguration.BedrockModel;
import io.camunda.connector.agenticai.aiagent.model.request.provider.OpenAiCompatibleProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.provider.OpenAiCompatibleProviderConfiguration.OpenAiCompatibleAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.provider.OpenAiCompatibleProviderConfiguration.OpenAiCompatibleConnection;
import io.camunda.connector.agenticai.aiagent.model.request.provider.OpenAiCompatibleProviderConfiguration.OpenAiCompatibleModel;
import io.camunda.connector.agenticai.aiagent.model.request.provider.OpenAiProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.provider.OpenAiProviderConfiguration.OpenAiAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.provider.OpenAiProviderConfiguration.OpenAiConnection;
import io.camunda.connector.agenticai.aiagent.model.request.provider.OpenAiProviderConfiguration.OpenAiModel;
import io.camunda.connector.agenticai.aiagent.model.request.provider.ProviderConfiguration;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsAutoConfiguration;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties;
import io.camunda.connector.agenticai.common.AgenticAiHttpProxySupport;
import io.camunda.connector.test.utils.proxy.RecordingProxy;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.function.BooleanSupplier;
import okhttp3.Request;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import uk.org.webcompere.systemstubs.environment.EnvironmentVariables;
import uk.org.webcompere.systemstubs.jupiter.SystemStub;
import uk.org.webcompere.systemstubs.jupiter.SystemStubsExtension;

/**
 * Only the {@code CONNECTOR_HTTP_PLAIN_PROXY_*} and {@code CONNECTOR_HTTPS_PLAIN_PROXY_*} variables
 * are set, and the chat model factory is built from the proxy support beans of the auto
 * configuration, as the Spring wiring does. Every target host cannot be resolved ({@code
 * *.invalid}), so a request line recorded by the proxy shows that the client of the provider
 * connected through it.
 */
@ExtendWith(SystemStubsExtension.class)
class PlainProxyVariablesRoutingTest {

  private static final Duration AWAIT_TIMEOUT = Duration.ofSeconds(15);

  @SystemStub private EnvironmentVariables environment;

  private RecordingProxy proxy;
  private ChatModelHttpProxySupport chatModelProxySupport;
  private ChatModelFactory chatModelFactory;

  @BeforeEach
  void setUp() {
    proxy = RecordingProxy.start();
    for (var scheme : List.of("HTTP", "HTTPS")) {
      environment.set("CONNECTOR_" + scheme + "_PLAIN_PROXY_HOST", proxy.host());
      environment.set("CONNECTOR_" + scheme + "_PLAIN_PROXY_PORT", String.valueOf(proxy.port()));
    }

    final var properties =
        new Binder(List.of())
            .bindOrCreate(
                "camunda.connector.agenticai",
                Bindable.of(AgenticAiConnectorsConfigurationProperties.class));
    final AgenticAiHttpProxySupport httpProxySupport =
        new AgenticAiConnectorsAutoConfiguration().agenticAiHttpProxySupport(properties);
    final var frameworkConfiguration = new AgenticAiLangchain4JFrameworkConfiguration();
    chatModelProxySupport =
        frameworkConfiguration.langchain4JChatModelHttpProxySupport(httpProxySupport);
    chatModelFactory = frameworkConfiguration.langchain4JChatModelFactory(chatModelProxySupport);
  }

  @AfterEach
  void tearDown() {
    proxy.close();
  }

  @Test
  void anthropicRoutesThroughPlainProxy() throws Exception {
    final var configuration =
        new AnthropicProviderConfiguration(
            new AnthropicConnection(
                "http://anthropic.invalid/v1",
                new AnthropicAuthentication("api-key"),
                new AnthropicModel("model", null)));

    chatAndAwaitProxyRequestFor(configuration, "anthropic.invalid");
  }

  @Test
  void openAiRoutesThroughPlainProxy() throws Exception {
    final var configuration =
        new OpenAiProviderConfiguration(
            new OpenAiConnection(
                new OpenAiAuthentication("api-key", null, null), new OpenAiModel("model", null)));

    // the OpenAI provider has no endpoint setting, so the default host is the target
    chatAndAwaitProxyRequestFor(configuration, "api.openai.com");
  }

  @Test
  void openAiCompatibleRoutesThroughPlainProxy() throws Exception {
    final var configuration =
        new OpenAiCompatibleProviderConfiguration(
            new OpenAiCompatibleConnection(
                "http://openai-compatible.invalid/v1",
                new OpenAiCompatibleAuthentication("api-key"),
                null,
                new OpenAiCompatibleModel("model", null)));

    chatAndAwaitProxyRequestFor(configuration, "openai-compatible.invalid");
  }

  @Test
  void azureOpenAiWithApiKeyRoutesThroughPlainProxy() throws Exception {
    final var configuration =
        new AzureOpenAiProviderConfiguration(
            new AzureOpenAiConnection(
                "https://azure-openai.invalid",
                new AzureApiKeyAuthentication("api-key"),
                new AzureOpenAiProviderConfiguration.AzureOpenAiModel("gpt-4o", null)));

    chatAndAwaitProxyRequestFor(configuration, "azure-openai.invalid");
  }

  @Test
  void azureOpenAiClientSecretTokenRequestRoutesThroughPlainProxy() throws Exception {
    final var configuration =
        new AzureOpenAiProviderConfiguration(
            new AzureOpenAiConnection(
                "https://azure-openai.invalid",
                new AzureClientCredentialsAuthentication(
                    "client-id", "client-secret", "tenant-id", "https://login.invalid"),
                new AzureOpenAiProviderConfiguration.AzureOpenAiModel("gpt-4o", null)));

    final var chatModelBuilder = Mockito.spy(AzureOpenAiChatModel.builder());
    try (var chatModel =
        Mockito.mockStatic(AzureOpenAiChatModel.class, Answers.CALLS_REAL_METHODS)) {
      chatModel.when(AzureOpenAiChatModel::builder).thenReturn(chatModelBuilder);
      chatModelFactory.createChatModel(configuration);
    }
    final var captor = ArgumentCaptor.forClass(TokenCredential.class);
    Mockito.verify(chatModelBuilder).tokenCredential(captor.capture());
    final var tokenCredential = captor.getValue();

    runInBackground(() ->
        tokenCredential.getTokenSync(
            new TokenRequestContext().addScopes("https://example.com/.default")));

    assertProxyReceivedRequestFor("login.invalid");
  }

  @Test
  void bedrockRoutesThroughPlainProxy() throws Exception {
    final var configuration =
        new BedrockProviderConfiguration(
            new BedrockConnection(
                "eu-west-1",
                "http://bedrock.invalid",
                new AwsAuthentication.AwsStaticCredentialsAuthentication(
                    "access-key", "secret-key"),
                new BedrockModel("model", null)));

    chatAndAwaitProxyRequestFor(configuration, "bedrock.invalid");
  }

  @Test
  void googleGenAiHttpClientRoutesThroughPlainProxy() throws Exception {
    final var httpClient =
        chatModelProxySupport.createGoogleGenAiHttpClient(null, "us-central1").orElseThrow();

    runInBackground(() ->
        httpClient
            .newCall(new Request.Builder().url("http://vertex-ai.invalid/v1").build())
            .execute()
            .close());

    assertProxyReceivedRequestFor("vertex-ai.invalid");
  }

  @Test
  void jdkHttpClientOfLangchain4JModelsRoutesThroughPlainProxy() throws Exception {
    final var httpClient =
        chatModelProxySupport.createJdkHttpClientBuilder().httpClientBuilder().build();

    runInBackground(() ->
        httpClient.send(
            HttpRequest.newBuilder(URI.create("http://langchain4j.invalid/v1")).GET().build(),
            HttpResponse.BodyHandlers.discarding()));

    assertProxyReceivedRequestFor("langchain4j.invalid");
  }

  private void chatAndAwaitProxyRequestFor(ProviderConfiguration configuration, String targetHost)
      throws InterruptedException {
    final var chatModel = chatModelFactory.createChatModel(configuration);

    runInBackground(() -> chatModel.chat("Hello"));

    assertProxyReceivedRequestFor(targetHost);
  }

  private void assertProxyReceivedRequestFor(String targetHost) throws InterruptedException {
    await(() -> proxy.requestLines().stream().anyMatch(line -> line.contains(targetHost)));
    assertThat(proxy.requestLines())
        .as("request lines recorded by the proxy")
        .anyMatch(line -> line.contains(targetHost));
  }

  /** The proxy rejects every request, so the call fails after the proxy recorded it. */
  private static void runInBackground(ThrowingRunnable call) {
    final var thread =
        new Thread(() -> {
          try {
            call.run();
          } catch (Exception | LinkageError ignored) {
            // expected: the proxy answers every request with an error
          }
        });
    thread.setDaemon(true);
    thread.start();
  }

  private static void await(BooleanSupplier condition) throws InterruptedException {
    final long deadline = System.nanoTime() + AWAIT_TIMEOUT.toNanos();
    while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
      Thread.sleep(20);
    }
  }

  @FunctionalInterface
  private interface ThrowingRunnable {
    void run() throws IOException, InterruptedException;
  }
}
