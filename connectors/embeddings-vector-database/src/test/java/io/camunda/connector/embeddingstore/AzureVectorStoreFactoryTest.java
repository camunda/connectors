/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.embeddingstore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.notNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import com.azure.core.client.traits.HttpTrait;
import com.azure.core.client.traits.KeyCredentialTrait;
import com.azure.core.client.traits.TokenCredentialTrait;
import com.azure.core.credential.AzureKeyCredential;
import com.azure.core.credential.KeyCredential;
import com.azure.core.credential.TokenCredential;
import com.azure.core.http.HttpClient;
import com.azure.cosmos.models.CosmosVectorDataType;
import com.azure.cosmos.models.CosmosVectorDistanceFunction;
import com.azure.cosmos.models.CosmosVectorEmbeddingPolicy;
import com.azure.cosmos.models.CosmosVectorIndexType;
import com.azure.cosmos.models.IncludedPath;
import com.azure.cosmos.models.IndexingMode;
import com.azure.cosmos.models.IndexingPolicy;
import com.azure.identity.ClientSecretCredential;
import com.azure.search.documents.SearchClientBuilder;
import com.azure.search.documents.indexes.SearchIndexClient;
import com.azure.search.documents.indexes.SearchIndexClientBuilder;
import com.azure.search.documents.indexes.models.SearchIndex;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.azure.cosmos.nosql.AzureCosmosDbNoSqlEmbeddingStore;
import dev.langchain4j.store.embedding.azure.search.AzureAiSearchEmbeddingStore;
import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.model.embedding.vector.store.AzureAiSearchVectorStore;
import io.camunda.connector.model.embedding.vector.store.AzureAuthentication;
import io.camunda.connector.model.embedding.vector.store.AzureCosmosDbNoSqlVectorStore;
import io.camunda.connector.model.operation.EmbedDocumentOperation;
import io.camunda.connector.model.operation.RetrieveDocumentOperation;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

class AzureVectorStoreFactoryTest {

  private static final String AI_SEARCH_ENDPOINT = "https://your-search-service.search.windows.net";

  AzureVectorStoreFactory factory = new AzureVectorStoreFactory(ProxyConfiguration.NONE);

  @Nested
  class AzureCosmosDbNoSqlVectorStoreTests {

    @Test
    void createsAzureCosmosDbNoSqlVectorStore() {
      final var mockModel = Mockito.mock(EmbeddingModel.class);
      when(mockModel.dimension()).thenReturn(512);
      final var azureCosmosDbNoSqlVectorStore =
          new AzureCosmosDbNoSqlVectorStore(
              new AzureCosmosDbNoSqlVectorStore.Configuration(
                  "https://example.documents.azure.com:443/",
                  new AzureAuthentication.AzureApiKeyAuthentication("api-key"),
                  "database-name",
                  "container-name",
                  AzureCosmosDbNoSqlVectorStore.ConsistencyLevel.STRONG,
                  AzureCosmosDbNoSqlVectorStore.DistanceFunction.COSINE,
                  AzureCosmosDbNoSqlVectorStore.IndexType.FLAT));

      testAzureCosmosDbNoSqlEmbeddingStoreCreation(azureCosmosDbNoSqlVectorStore, mockModel);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"https://login.microsoft.com/"})
    void createsAzureCosmosDbNoSqlVectorStoreWithClientCredentials(String authorityHost) {
      final var mockModel = Mockito.mock(EmbeddingModel.class);
      when(mockModel.dimension()).thenReturn(512);
      final var azureCosmosDbNoSqlVectorStore =
          new AzureCosmosDbNoSqlVectorStore(
              new AzureCosmosDbNoSqlVectorStore.Configuration(
                  "https://example.documents.azure.com:443/",
                  new AzureAuthentication.AzureClientCredentialsAuthentication(
                      "client-id", "client-secret", "tenant-id", authorityHost),
                  "database-name",
                  "container-name",
                  AzureCosmosDbNoSqlVectorStore.ConsistencyLevel.STRONG,
                  AzureCosmosDbNoSqlVectorStore.DistanceFunction.COSINE,
                  AzureCosmosDbNoSqlVectorStore.IndexType.FLAT));

      testAzureCosmosDbNoSqlEmbeddingStoreCreation(azureCosmosDbNoSqlVectorStore, mockModel);
    }

