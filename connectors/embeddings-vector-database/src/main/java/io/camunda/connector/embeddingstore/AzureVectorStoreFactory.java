/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.embeddingstore;

import com.azure.core.credential.AzureKeyCredential;
import com.azure.core.http.HttpClient;
import com.azure.core.util.HttpClientOptions;
import com.azure.cosmos.models.CosmosVectorDataType;
import com.azure.cosmos.models.CosmosVectorDistanceFunction;
import com.azure.cosmos.models.CosmosVectorEmbedding;
import com.azure.cosmos.models.CosmosVectorEmbeddingPolicy;
import com.azure.cosmos.models.CosmosVectorIndexSpec;
import com.azure.cosmos.models.CosmosVectorIndexType;
import com.azure.cosmos.models.IncludedPath;
import com.azure.cosmos.models.IndexingMode;
import com.azure.cosmos.models.IndexingPolicy;
import com.azure.identity.ClientSecretCredential;
import com.azure.identity.ClientSecretCredentialBuilder;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.azure.cosmos.nosql.AzureCosmosDBSearchQueryType;
import dev.langchain4j.store.embedding.azure.cosmos.nosql.AzureCosmosDbNoSqlEmbeddingStore;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.model.embedding.vector.store.AzureAiSearchVectorStore;
import io.camunda.connector.model.embedding.vector.store.AzureAuthentication;
import io.camunda.connector.model.embedding.vector.store.AzureCosmosDbNoSqlVectorStore;
import io.camunda.connector.model.operation.EmbedDocumentOperation;
import io.camunda.connector.model.operation.VectorDatabaseConnectorOperation;
import io.camunda.connector.util.ProxyUtil;
import java.net.URI;
import java.util.List;
import org.apache.commons.lang3.StringUtils;

public class AzureVectorStoreFactory {

  public static final String COSMOS_DB_VECTOR_EMBEDDING_PATH = "/embedding";
  public static final String COSMOS_DB_PARTITION_KEY_PATH = "/id";

  private final ProxyConfiguration proxyConfig;

  public AzureVectorStoreFactory(ProxyConfiguration proxyConfig) {
    this.proxyConfig = proxyConfig;
  }

  public ClosableEmbeddingStore<TextSegment> createAiSearchVectorStore(
      AzureAiSearchVectorStore azureAiSearchVectorStore,
      EmbeddingModel model,
      VectorDatabaseConnectorOperation operation) {
    final var aiSearch = azureAiSearchVectorStore.aiSearch();
    final var httpClient =
        proxyConfig
            .getProxyDetails(URI.create(aiSearch.endpoint()).getScheme())
            .map(ProxyUtil::toAzureProxyOptions)
            .map(options ->
                HttpClient.createDefault(new HttpClientOptions().setProxyOptions(options)))
            .orElse(null);
    final var embeddingStore =
        switch (aiSearch.authentication()) {
          case AzureAuthentication.AzureApiKeyAuthentication apiKey ->
              new AzureAiSearchHttpClientEmbeddingStore(
                  aiSearch.endpoint(),
                  new AzureKeyCredential(apiKey.apiKey()),
                  null,
                  httpClient,
                  aiSearch.indexName());
          case AzureAuthentication.AzureClientCredentialsAuthentication auth ->
              new AzureAiSearchHttpClientEmbeddingStore(
                  aiSearch.endpoint(),
                  null,
                  buildClientSecretCredential(auth),
                  httpClient,
                  aiSearch.indexName());
        };
    if (operation instanceof EmbedDocumentOperation) {
      embeddingStore.createOrUpdateIndex(model.dimension());
    }
    return ClosableEmbeddingStore.wrap(embeddingStore);
  }

