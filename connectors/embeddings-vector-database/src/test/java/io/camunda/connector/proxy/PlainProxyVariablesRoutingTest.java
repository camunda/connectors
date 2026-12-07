/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.proxy;

import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import io.camunda.connector.action.DefaultActionProcessor;
import io.camunda.connector.action.embed.DefaultEmbeddingActionProcessor;
import io.camunda.connector.action.retrieve.DefaultRetrievingActionProcessor;
import io.camunda.connector.embeddingmodel.DefaultEmbeddingModelFactory;
import io.camunda.connector.embeddingstore.ElasticsearchVectorStoreFactory;
import io.camunda.connector.embeddingstore.OpenSearchVectorStoreFactory;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.model.embedding.models.AzureOpenAiEmbeddingModelProvider;
import io.camunda.connector.model.embedding.models.AzureOpenAiEmbeddingModelProvider.AzureAuthentication.AzureApiKeyAuthentication;
import io.camunda.connector.model.embedding.models.BedrockDimensions;
import io.camunda.connector.model.embedding.models.BedrockEmbeddingModelProvider;
import io.camunda.connector.model.embedding.models.BedrockModels;
import io.camunda.connector.model.embedding.models.OpenAiEmbeddingModelProvider;
import io.camunda.connector.model.embedding.vector.store.AmazonManagedOpenSearchVectorStore;
import io.camunda.connector.model.embedding.vector.store.ElasticsearchVectorStore;
import io.camunda.connector.model.embedding.vector.store.OpenSearchVectorStore;
import io.camunda.connector.test.utils.proxy.RecordingProxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.MockedConstruction;
import org.mockito.Mockito;
import uk.org.webcompere.systemstubs.environment.EnvironmentVariables;
import uk.org.webcompere.systemstubs.jupiter.SystemStub;
import uk.org.webcompere.systemstubs.jupiter.SystemStubsExtension;

/**
 * Only the {@code CONNECTOR_HTTP_PLAIN_PROXY_*} and {@code CONNECTOR_HTTPS_PLAIN_PROXY_*} variables
 * are set, and the factories are built with the proxy configuration that {@link
 * DefaultActionProcessor} creates, as the connector does. Every target host cannot be resolved
 * ({@code *.invalid}), so a request line recorded by the proxy shows that the client connected
 * through it.
 */
@ExtendWith(SystemStubsExtension.class)
class PlainProxyVariablesRoutingTest {

  private static final Duration AWAIT_TIMEOUT = Duration.ofSeconds(15);

  private static final EmbeddingSearchRequest SEARCH_REQUEST =
      EmbeddingSearchRequest.builder()
          .queryEmbedding(Embedding.from(new float[] {0.1f, 0.2f}))
          .maxResults(1)
          .build();

  @SystemStub private EnvironmentVariables environment;

  private RecordingProxy proxy;
  private ProxyConfiguration proxyConfiguration;

  @BeforeEach
  void setUp() {
    proxy = RecordingProxy.start();
    for (var scheme : List.of("HTTP", "HTTPS")) {
      environment.set("CONNECTOR_" + scheme + "_PLAIN_PROXY_HOST", proxy.host());
      environment.set("CONNECTOR_" + scheme + "_PLAIN_PROXY_PORT", String.valueOf(proxy.port()));
    }
    proxyConfiguration = proxyConfigurationOfActionProcessor();
  }

  @AfterEach
  void tearDown() {
    proxy.close();
  }

  @Test
  void openAiEmbeddingModelRoutesThroughPlainProxy() throws Exception {
    final var provider =
        new OpenAiEmbeddingModelProvider(
            new OpenAiEmbeddingModelProvider.Configuration(
                "api-key", "model", null, null, null, 1, null, "http://openai.invalid/v1/"));

    final var model =
        new DefaultEmbeddingModelFactory(proxyConfiguration).createEmbeddingModel(provider);

    runInBackground(() -> model.embed("Hello"));

    assertProxyReceivedRequestFor("openai.invalid");
  }

