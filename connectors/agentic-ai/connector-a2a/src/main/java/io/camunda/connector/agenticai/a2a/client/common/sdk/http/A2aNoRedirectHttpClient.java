/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.http;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import org.a2aproject.sdk.client.http.A2AHttpClient;
import org.a2aproject.sdk.client.http.A2AHttpResponse;
import org.a2aproject.sdk.client.http.ServerSentEvent;

/**
 * An {@link A2AHttpClient} that follows no redirect. The SDK agent card resolver asks for one
 * redirect hop on its GET request. A redirect can send the request, with the headers of the
 * connector, to an address that the remote server chooses, so this client ignores that request and
 * returns the 3xx response as it is. A call fails then, and the error names the status.
 */
public class A2aNoRedirectHttpClient implements A2AHttpClient {

  private final A2AHttpClient delegate;

  public A2aNoRedirectHttpClient(A2AHttpClient delegate) {
    this.delegate = delegate;
  }

  @Override
  public GetBuilder createGet() {
    return new NoRedirectGetBuilder(delegate.createGet().followRedirects(false));
  }

  @Override
  public PostBuilder createPost() {
    return delegate.createPost().followRedirects(false);
  }

  @Override
  public DeleteBuilder createDelete() {
    return delegate.createDelete();
  }

  private static final class NoRedirectGetBuilder implements GetBuilder {

    private final GetBuilder delegate;

    private NoRedirectGetBuilder(GetBuilder delegate) {
      this.delegate = delegate;
    }

    @Override
    public GetBuilder url(String url) {
      delegate.url(url);
      return this;
    }

    @Override
    public GetBuilder addHeaders(Map<String, String> headers) {
      delegate.addHeaders(headers);
      return this;
    }

    @Override
    public GetBuilder addHeader(String name, String value) {
      delegate.addHeader(name, value);
      return this;
    }

    @Override
    public GetBuilder followRedirects(boolean follow) {
      return this;
    }

    @Override
    public A2AHttpResponse get() throws IOException, InterruptedException {
      return delegate.get();
    }

    @Override
    public CompletableFuture<Void> getAsyncSSE(
        Consumer<ServerSentEvent> messageConsumer,
        Consumer<Throwable> errorConsumer,
        Runnable completeRunnable)
        throws IOException, InterruptedException {
      return delegate.getAsyncSSE(messageConsumer, errorConsumer, completeRunnable);
    }
  }
}
