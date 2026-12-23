/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.embeddingstore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.azure.core.credential.TokenCredential;
import com.azure.core.credential.TokenRequestContext;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import io.camunda.connector.http.client.proxy.EnvironmentProxyConfiguration;
import io.camunda.connector.model.embedding.vector.store.AzureAiSearchVectorStore;
import io.camunda.connector.model.embedding.vector.store.AzureAuthentication;
import io.camunda.connector.model.operation.EmbedDocumentOperation;
import io.camunda.connector.model.operation.RetrieveDocumentOperation;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import uk.org.webcompere.systemstubs.environment.EnvironmentVariables;
import uk.org.webcompere.systemstubs.jupiter.SystemStub;
import uk.org.webcompere.systemstubs.jupiter.SystemStubsExtension;

@ExtendWith(SystemStubsExtension.class)
class AzureVectorStoreFactoryProxyTest {

  private static final String AI_SEARCH_HOST = "vector-db.search.example.test";

  private static final AzureAiSearchVectorStore AI_SEARCH_VECTOR_STORE =
      new AzureAiSearchVectorStore(
          new AzureAiSearchVectorStore.Configuration(
              "https://" + AI_SEARCH_HOST,
              new AzureAuthentication.AzureApiKeyAuthentication("api-key"),
              "searchindex"));

  @SystemStub private EnvironmentVariables environment;

  private final EmbeddingModel model = mock(EmbeddingModel.class);

  @Test
  void routesEntraIdTokenRequestThroughConnectorProxy() throws Exception {
    try (var proxy = new FakeProxyServer(null, null, "")) {
      TokenCredential credential =
          new AzureVectorStoreFactory(proxy.toProxyConfiguration())
              .buildClientSecretCredential(
                  new AzureAuthentication.AzureClientCredentialsAuthentication(
                      "client-id", "client-secret", "tenant-id", null));

      proxy.assertRoutes(
          "CONNECT login.microsoftonline.com:443",
          () ->
              credential.getTokenSync(new TokenRequestContext().addScopes("api://test/.default")));
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"CONNECTOR_HTTPS_PROXY", "CONNECTOR_HTTPS_PLAIN_PROXY"})
  void routesAiSearchRequestThroughConnectorProxy(String variablePrefix) throws Exception {
    try (var proxy = new FakeProxyServer(null, null, "")) {
      final var store =
          factoryWithProxyVariables(proxy, variablePrefix)
              .createAiSearchVectorStore(
                  AI_SEARCH_VECTOR_STORE, model, mock(RetrieveDocumentOperation.class));

      proxy.assertRoutes(
          "CONNECT " + AI_SEARCH_HOST + ":443",
          () ->
              store.search(
                  EmbeddingSearchRequest.builder()
                      .queryEmbedding(Embedding.from(new float[] {0.1f, 0.2f, 0.3f}))
                      .build()));
    }
  }

  @Test
  void sendsTheConnectorProxyCredentialsWithAiSearchRequests() throws Exception {
    try (var proxy = new FakeProxyServer("proxy-user", "proxy-password", "")) {
      final var store =
          new AzureVectorStoreFactory(proxy.toProxyConfiguration())
              .createAiSearchVectorStore(
                  AI_SEARCH_VECTOR_STORE, model, mock(RetrieveDocumentOperation.class));

      proxy.assertRoutes(
          "CONNECT " + AI_SEARCH_HOST + ":443",
          () ->
              store.search(
                  EmbeddingSearchRequest.builder()
                      .queryEmbedding(Embedding.from(new float[] {0.1f, 0.2f, 0.3f}))
                      .build()));

      // the fake proxy answers 407 to a request without the header; wait for the authenticated one
      final var deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
      while (proxy.lastProxyAuthorizationHeader() == null && System.nanoTime() < deadline) {
        Thread.sleep(10);
      }
      assertThat(proxy.lastProxyAuthorizationHeader())
          .isEqualTo(
              "Basic "
                  + Base64.getEncoder()
                      .encodeToString(
                          "proxy-user:proxy-password".getBytes(StandardCharsets.UTF_8)));
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"CONNECTOR_HTTPS_PROXY", "CONNECTOR_HTTPS_PLAIN_PROXY"})
  void routesAiSearchDocumentUploadThroughConnectorProxy(String variablePrefix) throws Exception {
    try (var proxy = new FakeProxyServer(null, null, "")) {
      final var store =
          factoryWithProxyVariables(proxy, variablePrefix)
              .createAiSearchVectorStore(
                  AI_SEARCH_VECTOR_STORE, model, mock(RetrieveDocumentOperation.class));

      proxy.assertRoutes(
          "CONNECT " + AI_SEARCH_HOST + ":443",
          () ->
              store.add(
                  Embedding.from(new float[] {0.1f, 0.2f, 0.3f}), TextSegment.from("content")));
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"CONNECTOR_HTTPS_PROXY", "CONNECTOR_HTTPS_PLAIN_PROXY"})
  void routesAiSearchIndexRequestOnEmbedThroughConnectorProxy(String variablePrefix)
      throws Exception {
    when(model.dimension()).thenReturn(3);
    try (var proxy = new FakeProxyServer(null, null, "")) {
      final var factory = factoryWithProxyVariables(proxy, variablePrefix);

      proxy.assertRoutes(
          "CONNECT " + AI_SEARCH_HOST + ":443",
          () ->
              factory.createAiSearchVectorStore(
                  AI_SEARCH_VECTOR_STORE, model, mock(EmbedDocumentOperation.class)));
    }
  }

  private AzureVectorStoreFactory factoryWithProxyVariables(
      FakeProxyServer proxy, String variablePrefix) {
    final var port = proxy.toProxyConfiguration().getProxyDetails("https").orElseThrow().port();
    environment.set(variablePrefix + "_HOST", "127.0.0.1");
    environment.set(variablePrefix + "_PORT", String.valueOf(port));
    return new AzureVectorStoreFactory(EnvironmentProxyConfiguration.withPlainProxySupport());
  }
}
