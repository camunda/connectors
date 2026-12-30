/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. Camunda licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.camunda.connector.http.client.client.apache.proxy;

import java.io.Closeable;
import java.io.IOException;
import javax.net.ssl.SSLContext;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.DefaultRedirectStrategy;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.DefaultClientTlsStrategy;
import org.apache.hc.core5.http.ClassicHttpRequest;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.io.HttpClientResponseHandler;
import org.apache.hc.core5.http.io.SocketConfig;
import org.apache.hc.core5.util.Timeout;
import org.apache.hc.core5.util.VersionInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Builder for creating a {@link CloseableHttpClient} with proxy support. This class is thread-safe.
 */
public class ProxyAwareHttpClient implements Closeable {
  private static final Logger LOG = LoggerFactory.getLogger(ProxyAwareHttpClient.class);

  private final ProxyHandler proxyHandler = new ProxyHandler();
  private final TimeoutConfiguration timeoutConfiguration;
  private final ProxyContext proxyContext;
  private final CloseableHttpClient client;
  private final boolean followRedirects;
  private final SSLContext sslContext;
  private final boolean automaticRetriesDisabled;

  public record TimeoutConfiguration(int connectionTimeoutInSeconds, int readTimeoutInSeconds) {}

  public record ProxyContext(String scheme, String host) {}

  public ProxyAwareHttpClient(
      TimeoutConfiguration timeoutConfiguration,
      ProxyContext proxyContext,
      boolean followRedirects) {
    this(timeoutConfiguration, proxyContext, followRedirects, null);
  }

  public ProxyAwareHttpClient(
      TimeoutConfiguration timeoutConfiguration,
      ProxyContext proxyContext,
      boolean followRedirects,
      SSLContext sslContext) {
    this(timeoutConfiguration, proxyContext, followRedirects, sslContext, false);
  }

  public ProxyAwareHttpClient(
      TimeoutConfiguration timeoutConfiguration,
      ProxyContext proxyContext,
      boolean followRedirects,
      SSLContext sslContext,
      boolean automaticRetriesDisabled) {
    this.timeoutConfiguration = timeoutConfiguration;
    this.proxyContext = proxyContext;
    this.followRedirects = followRedirects;
    this.sslContext = sslContext;
    this.automaticRetriesDisabled = automaticRetriesDisabled;
    this.client = createClient();
  }

  @Override
  public void close() throws IOException {
    if (client != null) {
      client.close();
    }
  }

  public <T> T execute(ClassicHttpRequest request, HttpClientResponseHandler<T> responseHandler)
      throws IOException {
    return client.execute(request, responseHandler);
  }

  /**
   * Executes the request without closing the response. The caller MUST close the returned response
   * and this client to release the connection.
   */
  public ClassicHttpResponse executeOpen(ClassicHttpRequest request) throws IOException {
    return client.executeOpen(null, request, null);
  }

  private CloseableHttpClient createClient() {
    var builder = createHttpClientBuilder();

    setProxyIfConfigured(proxyContext, builder);

    builder
        .setDefaultRequestConfig(getRequestTimeoutConfig(timeoutConfiguration))
        .setUserAgent(userAgent())
        .useSystemProperties();
    if (!followRedirects) {
      builder.disableRedirectHandling();
    } else {
      builder.setRedirectStrategy(DefaultRedirectStrategy.INSTANCE);
    }
    if (automaticRetriesDisabled) {
      builder.disableAutomaticRetries();
    }
    return builder.build();
  }

  /**
   * The same user agent {@link HttpClientBuilder#build()} would pick with {@code
   * useSystemProperties()}: the {@code http.agent} system property if set, otherwise the Apache
   * HttpClient default. Without an explicit user agent, every {@code build()} reads {@code
   * version.properties} from the httpclient5 jar to compute that default. In the nested-jar
   * runtime, such a read on a virtual thread can trigger a class-loading deadlock (see
   * camunda/connectors#10102), so the default is computed once and cached.
   */
  static String userAgent() {
    var systemUserAgent = System.getProperty("http.agent");
    return systemUserAgent != null ? systemUserAgent : DefaultUserAgent.VALUE;
  }

  private static final class DefaultUserAgent {
    private static final String VALUE =
        VersionInfo.getSoftwareInfo(
            "Apache-HttpClient", "org.apache.hc.client5", HttpClientBuilder.class);
  }

  private void setProxyIfConfigured(ProxyContext proxyContext, HttpClientBuilder builder) {
    proxyHandler
        .getProxyDetails(proxyContext.scheme())
        .ifPresent(proxyDetails -> {
          HttpHost proxyHttpHost =
              new HttpHost(proxyDetails.scheme(), proxyDetails.host(), proxyDetails.port());
          LOG.debug(
              "Using proxy for target scheme [{}] and host [{}] => [{}]",
              proxyContext.scheme(),
              proxyContext.host(),
              proxyHttpHost);
          builder.setDefaultCredentialsProvider(
              proxyHandler.getCredentialsProvider(proxyContext.scheme()));
          builder.setRoutePlanner(new ProxyRoutePlanner(proxyHttpHost));
        });
  }

  private HttpClientBuilder createHttpClientBuilder() {
    return HttpClients.custom().setConnectionManager(createConnectionManager());
  }

  private PoolingHttpClientConnectionManager createConnectionManager() {
    var builder =
        PoolingHttpClientConnectionManagerBuilder.create()
            .setMaxConnTotal(Integer.MAX_VALUE)
            .setMaxConnPerRoute(Integer.MAX_VALUE)
            .setDefaultSocketConfig(SocketConfig.custom().setSoKeepAlive(true).build())
            .setDefaultConnectionConfig(
                ConnectionConfig.custom()
                    .setConnectTimeout(
                        Timeout.ofSeconds(timeoutConfiguration.connectionTimeoutInSeconds()))
                    .build());
    if (sslContext != null) {
      builder.setTlsSocketStrategy(new DefaultClientTlsStrategy(sslContext));
    }
    return builder.build();
  }

  private RequestConfig getRequestTimeoutConfig(TimeoutConfiguration timeoutConfiguration) {
    return RequestConfig.custom()
        .setConnectionRequestTimeout(
            Timeout.ofSeconds(timeoutConfiguration.connectionTimeoutInSeconds()))
        .setResponseTimeout(Timeout.ofSeconds(timeoutConfiguration.readTimeoutInSeconds()))
        .build();
  }
}