  public ClosableEmbeddingStore<TextSegment> createCosmosDbNoSqlVectorStore(
      AzureCosmosDbNoSqlVectorStore azureCosmosDbNoSqlVectorStore, EmbeddingModel model) {

    final var cosmosDbNoSql = azureCosmosDbNoSqlVectorStore.azureCosmosDbNoSql();

    final var embedding = new CosmosVectorEmbedding();
    embedding.setPath(COSMOS_DB_VECTOR_EMBEDDING_PATH);
    embedding.setDataType(CosmosVectorDataType.FLOAT32);
    embedding.setEmbeddingDimensions(model.dimension());
    embedding.setDistanceFunction(mapDistanceFunction(cosmosDbNoSql.distanceFunction()));

    final var vectorIndexSpec = new CosmosVectorIndexSpec();
    vectorIndexSpec.setPath(COSMOS_DB_VECTOR_EMBEDDING_PATH);
    vectorIndexSpec.setType(mapIndexType(cosmosDbNoSql.vectorIndexType()).toString());

    final var indexingPolicy = new IndexingPolicy();
    indexingPolicy.setIndexingMode(IndexingMode.CONSISTENT);
    indexingPolicy.setIncludedPaths(List.of(new IncludedPath("/*")));
    indexingPolicy.setVectorIndexes(List.of(vectorIndexSpec));

    final var embeddingPolicy = new CosmosVectorEmbeddingPolicy();
    embeddingPolicy.setCosmosVectorEmbeddings(List.of(embedding));

    var builder =
        AzureCosmosDbNoSqlEmbeddingStore.builder()
            .endpoint(cosmosDbNoSql.endpoint())
            .databaseName(cosmosDbNoSql.databaseName())
            .containerName(cosmosDbNoSql.containerName())
            .cosmosVectorEmbeddingPolicy(embeddingPolicy)
            .indexingPolicy(indexingPolicy)
            .partitionKeyPath(COSMOS_DB_PARTITION_KEY_PATH)
            .searchQueryType(AzureCosmosDBSearchQueryType.VECTOR);

    switch (cosmosDbNoSql.authentication()) {
      case AzureAuthentication.AzureApiKeyAuthentication apiKey -> builder.apiKey(apiKey.apiKey());
      case AzureAuthentication.AzureClientCredentialsAuthentication auth ->
          builder.tokenCredential(buildClientSecretCredential(auth));
    }

    AzureCosmosDbNoSqlEmbeddingStore store = builder.build();
    return ClosableEmbeddingStore.wrap(store, store::close);
  }

  ClientSecretCredential buildClientSecretCredential(
      AzureAuthentication.AzureClientCredentialsAuthentication auth) {
    ClientSecretCredentialBuilder clientSecretCredentialBuilder =
        new ClientSecretCredentialBuilder()
            .clientId(auth.clientId())
            .clientSecret(auth.clientSecret())
            .tenantId(auth.tenantId());
    if (StringUtils.isNotBlank(auth.authorityHost())) {
      clientSecretCredentialBuilder.authorityHost(auth.authorityHost());
    }
    ProxyUtil.createAzureTokenHttpClient(proxyConfig)
        .ifPresent(clientSecretCredentialBuilder::httpClient);
    return clientSecretCredentialBuilder.build();
  }

  private CosmosVectorDistanceFunction mapDistanceFunction(
      AzureCosmosDbNoSqlVectorStore.DistanceFunction distanceFunction) {
    return switch (distanceFunction) {
      case EUCLIDEAN -> CosmosVectorDistanceFunction.EUCLIDEAN;
      case COSINE -> CosmosVectorDistanceFunction.COSINE;
      case DOT_PRODUCT -> CosmosVectorDistanceFunction.DOT_PRODUCT;
    };
  }

  private CosmosVectorIndexType mapIndexType(AzureCosmosDbNoSqlVectorStore.IndexType indexType) {
    return switch (indexType) {
      case FLAT -> CosmosVectorIndexType.FLAT;
      case QUANTIZED_FLAT -> CosmosVectorIndexType.QUANTIZED_FLAT;
      case DISK_ANN -> CosmosVectorIndexType.DISK_ANN;
    };
  }
}
