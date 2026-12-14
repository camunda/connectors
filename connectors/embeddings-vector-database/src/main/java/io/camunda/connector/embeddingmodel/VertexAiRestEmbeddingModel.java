/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.embeddingmodel;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.api.client.http.ByteArrayContent;
import com.google.api.client.http.GenericUrl;
import com.google.api.client.http.HttpBackOffIOExceptionHandler;
import com.google.api.client.http.HttpBackOffUnsuccessfulResponseHandler;
import com.google.api.client.http.HttpRequestFactory;
import com.google.api.client.http.HttpResponse;
import com.google.api.client.http.HttpResponseException;
import com.google.api.client.http.HttpTransport;
import com.google.api.client.util.ExponentialBackOff;
import com.google.api.client.util.escape.CharEscapers;
import com.google.auth.http.HttpCredentialsAdapter;
import com.google.auth.oauth2.GoogleCredentials;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

/**
 * Embeds text segments as {@code RETRIEVAL_DOCUMENT} embeddings with the Vertex AI {@code predict}
 * REST method of the given model, in one request. Sends the {@code title} metadata of a segment as
 * its title. Retries a 429 or 5xx response and an I/O failure up to {@code maxRetries} times with
 * exponential backoff. Throws an {@link UncheckedIOException} for a failed request. For an
 * unsuccessful response, its cause is the {@link HttpResponseException} with the status and the
 * response body.
 */
class VertexAiRestEmbeddingModel implements EmbeddingModel {

  private static final ObjectMapper OBJECT_MAPPER = ConnectorsObjectMapperSupplier.getCopy();

  private final HttpRequestFactory requestFactory;
  private final GenericUrl predictUrl;
  private final int outputDimensionality;
  private final int maxRetries;

  VertexAiRestEmbeddingModel(
      HttpTransport transport,
      GoogleCredentials credentials,
      String projectId,
      String region,
      String publisher,
      String modelName,
      int outputDimensionality,
      int maxRetries) {
    this.requestFactory = transport.createRequestFactory(new HttpCredentialsAdapter(credentials));
    // The region needs no escaping, as the connector input only allows letters, digits and hyphens.
    // Escaping the other values keeps each of them in its own path segment.
    this.predictUrl =
        new GenericUrl(
            "https://%s-aiplatform.googleapis.com/v1/projects/%s/locations/%s/publishers/%s/models/%s:predict"
                .formatted(
                    region,
                    CharEscapers.escapeUriPath(projectId),
                    region,
                    CharEscapers.escapeUriPath(publisher),
                    CharEscapers.escapeUriPath(modelName)));
    this.outputDimensionality = outputDimensionality;
    this.maxRetries = maxRetries;
  }

  @Override
  public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
    return Response.from(predict(segments));
  }

  @Override
  public int dimension() {
    return outputDimensionality;
  }

  private List<Embedding> predict(List<TextSegment> segments) {
    final var body =
        new PredictRequest(
            segments.stream()
                .map(segment ->
                    new Instance(
                        segment.text(),
                        segment.metadata().getString("title"),
                        "RETRIEVAL_DOCUMENT"))
                .toList(),
            new Parameters(outputDimensionality, false));
    try {
      final var response =
          requestFactory
              .buildPostRequest(
                  predictUrl,
                  new ByteArrayContent("application/json", OBJECT_MAPPER.writeValueAsBytes(body)))
              .setFollowRedirects(false)
              .setNumberOfRetries(maxRetries)
              .setIOExceptionHandler(new HttpBackOffIOExceptionHandler(new ExponentialBackOff()))
              // Replaces the 401 handler of the credentials adapter, so a 401 is not retried.
              .setUnsuccessfulResponseHandler(
                  new HttpBackOffUnsuccessfulResponseHandler(new ExponentialBackOff())
                      .setBackOffRequired(VertexAiRestEmbeddingModel::isRetryable))
              .execute();
      return OBJECT_MAPPER
          .readValue(response.parseAsString(), PredictResponse.class)
          .predictions()
          .stream()
          .map(prediction -> toEmbedding(prediction.embeddings().values()))
          .toList();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static boolean isRetryable(HttpResponse response) {
    return response.getStatusCode() == 429 || response.getStatusCode() >= 500;
  }

  // Parsing the JSON numbers as floats can round differently than narrowing the parsed doubles.
  private static Embedding toEmbedding(double[] values) {
    final var vector = new float[values.length];
    for (int i = 0; i < values.length; i++) {
      vector[i] = (float) values[i];
    }
    return Embedding.from(vector);
  }

  private record PredictRequest(List<Instance> instances, Parameters parameters) {}

  private record Instance(
      String content,
      @JsonInclude(JsonInclude.Include.NON_NULL) String title,
      @JsonProperty("task_type") String taskType) {}

  private record Parameters(int outputDimensionality, boolean autoTruncate) {}

  private record PredictResponse(List<Prediction> predictions) {}

  private record Prediction(Embeddings embeddings) {}

  private record Embeddings(double[] values) {}
}
