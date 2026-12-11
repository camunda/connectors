/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.embeddingstore;

import com.azure.core.credential.AzureKeyCredential;
import com.azure.core.credential.TokenCredential;
import com.azure.core.http.HttpClient;
import com.azure.search.documents.SearchClientBuilder;
import com.azure.search.documents.indexes.SearchIndexClient;
import com.azure.search.documents.indexes.SearchIndexClientBuilder;
import com.azure.search.documents.indexes.models.HnswAlgorithmConfiguration;
import com.azure.search.documents.indexes.models.HnswParameters;
import com.azure.search.documents.indexes.models.SearchField;
import com.azure.search.documents.indexes.models.SearchFieldDataType;
import com.azure.search.documents.indexes.models.SearchIndex;
import com.azure.search.documents.indexes.models.SemanticConfiguration;
import com.azure.search.documents.indexes.models.SemanticField;
import com.azure.search.documents.indexes.models.SemanticPrioritizedFields;
import com.azure.search.documents.indexes.models.SemanticSearch;
import com.azure.search.documents.indexes.models.VectorSearch;
import com.azure.search.documents.indexes.models.VectorSearchAlgorithmMetric;
import com.azure.search.documents.indexes.models.VectorSearchProfile;
import dev.langchain4j.store.embedding.azure.search.AbstractAzureAiSearchEmbeddingStore;
import java.util.List;

/**
 * Azure AI Search embedding store whose search and index requests use the given {@link HttpClient}.
 * A {@code null} HTTP client selects the Azure SDK default client. Exactly one of the two
 * credentials is set.
 */
class AzureAiSearchHttpClientEmbeddingStore extends AbstractAzureAiSearchEmbeddingStore {

  private final SearchIndexClient indexClient;
  private final String indexName;

  AzureAiSearchHttpClientEmbeddingStore(
      String endpoint,
      AzureKeyCredential keyCredential,
      TokenCredential tokenCredential,
      HttpClient httpClient,
      String indexName) {
    initialize(endpoint, keyCredential, tokenCredential, false, 0, null, indexName, null);
    final var searchClientBuilder =
        new SearchClientBuilder().endpoint(endpoint).indexName(indexName).httpClient(httpClient);
    final var indexClientBuilder =
        new SearchIndexClientBuilder().endpoint(endpoint).httpClient(httpClient);
    if (keyCredential != null) {
      searchClientBuilder.credential(keyCredential);
      indexClientBuilder.credential(keyCredential);
    } else {
      searchClientBuilder.credential(tokenCredential);
      indexClientBuilder.credential(tokenCredential);
    }
    this.searchClient = searchClientBuilder.buildClient();
    this.indexClient = indexClientBuilder.buildClient();
    this.indexName = indexName;
  }

  /** Creates or updates the index with the default LangChain4j vector index definition. */
  @Override
  public void createOrUpdateIndex(int dimensions) {
    indexClient.createOrUpdateIndex(vectorIndex(dimensions));
  }

  // Adapted from LangChain4j AbstractAzureAiSearchEmbeddingStore.createOrUpdateIndex(int),
  // Apache License 2.0. The definition MUST stay equal to the LangChain4j one.
  private SearchIndex vectorIndex(int dimensions) {
    final var fields =
        List.of(
            new SearchField("id", SearchFieldDataType.STRING).setKey(true).setFilterable(true),
            new SearchField(DEFAULT_FIELD_CONTENT, SearchFieldDataType.STRING)
                .setSearchable(true)
                .setFilterable(true),
            new SearchField(
                    DEFAULT_FIELD_CONTENT_VECTOR,
                    SearchFieldDataType.collection(SearchFieldDataType.SINGLE))
                .setSearchable(true)
                .setVectorSearchDimensions(dimensions)
                .setVectorSearchProfileName(VECTOR_SEARCH_PROFILE_NAME),
            new SearchField(DEFAULT_FIELD_METADATA, SearchFieldDataType.COMPLEX)
                .setFields(
                    new SearchField(DEFAULT_FIELD_METADATA_SOURCE, SearchFieldDataType.STRING)
                        .setFilterable(true),
                    new SearchField(
                            DEFAULT_FIELD_METADATA_ATTRS,
                            SearchFieldDataType.collection(SearchFieldDataType.COMPLEX))
                        .setFields(
                            new SearchField("key", SearchFieldDataType.STRING).setFilterable(true),
                            new SearchField("value", SearchFieldDataType.STRING)
                                .setFilterable(true))));

    final var vectorSearch =
        new VectorSearch()
            .setAlgorithms(
                new HnswAlgorithmConfiguration(VECTOR_ALGORITHM_NAME)
                    .setParameters(
                        new HnswParameters()
                            .setMetric(VectorSearchAlgorithmMetric.COSINE)
                            .setM(4)
                            .setEfSearch(500)
                            .setEfConstruction(400)))
            .setProfiles(
                new VectorSearchProfile(VECTOR_SEARCH_PROFILE_NAME, VECTOR_ALGORITHM_NAME));

    final var semanticSearch =
        new SemanticSearch()
            .setDefaultConfigurationName(SEMANTIC_SEARCH_CONFIG_NAME)
            .setConfigurations(
                new SemanticConfiguration(
                    SEMANTIC_SEARCH_CONFIG_NAME,
                    new SemanticPrioritizedFields()
                        .setContentFields(new SemanticField(DEFAULT_FIELD_CONTENT))
                        .setKeywordsFields(new SemanticField(DEFAULT_FIELD_CONTENT))));

    return new SearchIndex(indexName, fields)
        .setVectorSearch(vectorSearch)
        .setSemanticSearch(semanticSearch);
  }
}