  @Test
  void azureOpenAiEmbeddingModelRoutesThroughPlainProxy() throws Exception {
    final var provider =
        new AzureOpenAiEmbeddingModelProvider(
            new AzureOpenAiEmbeddingModelProvider.Configuration(
                "https://azure-openai.invalid",
                new AzureApiKeyAuthentication("api-key"),
                "deployment",
                null,
                1,
                null));

    final var model =
        new DefaultEmbeddingModelFactory(proxyConfiguration).createEmbeddingModel(provider);

    runInBackground(() -> model.embed("Hello"));

    assertProxyReceivedRequestFor("azure-openai.invalid");
  }

  @Test
  void bedrockEmbeddingModelRoutesThroughPlainProxy() throws Exception {
    final var provider =
        new BedrockEmbeddingModelProvider(
            new BedrockEmbeddingModelProvider.Configuration(
                "access-key",
                "secret-key",
                "us-east-1",
                BedrockModels.TitanEmbedTextV2,
                null,
                BedrockDimensions.D1024,
                false,
                1));

    final var model =
        new DefaultEmbeddingModelFactory(proxyConfiguration).createEmbeddingModel(provider);

    runInBackground(() -> model.embed("Hello"));

    assertProxyReceivedRequestFor("bedrock-runtime.us-east-1.amazonaws.com");
  }

  @Test
  void elasticsearchVectorStoreRoutesThroughPlainProxy() throws Exception {
    final var store =
        new ElasticsearchVectorStore(
            new ElasticsearchVectorStore.Configuration(
                "http://elasticsearch.invalid:9200", null, null, "index"));

    runInBackground(() ->
        new ElasticsearchVectorStoreFactory(proxyConfiguration)
            .createElasticsearchVectorStore(store)
            .search(SEARCH_REQUEST));

    assertProxyReceivedRequestFor("elasticsearch.invalid");
  }

  @Test
  void openSearchVectorStoreRoutesThroughPlainProxy() throws Exception {
    final var store =
        new OpenSearchVectorStore(
            new OpenSearchVectorStore.Configuration(
                "http://opensearch.invalid:9200", null, null, "index"));

    runInBackground(() ->
        new OpenSearchVectorStoreFactory(proxyConfiguration)
            .createOpenSearchVectorStore(store)
            .search(SEARCH_REQUEST));

    assertProxyReceivedRequestFor("opensearch.invalid");
  }

  @Test
  void amazonManagedOpenSearchVectorStoreRoutesThroughPlainProxy() throws Exception {
    final var store =
        new AmazonManagedOpenSearchVectorStore(
            new AmazonManagedOpenSearchVectorStore.Configuration(
                "access-key", "secret-key", "amazon-opensearch.invalid", "us-east-1", "index"));

    runInBackground(() ->
        new OpenSearchVectorStoreFactory(proxyConfiguration)
            .createAmazonManagedOpenSearchVectorStore(store)
            .search(SEARCH_REQUEST));

    assertProxyReceivedRequestFor("amazon-opensearch.invalid");
  }

  /** The proxy configuration that the production wiring of the connector creates. */
  private static ProxyConfiguration proxyConfigurationOfActionProcessor() {
    final List<ProxyConfiguration> captured = new ArrayList<>();
    try (MockedConstruction<DefaultEmbeddingActionProcessor> embedding =
            Mockito.mockConstruction(
                DefaultEmbeddingActionProcessor.class,
                (mock, context) -> captured.add((ProxyConfiguration) context.arguments().get(0)));
        MockedConstruction<DefaultRetrievingActionProcessor> retrieving =
            Mockito.mockConstruction(DefaultRetrievingActionProcessor.class)) {
      new DefaultActionProcessor();
    }
    assertThat(captured).hasSize(1);
    return captured.get(0);
  }

  private void assertProxyReceivedRequestFor(String targetHost) throws InterruptedException {
    await(() -> proxy.requestLines().stream().anyMatch(line -> line.contains(targetHost)));
    assertThat(proxy.requestLines())
        .as("request lines recorded by the proxy")
        .anyMatch(line -> line.contains(targetHost));
  }

  /** The proxy rejects every request, so the call fails after the proxy recorded it. */
  private static void runInBackground(Runnable call) {
    final var thread =
        new Thread(() -> {
          try {
            call.run();
          } catch (RuntimeException | LinkageError ignored) {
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
}
