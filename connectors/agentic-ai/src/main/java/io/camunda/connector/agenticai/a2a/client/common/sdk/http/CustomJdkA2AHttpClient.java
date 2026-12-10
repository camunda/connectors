/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.http;

import static java.net.HttpURLConnection.HTTP_FORBIDDEN;
import static java.net.HttpURLConnection.HTTP_MULT_CHOICE;
import static java.net.HttpURLConnection.HTTP_OK;
import static java.net.HttpURLConnection.HTTP_UNAUTHORIZED;

import io.a2a.client.http.A2AHttpClient;
import io.a2a.client.http.A2AHttpResponse;
import io.a2a.client.http.ServerSentEvent;
import io.a2a.client.http.ServerSentEventParser;
import io.a2a.common.A2AErrorMessages;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpResponse.BodySubscribers;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/**
 * Copy of {@link io.a2a.client.http.JdkA2AHttpClient} from the A2A SDK with an added constructor
 * accepting a pre-configured {@link HttpClient} instance. This enables HTTP proxy support for A2A
 * client communications.
 *
 * <p>With an {@link HttpClient} from the caller, the redirect policy comes from that client. {@link
 * A2aHttpClientFactory} creates the {@link HttpClient} with {@link HttpClient.Redirect#NEVER}.
 *
 * <p>Original source: <a
 * href="https://github.com/a2aproject/a2a-java/blob/main/http-client/src/main/java/io/a2a/client/http/JdkA2AHttpClient.java">JdkA2AHttpClient.java</a>
 *
 * <p>Kept in sync with the A2A SDK 0.3.x line, which does not ship the {@code HttpClient}
 * constructor added upstream in <a
 * href="https://github.com/a2aproject/a2a-java/pull/745">a2a-java#745</a> (released from 1.1.0
 * onwards, not in 0.3.x).
 *
 * <p>TODO: Remove this class once the SDK is upgraded to a version containing a2a-java#745.
 */
public class CustomJdkA2AHttpClient implements A2AHttpClient {

  private final HttpClient httpClient;

