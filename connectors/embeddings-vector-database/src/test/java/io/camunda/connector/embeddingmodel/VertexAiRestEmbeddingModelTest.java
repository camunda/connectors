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
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class VertexAiRestEmbeddingModelTest {

  private static final String PREDICT_URL =
      "https://us-central1-aiplatform.googleapis.com/v1/projects/p/locations/us-central1/publishers/google/models/m:predict";
  private static final ObjectMapper OBJECT_MAPPER = ConnectorsObjectMapperSupplier.getCopy();

  private final List<MockLowLevelHttpRequest> requests = new ArrayList<>();

  @Test
  void sendsThePredictRequestAndReturnsTheEmbeddingsInOrder() throws Exception {
    final var model =
        model(
            () ->
                jsonResponse(
                    200,
                    """
                    {"predictions":[{"embeddings":{"values":[0,0.1]}},
                                    {"embeddings":{"values":[1,0.1]}}]}
                    """),
            1);

    final var embeddings =
        model
            .embedAll(
                List.of(
                    TextSegment.from("first", Metadata.from("title", "Title")),
                    TextSegment.from("second")))
            .content();

    assertThat(requests).hasSize(1);
    assertThat(requests.getFirst().getUrl()).isEqualTo(PREDICT_URL);
    assertThat(requests.getFirst().getHeaderValues("authorization"))
        .containsExactly("Bearer token");
    assertThat(OBJECT_MAPPER.readTree(requests.getFirst().getContentAsString()))
        .isEqualTo(
            OBJECT_MAPPER.readTree(
                """
                {"instances":[{"content":"first","title":"Title","task_type":"RETRIEVAL_DOCUMENT"},
                              {"content":"second","task_type":"RETRIEVAL_DOCUMENT"}],
                 "parameters":{"outputDimensionality":3,"autoTruncate":false}}
                """));
    assertThat(embeddings)
        .containsExactly(
            Embedding.from(new float[] {0, 0.1f}), Embedding.from(new float[] {1, 0.1f}));
  }

  @Test
  void escapesTheModelNameInThePredictUrl() {
    final var model =
        model(
            "a/b?c",
            () -> jsonResponse(200, "{\"predictions\":[{\"embeddings\":{\"values\":[1]}}]}"),
            0);

    model.embed("text");

    assertThat(requests.getFirst().getUrl())
        .isEqualTo(
            "https://us-central1-aiplatform.googleapis.com/v1/projects/p/locations/us-central1/publishers/google/models/a%2Fb%3Fc:predict");
  }

  @ParameterizedTest
  @CsvSource({"503, 3", "429, 3", "400, 1"})
  void retriesOnlyRateLimitAndServerErrorsAndThenThrowsWithTheStatus(int status, int attempts) {
    final var model = model(() -> jsonResponse(status, "{\"error\":\"failed\"}"), 2);

    assertThatThrownBy(() -> model.embed("text"))
        .isInstanceOf(UncheckedIOException.class)
        .cause()
        .isInstanceOfSatisfying(
            HttpResponseException.class,
            e -> {
              assertThat(e.getStatusCode()).isEqualTo(status);
              assertThat(e.getContent()).isEqualTo("{\"error\":\"failed\"}");
            });
    assertThat(requests).hasSize(attempts);
  }

  @ParameterizedTest
  @CsvSource({"2, 3", "3, 3"})
  void retriesAnIoFailureUpToMaxRetries(int failures, int attempts) {
    final var model =
        model(
            () -> {
              if (requests.size() <= failures) {
                throw new IOException("connection reset");
              }
              return jsonResponse(200, "{\"predictions\":[{\"embeddings\":{\"values\":[1]}}]}");
            },
            2);

    if (failures < attempts) {
      assertThat(model.embed("text").content()).isEqualTo(Embedding.from(new float[] {1}));
    } else {
      assertThatThrownBy(() -> model.embed("text"))
          .isInstanceOf(UncheckedIOException.class)
          .hasRootCauseMessage("connection reset");
    }
    assertThat(requests).hasSize(attempts);
  }

  private VertexAiRestEmbeddingModel model(Responder responder, int maxRetries) {
    return model("m", responder, maxRetries);
  }

  private VertexAiRestEmbeddingModel model(String modelName, Responder responder, int maxRetries) {
    final var transport =
        new MockHttpTransport() {
          @Override
          public LowLevelHttpRequest buildRequest(String method, String url) {
            return new MockLowLevelHttpRequest(url) {
              @Override
              public LowLevelHttpResponse execute() throws IOException {
                requests.add(this);
                return responder.respond();
              }
            };
          }
        };
    return new VertexAiRestEmbeddingModel(
        transport,
        GoogleCredentials.create(new AccessToken("token", null)),
        "p",
        "us-central1",
        "google",
        modelName,
        3,
        maxRetries);
  }

  private static MockLowLevelHttpResponse jsonResponse(int status, String body) {
    return new MockLowLevelHttpResponse()
        .setStatusCode(status)
        .setContentType("application/json")
        .setContent(body);
  }

  private interface Responder {
    MockLowLevelHttpResponse respond() throws IOException;
  }
}
