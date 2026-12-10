/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.proxy.google;

import com.google.api.client.http.HttpTransport;
import com.google.api.client.http.apache.ApacheHttpTransport;
import com.google.auth.http.HttpTransportFactory;
import io.camunda.connector.http.client.client.jdk.proxy.JdkProxySelector;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.util.List;
import java.util.stream.Stream;
import org.apache.http.HttpHeaders;
import org.apache.http.HttpResponse;
import org.apache.http.auth.AuthScope;
import org.apache.http.auth.UsernamePasswordCredentials;
import org.apache.http.impl.client.DefaultHttpClient;
import org.apache.http.protocol.HttpContext;

/** Provides HTTP proxy support for the token requests of google-auth-library credentials. */
public class GoogleAuthHttpProxySupport implements AutoCloseable {

  private final ProxyConfiguration proxyConfiguration;
  private final HttpTransport transport;

  public GoogleAuthHttpProxySupport(ProxyConfiguration proxyConfiguration) {
    this.proxyConfiguration = proxyConfiguration;
    this.transport = createTransport();
  }

  /** Returns the factory of the proxy-aware transport for credentials that fetch access tokens. */
  public HttpTransportFactory httpTransportFactory() {
    return () -> transport;
  }

  @Override
  public void close() throws IOException {
    transport.shutdown();
  }

  /**
   * Returns an Apache transport that answers proxy challenges with the configured credentials and
   * does not follow redirects. The JDK transport cannot send Basic proxy credentials on CONNECT
   * tunnels, and the non-deprecated Apache transport is a separate artifact.
   *
   * <p>google-http-client follows a redirect when a 3xx response has a {@code Location} header, and
   * google-auth offers no way to turn that off. The transport removes the {@code Location} header
   * from a 3xx response, so the token request fails with an {@code HttpResponseException}.
   */
  @SuppressWarnings("deprecation")
  private HttpTransport createTransport() {
    final var proxies =
        Stream.of(ProxyConfiguration.SCHEME_HTTP, ProxyConfiguration.SCHEME_HTTPS)
            .flatMap(scheme -> proxyConfiguration.getProxyDetails(scheme).stream())
            .toList();

    final var created =
        new ApacheHttpTransport.Builder()
            .setProxySelector(new HostNameProxySelector(proxyConfiguration))
            .build();
    final var httpClient = (DefaultHttpClient) created.getHttpClient();
    httpClient.addResponseInterceptor(GoogleAuthHttpProxySupport::removeRedirectLocation);
    final var credentialsProvider = httpClient.getCredentialsProvider();
    proxies.stream()
        .filter(ProxyDetails::hasCredentials)
        .forEach(proxy ->
            credentialsProvider.setCredentials(
                new AuthScope(proxy.host(), proxy.port()),
                new UsernamePasswordCredentials(proxy.user(), proxy.password())));
    return created;
  }

  private static void removeRedirectLocation(HttpResponse response, HttpContext context) {
    final int statusCode = response.getStatusLine().getStatusCode();
    if (statusCode >= 300 && statusCode < 400) {
      response.removeHeaders(HttpHeaders.LOCATION);
    }
  }

  /**
   * Selects the connector proxy of the scheme, and the JVM proxy settings for a scheme without one.
   * Keeps the proxy host name, because Apache HttpClient 4 looks up credentials by that name.
   */
  private static final class HostNameProxySelector extends ProxySelector {
    private final ProxyConfiguration proxyConfiguration;
    private final ProxySelector delegate;

    HostNameProxySelector(ProxyConfiguration proxyConfiguration) {
      this.proxyConfiguration = proxyConfiguration;
      this.delegate = new JdkProxySelector(proxyConfiguration);
    }

    @Override
    public List<Proxy> select(URI uri) {
      final var jvmDefault = ProxySelector.getDefault();
      final var source =
          jvmDefault != null && proxyConfiguration.getProxyDetails(uri.getScheme()).isEmpty()
              ? jvmDefault
              : delegate;
      return source.select(uri).stream().map(HostNameProxySelector::unresolved).toList();
    }

    @Override
    public void connectFailed(URI uri, SocketAddress address, IOException failure) {
      delegate.connectFailed(uri, address, failure);
    }

    private static Proxy unresolved(Proxy proxy) {
      return proxy.address() instanceof InetSocketAddress address
          ? new Proxy(
              proxy.type(),
              InetSocketAddress.createUnresolved(address.getHostString(), address.getPort()))
          : proxy;
    }
  }
}