  public CustomJdkA2AHttpClient() {
    this(
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_2)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build());
  }

  public CustomJdkA2AHttpClient(HttpClient httpClient) {
    this.httpClient = httpClient;
  }

  @Override
  public GetBuilder createGet() {
    return new JdkGetBuilder();
  }

  @Override
  public PostBuilder createPost() {
    return new JdkPostBuilder();
  }

  @Override
  public DeleteBuilder createDelete() {
    return new JdkDeleteBuilder();
  }

  private abstract class JdkBuilder<T extends Builder<T>> implements Builder<T> {
    private String url = "";
    private Map<String, String> headers = new HashMap<>();

    @Override
    public T url(String url) {
      this.url = url;
      return self();
    }

    @Override
    public T addHeader(String name, String value) {
      headers.put(name, value);
      return self();
    }

    @Override
    public T addHeaders(Map<String, String> headers) {
      if (headers != null && !headers.isEmpty()) {
        for (Map.Entry<String, String> entry : headers.entrySet()) {
          addHeader(entry.getKey(), entry.getValue());
        }
      }
      return self();
    }

    @SuppressWarnings("unchecked")
    T self() {
      return (T) this;
    }

    protected HttpRequest.Builder createRequestBuilder() throws IOException {
      HttpRequest.Builder builder = HttpRequest.newBuilder().uri(URI.create(url));
      for (Map.Entry<String, String> headerEntry : headers.entrySet()) {
        builder.header(headerEntry.getKey(), headerEntry.getValue());
      }
      return builder;
    }

    protected void checkAuthErrors(HttpResponse<String> response) throws IOException {
      if (response.statusCode() == HTTP_UNAUTHORIZED) {
        throw new IOException(A2AErrorMessages.AUTHENTICATION_FAILED);
      } else if (response.statusCode() == HTTP_FORBIDDEN) {
        throw new IOException(A2AErrorMessages.AUTHORIZATION_FAILED);
      }
    }

    protected CompletableFuture<Void> asyncRequest(
        HttpRequest request,
        Consumer<ServerSentEvent> messageConsumer,
        Consumer<Throwable> errorConsumer,
        Runnable completeRunnable) {
      ServerSentEventParser sseParser = new ServerSentEventParser(messageConsumer, errorConsumer);

      Flow.Subscriber<String> subscriber =
          new Flow.Subscriber<String>() {
            private Flow.@Nullable Subscription subscription;
            private volatile boolean errorRaised = false;

            @Override
            public void onSubscribe(Flow.Subscription subscription) {
              this.subscription = subscription;
              this.subscription.request(1);
            }

            @Override
            public void onNext(String item) {
              if (item != null) {
                sseParser.processLine(item);
              }
              if (subscription != null) {
                subscription.request(1);
              }
            }

            @Override
            public void onError(Throwable throwable) {
              if (!errorRaised) {
                errorRaised = true;
                errorConsumer.accept(throwable);
              }
              if (subscription != null) {
                subscription.cancel();
              }
            }

            @Override
            public void onComplete() {
              if (!errorRaised) {
                sseParser.flush();
                completeRunnable.run();
              }
              if (subscription != null) {
                subscription.cancel();
              }
            }
          };

      // Create a custom body handler that checks status before processing body
      BodyHandler<Void> bodyHandler =
          responseInfo -> {
            // Check for authentication/authorization errors only
            if (responseInfo.statusCode() == HTTP_UNAUTHORIZED
                || responseInfo.statusCode() == HTTP_FORBIDDEN) {
              final String errorMessage;
              if (responseInfo.statusCode() == HTTP_UNAUTHORIZED) {
                errorMessage = A2AErrorMessages.AUTHENTICATION_FAILED;
              } else {
                errorMessage = A2AErrorMessages.AUTHORIZATION_FAILED;
              }
              // Return a body subscriber that immediately signals error
              return BodySubscribers.fromSubscriber(
                  new Flow.Subscriber<List<ByteBuffer>>() {
                    @Override
                    public void onSubscribe(Flow.Subscription subscription) {
                      subscriber.onError(new IOException(errorMessage));
                    }

                    @Override
                    public void onNext(List<ByteBuffer> item) {
                      // Should not be called
                    }

                    @Override
                    public void onError(Throwable throwable) {
                      // Should not be called
                    }

                    @Override
                    public void onComplete() {
                      // Should not be called
                    }
                  });
            } else {
              // For all other status codes (including other errors), proceed with normal line
              // subscriber
              return BodyHandlers.fromLineSubscriber(subscriber).apply(responseInfo);
            }
          };

      // Send the response async, and let the subscriber handle the lines.
      return httpClient
          .sendAsync(request, bodyHandler)
          .thenAccept(response -> {
            // Handle non-authentication/non-authorization errors here
            if (!isSuccessStatus(response.statusCode())
                && response.statusCode() != HTTP_UNAUTHORIZED
                && response.statusCode() != HTTP_FORBIDDEN) {
              subscriber.onError(
                  new IOException("Request failed with status " + response.statusCode()));
            }
          });
    }
  }

  private class JdkGetBuilder extends JdkBuilder<GetBuilder> implements A2AHttpClient.GetBuilder {

    private HttpRequest.Builder createRequestBuilder(boolean SSE) throws IOException {
      HttpRequest.Builder builder = super.createRequestBuilder().GET();
      if (SSE) {
        builder.header("Accept", "text/event-stream");
      }
      return builder;
    }

    @Override
    public A2AHttpResponse get() throws IOException, InterruptedException {
      HttpRequest request = createRequestBuilder(false).build();
      HttpResponse<String> response =
          httpClient.send(request, BodyHandlers.ofString(StandardCharsets.UTF_8));
      checkAuthErrors(response);
      return new JdkHttpResponse(response);
    }

    @Override
    public CompletableFuture<Void> getAsyncSSE(
        Consumer<ServerSentEvent> messageConsumer,
        Consumer<Throwable> errorConsumer,
        Runnable completeRunnable)
        throws IOException, InterruptedException {
      HttpRequest request = createRequestBuilder(true).build();
      return super.asyncRequest(request, messageConsumer, errorConsumer, completeRunnable);
    }
  }

  private class JdkDeleteBuilder extends JdkBuilder<DeleteBuilder>
      implements A2AHttpClient.DeleteBuilder {

    @Override
    public A2AHttpResponse delete() throws IOException, InterruptedException {
      HttpRequest request = super.createRequestBuilder().DELETE().build();
      HttpResponse<String> response =
          httpClient.send(request, BodyHandlers.ofString(StandardCharsets.UTF_8));
      checkAuthErrors(response);
      return new JdkHttpResponse(response);
    }
  }

  private class JdkPostBuilder extends JdkBuilder<PostBuilder>
      implements A2AHttpClient.PostBuilder {
    String body = "";

    @Override
    public PostBuilder body(String body) {
      this.body = body;
      return self();
    }

    private HttpRequest.Builder createRequestBuilder(boolean SSE) throws IOException {
      HttpRequest.Builder builder =
          super.createRequestBuilder()
              .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
      if (SSE) {
        builder.header("Accept", "text/event-stream");
      }
      return builder;
    }

    @Override
    public A2AHttpResponse post() throws IOException, InterruptedException {
      HttpRequest request =
          createRequestBuilder(false)
              .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
              .build();
      HttpResponse<String> response =
          httpClient.send(request, BodyHandlers.ofString(StandardCharsets.UTF_8));

      checkAuthErrors(response);

      return new JdkHttpResponse(response);
    }

    @Override
    public CompletableFuture<Void> postAsyncSSE(
        Consumer<ServerSentEvent> messageConsumer,
        Consumer<Throwable> errorConsumer,
        Runnable completeRunnable)
        throws IOException, InterruptedException {
      HttpRequest request = createRequestBuilder(true).build();
      return super.asyncRequest(request, messageConsumer, errorConsumer, completeRunnable);
    }
  }

  private record JdkHttpResponse(HttpResponse<String> response) implements A2AHttpResponse {

    @Override
    public int status() {
      return response.statusCode();
    }

    @Override
    public boolean success() { // Send the request and get the response
      return success(response);
    }

    static boolean success(HttpResponse<?> response) {
      return response.statusCode() >= HTTP_OK && response.statusCode() < HTTP_MULT_CHOICE;
    }

    @Override
    public String body() {
      return response.body();
    }
  }

  private static boolean isSuccessStatus(int statusCode) {
    return statusCode >= HTTP_OK && statusCode < HTTP_MULT_CHOICE;
  }
}
