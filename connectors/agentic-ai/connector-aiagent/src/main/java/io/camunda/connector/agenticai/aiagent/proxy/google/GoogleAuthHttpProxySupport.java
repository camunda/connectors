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
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import org.apache.http.auth.AuthScope;
import org.apache.http.auth.Credentials;
import org.apache.http.auth.UsernamePasswordCredentials;
import org.apache.http.impl.client.DefaultHttpClient;
import org.apache.http.impl.client.SystemDefaultCredentialsProvider;
import org.jspecify.annotations.Nullable;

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
   * Returns a {@code NetHttpTransport} when no connector proxy is configured, else an Apache
   * transport that answers proxy challenges with the configured credentials. For any other proxy,
   * such as the JVM proxy of a scheme without a connector proxy, it uses the credentials of the JVM
   * {@code Authenticator}. The JDK transport cannot send Basic proxy credentials on CONNECT
   * tunnels, and the non-deprecated Apache transport is a separate artifact.
   */
  @SuppressWarnings("deprecation")
  private HttpTransport createTransport() {
    final var proxies =
        Stream.of(ProxyConfiguration.SCHEME_HTTP, ProxyConfiguration.SCHEME_HTTPS)
            .flatMap(scheme -> proxyConfiguration.getProxyDetails(scheme).stream())
            .toList();
    if (proxies.isEmpty()) {
      return new NetHttpTransport();
    }

    final Set<String> selectedProxies = ConcurrentHashMap.newKeySet();
    final var created =
        new ApacheHttpTransport.Builder()
            .setProxySelector(new HostNameProxySelector(proxyConfiguration, selectedProxies))
            .build();
    final var credentialsProvider = new ProxyCredentialsProvider(selectedProxies);
    proxies.stream()
        .filter(ProxyDetails::hasCredentials)
        .forEach(proxy ->
            credentialsProvider.setCredentials(
                new AuthScope(proxy.host(), proxy.port()),
                new UsernamePasswordCredentials(proxy.user(), proxy.password())));
    ((DefaultHttpClient) created.getHttpClient()).setCredentialsProvider(credentialsProvider);
    return created;
  }

  private static String address(String host, int port) {
    return host.toLowerCase(Locale.ROOT) + ":" + port;
  }

  /**
   * Answers only the challenges of the proxies that the proxy selector returned, so the token
   * server never gets proxy credentials.
   */
  private static final class ProxyCredentialsProvider extends SystemDefaultCredentialsProvider {
    private final Set<String> selectedProxies;

    ProxyCredentialsProvider(Set<String> selectedProxies) {
      this.selectedProxies = selectedProxies;
    }

    @Override
    public @Nullable Credentials getCredentials(AuthScope scope) {
      return selectedProxies.contains(address(scope.getHost(), scope.getPort()))
          ? super.getCredentials(scope)
          : null;
    }
  }

  /**
   * Selects the connector proxy of the scheme, and the JVM proxy settings for a scheme without one.
   * Keeps the proxy host name, because Apache HttpClient 4 looks up credentials by that name, and
   * records the address of each selected proxy.
   */
  private static final class HostNameProxySelector extends ProxySelector {
    private final ProxyConfiguration proxyConfiguration;
    private final Set<String> selectedProxies;
    private final ProxySelector delegate;

    HostNameProxySelector(ProxyConfiguration proxyConfiguration, Set<String> selectedProxies) {
      this.proxyConfiguration = proxyConfiguration;
      this.selectedProxies = selectedProxies;
      this.delegate = new JdkProxySelector(proxyConfiguration);
    }

    @Override
    public List<Proxy> select(URI uri) {
      final var jvmDefault = ProxySelector.getDefault();
      final var source =
          jvmDefault != null && proxyConfiguration.getProxyDetails(uri.getScheme()).isEmpty()
              ? jvmDefault
              : delegate;
      return source.select(uri).stream().map(this::unresolved).toList();
    }

    @Override
    public void connectFailed(URI uri, SocketAddress address, IOException failure) {
      delegate.connectFailed(uri, address, failure);
    }

    private Proxy unresolved(Proxy proxy) {
      if (!(proxy.address() instanceof InetSocketAddress address)) {
        return proxy;
      }
      selectedProxies.add(address(address.getHostString(), address.getPort()));
      return new Proxy(
          proxy.type(),
          InetSocketAddress.createUnresolved(address.getHostString(), address.getPort()));
    }
  }
}
