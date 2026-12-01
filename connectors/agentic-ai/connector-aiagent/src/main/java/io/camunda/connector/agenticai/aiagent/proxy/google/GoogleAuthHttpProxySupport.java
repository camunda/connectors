/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.proxy.google;

import com.google.api.client.http.HttpTransport;
import com.google.api.client.http.apache.ApacheHttpTransport;
import com.google.api.client.http.javanet.NetHttpTransport;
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
import org.apache.http.auth.AuthScope;
import org.apache.http.auth.UsernamePasswordCredentials;
import org.apache.http.impl.client.DefaultHttpClient;
import org.jspecify.annotations.Nullable;

/**
 * Provides HTTP proxy support for the token requests of google-auth-library credentials. The
 * support owns one transport, which it creates on first use and shuts down on {@link #close()}.
 */
public class GoogleAuthHttpProxySupport implements AutoCloseable {

  private final ProxyConfiguration proxyConfiguration;
  private @Nullable HttpTransport transport;

  public GoogleAuthHttpProxySupport(ProxyConfiguration proxyConfiguration) {
    this.proxyConfiguration = proxyConfiguration;
  }

  /**
   * Returns the factory for the transport of credentials that fetch or refresh their access tokens.
   * Every call of the factory returns the same transport. Requests go through the configured proxy
   * for their scheme, with the proxy credentials, unless the target host is a non-proxy host. When
   * no proxy is configured, the transport is the library default.
   *
   * <p>Proxy credentials are registered per proxy host and port. When the HTTP and the HTTPS proxy
   * share host and port but have different credentials, the credentials of the HTTPS proxy apply to
   * both.
   */
  public HttpTransportFactory httpTransportFactory() {
    return this::transport;
  }

  /** Shuts down the transport, if it was created. A later request creates a new one. */
  @Override
  public synchronized void close() throws IOException {
    final var current = transport;
    if (current != null) {
      transport = null;
      current.shutdown();
    }
  }

  private synchronized HttpTransport transport() {
    var current = transport;
    if (current == null) {
      current = createTransport();
      transport = current;
    }
    return current;
  }

  // deprecation: the Apache 4 based transport of the google-http-client is the only one that
  // supports proxy credentials, and the credentials are set on its deprecated DefaultHttpClient
  @SuppressWarnings("deprecation")
  private HttpTransport createTransport() {
    final var proxies =
        Stream.of(ProxyConfiguration.SCHEME_HTTP, ProxyConfiguration.SCHEME_HTTPS)
            .flatMap(scheme -> proxyConfiguration.getProxyDetails(scheme).stream())
            .toList();
    if (proxies.isEmpty()) {
      return new NetHttpTransport();
    }

    final var created =
        new ApacheHttpTransport.Builder()
            .setProxySelector(new HostNameProxySelector(new JdkProxySelector(proxyConfiguration)))
            .build();
    final var credentialsProvider =
        ((DefaultHttpClient) created.getHttpClient()).getCredentialsProvider();
    proxies.stream()
        .filter(ProxyDetails::hasCredentials)
        .forEach(proxy ->
            credentialsProvider.setCredentials(
                new AuthScope(proxy.host(), proxy.port()),
                new UsernamePasswordCredentials(proxy.user(), proxy.password())));
    return created;
  }

  /**
   * Apache HttpClient 4 looks up proxy credentials by the host of the proxy route. It uses the IP
   * address of a resolved proxy address, so the proxy addresses stay unresolved and keep the
   * configured host name.
   */
  private static final class HostNameProxySelector extends ProxySelector {
    private final ProxySelector delegate;

    HostNameProxySelector(ProxySelector delegate) {
      this.delegate = delegate;
    }

    @Override
    public List<Proxy> select(URI uri) {
      return delegate.select(uri).stream().map(HostNameProxySelector::unresolved).toList();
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
