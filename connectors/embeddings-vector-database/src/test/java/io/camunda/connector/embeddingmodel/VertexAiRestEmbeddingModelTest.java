/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.embeddingmodel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.api.client.http.GenericUrl;
import com.google.api.client.http.HttpResponseException;
import com.google.api.client.http.LowLevelHttpRequest;
import com.google.api.client.http.LowLevelHttpResponse;
import com.google.api.client.testing.http.MockHttpTransport;
import com.google.api.client.testing.http.MockLowLevelHttpRequest;
import com.google.api.client.testing.http.MockLowLevelHttpResponse;
import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class VertexAiRestEmbeddingModelTest {

  private static final String PREDICT_URL =
      "https://us-central1-aiplatform.googleapis.com/v1/projects/p/locations/us-central1/publishers/google/models/m:predict";
  private static final ObjectMapper OBJECT_MAPPER = ConnectorsObjectMapperSupplier.getCopy();

  private final List<MockLowLevelHttpRequest> requests = new ArrayList<>();

  @Test
  void sendsSegmentsInBatchesOf250AndReturnsTheEmbeddingsInOrder() throws Exception {
    final var segments = new ArrayList<TextSegment>();
    segments.add(TextSegment.from("first", Metadata.from("title", "Title")));
    IntStream.range(1, 251).forEach(i -> segments.add(TextSegment.from("segment " + i)));
    final var model =
        model(
            request ->
                jsonResponse(
                    200, predictResponse(instanceCount(request), requests.size() == 1 ? 0 : 250)),
            1);

    final var embeddings = model.embedAll(segments).content();

    assertThat(requests).hasSize(2);
    for (var request : requests) {
      assertThat(request.getUrl()).isEqualTo(PREDICT_URL);
      assertThat(request.getHeaderValues("authorization")).containsExactly("Bearer token");
    }
    assertThat(OBJECT_MAPPER.readTree(requests.get(1).getContentAsString()))
        .isEqualTo(
            OBJECT_MAPPER.readTree(
                """
                {"instances":[{"content":"segment 250","task_type":"RETRIEVAL_DOCUMENT"}],
                 "parameters":{"outputDimensionality":3,"autoTruncate":false}}
                """));
    final var firstBatch = OBJECT_MAPPER.readTree(requests.get(0).getContentAsString());
    assertThat(firstBatch.get("instances")).hasSize(250);
    assertThat(firstBatch.get("instances").get(0))
        .isEqualTo(
            OBJECT_MAPPER.readTree(
                """
                {"content":"first","title":"Title","task_type":"RETRIEVAL_DOCUMENT"}
                """));
    assertThat(firstBatch.get("instances").get(1))
        .isEqualTo(
            OBJECT_MAPPER.readTree(
                """
                {"content":"segment 1","task_type":"RETRIEVAL_DOCUMENT"}
                """));
    assertThat(embeddings)
        .containsExactlyElementsOf(
            IntStream.range(0, 251)
                .mapToObj(i -> Embedding.from(new float[] {i, 0.1f, (float) 0.30000000000000004}))
                .toList());
  }

  @Test
  void retriesAServerErrorUpToMaxRetriesAndThenThrowsWithTheStatus() {
    final var model = model(request -> jsonResponse(503, "{\"error\":\"unavailable\"}"), 2);

    assertThatThrownBy(() -> model.embed("text"))
        .isInstanceOf(UncheckedIOException.class)
        .cause()
        .isInstanceOfSatisfying(
            HttpResponseException.class,
            e -> {
              assertThat(e.getStatusCode()).isEqualTo(503);
              assertThat(e.getContent()).isEqualTo("{\"error\":\"unavailable\"}");
            });
    assertThat(requests).hasSize(3);
  }

  @Test
  void doesNotRetryAClientError() {
    final var model = model(request -> jsonResponse(400, "{\"error\":\"invalid\"}"), 2);

    assertThatThrownBy(() -> model.embed("text"))
        .cause()
        .isInstanceOfSatisfying(
            HttpResponseException.class, e -> assertThat(e.getStatusCode()).isEqualTo(400));
    assertThat(requests).hasSize(1);
  }

  private VertexAiRestEmbeddingModel model(
      Function<MockLowLevelHttpRequest, MockLowLevelHttpResponse> responder, int maxRetries) {
    final var transport =
        new MockHttpTransport() {
          @Override
          public LowLevelHttpRequest buildRequest(String method, String url) {
            return new MockLowLevelHttpRequest(url) {
              @Override
              public LowLevelHttpResponse execute() {
                requests.add(this);
                return responder.apply(this);
              }
            };
          }
        };
    return new VertexAiRestEmbeddingModel(
        transport,
        GoogleCredentials.create(new AccessToken("token", null)),
        new GenericUrl(PREDICT_URL),
        3,
        maxRetries);
  }

  private static int instanceCount(MockLowLevelHttpRequest request) {
    try {
      return OBJECT_MAPPER.readTree(request.getContentAsString()).get("instances").size();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  /** Returns predictions whose first value is the index of the segment in the request. */
  private static String predictResponse(int count, int offset) {
    return IntStream.range(offset, offset + count)
        .mapToObj(i ->
            "{\"embeddings\":{\"values\":[%d,0.1,0.30000000000000004],\"statistics\":{\"token_count\":1}}}"
                .formatted(i))
        .collect(Collectors.joining(",", "{\"predictions\":[", "]}"));
  }

  private static MockLowLevelHttpResponse jsonResponse(int status, String body) {
    return new MockLowLevelHttpResponse()
        .setStatusCode(status)
        .setContentType("application/json")
        .setContent(body);
  }
}
