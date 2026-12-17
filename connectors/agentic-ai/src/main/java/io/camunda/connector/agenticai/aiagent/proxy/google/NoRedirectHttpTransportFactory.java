/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.proxy.google;

import com.google.api.client.http.HttpTransport;
import com.google.api.client.http.LowLevelHttpRequest;
import com.google.api.client.http.LowLevelHttpResponse;
import com.google.api.client.util.StreamingContent;
import com.google.auth.http.HttpTransportFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URI;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Creates the transport for the token request of a service account key when no connector proxy is
 * configured. The key names the token endpoint, and google-auth builds the token request itself, so
 * its redirect setting cannot be changed. This transport does not follow redirects: it returns a
 * redirect response without its {@code Location} header, so google-http-client does not follow it
 * and the token request fails with the redirect status.
 *
 * <p>It opens connections like {@code NetHttpTransport}, the default transport of google-auth. When
 * the system property {@code com.google.api.client.should_use_proxy} is set, every request goes
 * through the HTTP proxy that {@code https.proxyHost} and {@code https.proxyPort} name, for any URL
 * scheme and without {@code http.nonProxyHosts}. Otherwise the default {@link
 * java.net.ProxySelector} of the JVM selects the proxy.
 */
final class NoRedirectHttpTransportFactory implements HttpTransportFactory {

  private static final String SHOULD_USE_PROXY_PROPERTY = "com.google.api.client.should_use_proxy";

  private static final HttpTransport TRANSPORT = new NoRedirectHttpTransport();

  @Override
  public HttpTransport create() {
    return TRANSPORT;
  }

  static final class NoRedirectHttpTransport extends HttpTransport {

    @Override
    protected LowLevelHttpRequest buildRequest(String method, String url) throws IOException {
      final URL target = URI.create(url).toURL();
      final var urlConnection =
          System.getProperty(SHOULD_USE_PROXY_PROPERTY) != null
              ? target.openConnection(httpsProxy())
              : target.openConnection();
      if (!(urlConnection instanceof HttpURLConnection connection)) {
        throw new IOException("The token request supports only HTTP and HTTPS URLs");
      }
      connection.setRequestMethod(method);
      connection.setInstanceFollowRedirects(false);
      return new NoRedirectHttpRequest(connection);
    }

    private static Proxy httpsProxy() {
      return new Proxy(
          Proxy.Type.HTTP,
          new InetSocketAddress(
              System.getProperty("https.proxyHost"),
              Integer.parseInt(System.getProperty("https.proxyPort"))));
    }
  }

  static final class NoRedirectHttpRequest extends LowLevelHttpRequest {

    private final HttpURLConnection connection;

    NoRedirectHttpRequest(HttpURLConnection connection) {
      this.connection = connection;
    }

    @Override
    public void addHeader(String name, String value) {
      connection.addRequestProperty(name, value);
    }

    @Override
    public void setTimeout(int connectTimeout, int readTimeout) {
      connection.setConnectTimeout(connectTimeout);
      connection.setReadTimeout(readTimeout);
    }

    @Override
    public LowLevelHttpResponse execute() throws IOException {
      final int statusCode;
      try {
        writeContent();
        statusCode = connection.getResponseCode();
      } catch (IOException e) {
        connection.disconnect();
        throw e;
      }
      return new NoRedirectHttpResponse(connection, statusCode);
    }

    private void writeContent() throws IOException {
      final StreamingContent content = getStreamingContent();
      if (content == null) {
        return;
      }
      final String contentType = getContentType();
      if (contentType != null) {
        addHeader("Content-Type", contentType);
      }
      final String contentEncoding = getContentEncoding();
      if (contentEncoding != null) {
        addHeader("Content-Encoding", contentEncoding);
      }
      final long contentLength = getContentLength();
      if (contentLength >= 0) {
        connection.setFixedLengthStreamingMode(contentLength);
      } else {
        connection.setChunkedStreamingMode(0);
      }
      connection.setDoOutput(true);
      try (OutputStream out = connection.getOutputStream()) {
        content.writeTo(out);
      }
    }
  }

  private static final class NoRedirectHttpResponse extends LowLevelHttpResponse {

    private final HttpURLConnection connection;
    private final int statusCode;
    private final List<String> headerNames = new ArrayList<>();
    private final List<String> headerValues = new ArrayList<>();

    private NoRedirectHttpResponse(HttpURLConnection connection, int statusCode) {
      this.connection = connection;
      this.statusCode = statusCode;
      final boolean redirect = statusCode >= 300 && statusCode < 400;
      // the entry with a null name is the status line
      for (var header : connection.getHeaderFields().entrySet()) {
        final String name = header.getKey();
        if (name == null || (redirect && name.equalsIgnoreCase("Location"))) {
          continue;
        }
        for (var value : header.getValue()) {
          if (value != null) {
            headerNames.add(name);
            headerValues.add(value);
          }
        }
      }
    }

    @Override
    public @Nullable InputStream getContent() {
      try {
        return connection.getInputStream();
      } catch (IOException e) {
        return connection.getErrorStream();
      }
    }

    @Override
    public @Nullable String getContentEncoding() {
      return connection.getContentEncoding();
    }

    @Override
    public long getContentLength() {
      return connection.getContentLengthLong();
    }

    @Override
    public @Nullable String getContentType() {
      return connection.getContentType();
    }

    @Override
    public @Nullable String getStatusLine() {
      return connection.getHeaderField(0);
    }

    @Override
    public int getStatusCode() {
      return statusCode;
    }

    @Override
    public @Nullable String getReasonPhrase() throws IOException {
      return connection.getResponseMessage();
    }

    @Override
    public int getHeaderCount() {
      return headerNames.size();
    }

    @Override
    public String getHeaderName(int index) {
      return headerNames.get(index);
    }

    @Override
    public String getHeaderValue(int index) {
      return headerValues.get(index);
    }

    @Override
    public void disconnect() {
      connection.disconnect();
    }
  }
}