    private void testAzureCosmosDbNoSqlEmbeddingStoreCreation(
        AzureCosmosDbNoSqlVectorStore vectorStore, EmbeddingModel mockModel) {
      var builder = spy(AzureCosmosDbNoSqlEmbeddingStore.builder());
      try (var mockStore =
          mockStatic(AzureCosmosDbNoSqlEmbeddingStore.class, Answers.CALLS_REAL_METHODS)) {
        mockStore.when(AzureCosmosDbNoSqlEmbeddingStore::builder).thenReturn(builder);

        AzureCosmosDbNoSqlEmbeddingStore builtMockStore =
            mock(AzureCosmosDbNoSqlEmbeddingStore.class);
        doReturn(builtMockStore).when(builder).build();
        ArgumentCaptor<CosmosVectorEmbeddingPolicy> embeddingPolicyCaptor =
            ArgumentCaptor.forClass(CosmosVectorEmbeddingPolicy.class);

        ClosableEmbeddingStore<TextSegment> embeddingStore =
            factory.createCosmosDbNoSqlVectorStore(vectorStore, mockModel);
        verify(builder).build();

        verify(builder).endpoint(vectorStore.azureCosmosDbNoSql().endpoint());
        verify(builder).databaseName(vectorStore.azureCosmosDbNoSql().databaseName());
        verify(builder).containerName(vectorStore.azureCosmosDbNoSql().containerName());

        verify(builder).cosmosVectorEmbeddingPolicy(embeddingPolicyCaptor.capture());
        assertThat(embeddingPolicyCaptor.getValue().getVectorEmbeddings().size()).isEqualTo(1);
        var embedding = embeddingPolicyCaptor.getValue().getVectorEmbeddings().getFirst();
        assertThat(embedding.getPath())
            .isEqualTo(AzureVectorStoreFactory.COSMOS_DB_VECTOR_EMBEDDING_PATH);
        assertThat(embedding.getDataType()).isEqualTo(CosmosVectorDataType.FLOAT32);
        assertThat(embedding.getEmbeddingDimensions()).isEqualTo(mockModel.dimension());
        assertThat(embedding.getDistanceFunction()).isEqualTo(CosmosVectorDistanceFunction.COSINE);

        ArgumentCaptor<IndexingPolicy> indexingPolicyCaptor =
            ArgumentCaptor.forClass(IndexingPolicy.class);
        verify(builder).indexingPolicy(indexingPolicyCaptor.capture());
        var indexingPolicy = indexingPolicyCaptor.getValue();
        assertThat(indexingPolicy.getIndexingMode()).isEqualTo(IndexingMode.CONSISTENT);
        assertThat(indexingPolicy.getIncludedPaths())
            .extracting(IncludedPath::getPath)
            .containsExactly("/*");
        // Verify vector index spec is set up
        assertThat(indexingPolicy.getVectorIndexes()).hasSize(1);
        var vectorIndex = indexingPolicy.getVectorIndexes().getFirst();
        assertThat(vectorIndex.getPath())
            .isEqualTo(AzureVectorStoreFactory.COSMOS_DB_VECTOR_EMBEDDING_PATH);
        assertThat(vectorIndex.getType()).isEqualTo(CosmosVectorIndexType.FLAT.toString());

        verify(builder).partitionKeyPath(AzureVectorStoreFactory.COSMOS_DB_PARTITION_KEY_PATH);
        verify(builder)
            .searchQueryType(
                dev.langchain4j.store.embedding.azure.cosmos.nosql.AzureCosmosDBSearchQueryType
                    .VECTOR);

        // Verify authentication set on the builder
        switch (vectorStore.azureCosmosDbNoSql().authentication()) {
          case AzureAuthentication.AzureApiKeyAuthentication(String apiKey) -> {
            verify(builder).apiKey(apiKey);
            verify(builder, never()).tokenCredential(any(TokenCredential.class));
          }
          case AzureAuthentication.AzureClientCredentialsAuthentication ignored -> {
            verify(builder).tokenCredential(any(TokenCredential.class));
            verify(builder, never()).apiKey(anyString());
          }
        }

        // Verify closeable store closes the underlying store
        embeddingStore.close();
        verify(builtMockStore).close();
      }
    }
  }

  @Nested
  class AzureAiSearchVectorStoreTests {

    private final EmbeddingModel model = mock(EmbeddingModel.class);

    @Test
    void createsAzureAiSearchVectorStoreWithoutConnectorProxy() {
      final var store =
          factory.createAiSearchVectorStore(
              aiSearchVectorStore(new AzureAuthentication.AzureApiKeyAuthentication("api-key")),
              model,
              mock(RetrieveDocumentOperation.class));

      assertThat(store.getEmbeddingStore())
          .isInstanceOf(AzureAiSearchHttpClientEmbeddingStore.class);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"https://login.microsoft.com/"})
    void createsAzureAiSearchVectorStoreWithClientCredentialsWithoutIndexRequest(
        String authorityHost) throws Exception {
      try (var proxy = new FakeProxyServer(null, null, "")) {
        final var store =
            new AzureVectorStoreFactory(proxy.toProxyConfiguration())
                .createAiSearchVectorStore(
                    aiSearchVectorStore(
                        new AzureAuthentication.AzureClientCredentialsAuthentication(
                            "client-id", "client-secret", "tenant-id", authorityHost)),
                    model,
                    mock(RetrieveDocumentOperation.class));

        assertThat(store.getEmbeddingStore())
            .isInstanceOf(AzureAiSearchHttpClientEmbeddingStore.class);
        assertThat(proxy.lastRequestLine()).isNull();
      }
    }

    @Test
    void embedCreatesTheLangChain4jIndexDefinition() throws Exception {
      when(model.dimension()).thenReturn(512);
      final var indexClient = mock(SearchIndexClient.class);
      try (var ignored =
          mockConstruction(
              SearchIndexClientBuilder.class,
              withSettings().defaultAnswer(Answers.RETURNS_SELF),
              (builder, context) -> when(builder.buildClient()).thenReturn(indexClient))) {
        AzureAiSearchEmbeddingStore.builder()
            .endpoint(AI_SEARCH_ENDPOINT)
            .apiKey("api-key")
            .indexName("searchindex")
            .dimensions(512)
            .build();
        factory.createAiSearchVectorStore(
            aiSearchVectorStore(new AzureAuthentication.AzureApiKeyAuthentication("api-key")),
            model,
            mock(EmbedDocumentOperation.class));
      }

      final var indexes = ArgumentCaptor.forClass(SearchIndex.class);
      verify(indexClient, times(2)).createOrUpdateIndex(indexes.capture());
      assertThat(indexes.getAllValues().get(1).toJsonString())
          .isEqualTo(indexes.getAllValues().get(0).toJsonString());
    }

    @Test
    void passesTheApiKeyToTheSearchAndIndexClients() {
      for (var builder :
          retrieveStoreClientBuilders(
              new AzureAuthentication.AzureApiKeyAuthentication("api-key"))) {
        verify((KeyCredentialTrait<?>) builder)
            .credential(
                argThat((KeyCredential key) ->
                    key instanceof AzureKeyCredential azureKey
                        && azureKey.getKey().equals("api-key")));
        verify((TokenCredentialTrait<?>) builder, never()).credential(any(TokenCredential.class));
      }
    }

    @Test
    void passesTheTokenCredentialToTheSearchAndIndexClients() {
      for (var builder :
          retrieveStoreClientBuilders(
              new AzureAuthentication.AzureClientCredentialsAuthentication(
                  "client-id", "client-secret", "tenant-id", null))) {
        verify((TokenCredentialTrait<?>) builder).credential(any(ClientSecretCredential.class));
        verify((KeyCredentialTrait<?>) builder, never()).credential(any(KeyCredential.class));
      }
    }

    @Test
    void passesTheProxyHttpClientToTheSearchAndIndexClientsForEveryAuthentication() {
      final ProxyConfiguration proxyConfiguration =
          scheme ->
              Optional.of(
                  new ProxyConfiguration.ProxyDetails(scheme, "127.0.0.1", 3128, null, null));

      for (var authentication :
          List.of(
              new AzureAuthentication.AzureApiKeyAuthentication("api-key"),
              new AzureAuthentication.AzureClientCredentialsAuthentication(
                  "client-id", "client-secret", "tenant-id", null))) {
        for (var builder :
            retrieveStoreClientBuilders(
                new AzureVectorStoreFactory(proxyConfiguration), authentication)) {
          verify((HttpTrait<?>) builder).httpClient(notNull(HttpClient.class));
        }
      }
    }

    private List<Object> retrieveStoreClientBuilders(AzureAuthentication authentication) {
      return retrieveStoreClientBuilders(factory, authentication);
    }

    private List<Object> retrieveStoreClientBuilders(
        AzureVectorStoreFactory factory, AzureAuthentication authentication) {
      try (var searchBuilders =
              mockConstruction(
                  SearchClientBuilder.class, withSettings().defaultAnswer(Answers.RETURNS_SELF));
          var indexBuilders =
              mockConstruction(
                  SearchIndexClientBuilder.class,
                  withSettings().defaultAnswer(Answers.RETURNS_SELF))) {
        factory.createAiSearchVectorStore(
            aiSearchVectorStore(authentication), model, mock(RetrieveDocumentOperation.class));
        return List.of(
            searchBuilders.constructed().getLast(), indexBuilders.constructed().getLast());
      }
    }

    private static AzureAiSearchVectorStore aiSearchVectorStore(
        AzureAuthentication authentication) {
      return new AzureAiSearchVectorStore(
          new AzureAiSearchVectorStore.Configuration(
              AI_SEARCH_ENDPOINT, authentication, "searchindex"));
    }
  }
}
