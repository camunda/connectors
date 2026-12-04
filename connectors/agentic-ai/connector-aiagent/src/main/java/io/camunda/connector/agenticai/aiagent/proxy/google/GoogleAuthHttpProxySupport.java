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
import java.net.Authenticator;
import java.net.Authenticator.RequestorType;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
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
import org.apache.http.auth.NTCredentials;
import org.apache.http.auth.UsernamePasswordCredentials;
import org.apache.http.impl.client.BasicCredentialsProvider;
import org.apache.http.impl.client.DefaultHttpClient;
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
   * transport that answers proxy challenges with the configured credentials, and the challenges of
   * the JVM proxy of a scheme without a connector proxy with the JVM proxy credentials. The JDK
   * transport cannot send Basic proxy credentials on CONNECT tunnels, and the non-deprecated Apache
   * transport is a separate artifact.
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

    final Set<String> jvmProxies = ConcurrentHashMap.newKeySet();
    final var created =
        new ApacheHttpTransport.Builder()
            .setProxySelector(new HostNameProxySelector(proxyConfiguration, jvmProxies))
            .build();
    final var credentialsProvider = new ProxyCredentialsProvider(jvmProxies);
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
   * Answers proxy challenges with the configured connector proxy credentials. For a proxy that the
   * JVM proxy settings selected, it falls back to the proxy credentials of the JVM {@code
   * Authenticator}, then to the {@code http(s).proxyUser} and {@code http(s).proxyPassword} system
   * properties, with the JVM default proxy port when {@code http(s).proxyPort} is not set. Neither
   * the token server nor a connector proxy at another address ever gets JVM credentials.
   */
  static final class ProxyCredentialsProvider extends BasicCredentialsProvider {
    private final Set<String> jvmProxies;

    ProxyCredentialsProvider(Set<String> jvmProxies) {
      this.jvmProxies = jvmProxies;
    }

    @Override
    public @Nullable Credentials getCredentials(AuthScope scope) {
      final var configured = super.getCredentials(scope);
      if (configured != null || !jvmProxies.contains(address(scope.getHost(), scope.getPort()))) {
        return configured;
      }
      var jvm =
          Authenticator.requestPasswordAuthentication(
              scope.getHost(),
              null,
              scope.getPort(),
              "http",
              scope.getRealm(),
              scope.getScheme(),
              null,
              RequestorType.PROXY);
      if (jvm == null) {
        jvm = systemPropertyCredentials("http", scope);
      }
      if (jvm == null) {
        jvm = systemPropertyCredentials("https", scope);
      }
      if (jvm == null) {
        return null;
      }
      final var password = new String(jvm.getPassword());
      return "NTLM".equalsIgnoreCase(scope.getScheme())
          ? new NTCredentials(jvm.getUserName(), password, null, null)
          : new UsernamePasswordCredentials(jvm.getUserName(), password);
    }

    private static @Nullable PasswordAuthentication systemPropertyCredentials(
        String protocol, AuthScope scope) {
      final var user = System.getProperty(protocol + ".proxyUser");
      final var proxy =
          System.getProperty(protocol + ".proxyHost")
              + ":"
              + System.getProperty(protocol + ".proxyPort", "http".equals(protocol) ? "80" : "443");
      return user != null && proxy.equalsIgnoreCase(scope.getHost() + ":" + scope.getPort())
          ? new PasswordAuthentication(
              user, System.getProperty(protocol + ".proxyPassword", "").toCharArray())
          : null;
    }
  }

  /**
   * Selects the connector proxy of the scheme, and the JVM proxy settings for a scheme without one.
   * Keeps the proxy host name, because Apache HttpClient 4 looks up credentials by that name, and
   * records the address of each proxy that the JVM proxy settings selected.
   */
  private static final class HostNameProxySelector extends ProxySelector {
    private final ProxyConfiguration proxyConfiguration;
    private final Set<String> jvmProxies;
    private final ProxySelector delegate;

    HostNameProxySelector(ProxyConfiguration proxyConfiguration, Set<String> jvmProxies) {
      this.proxyConfiguration = proxyConfiguration;
      this.jvmProxies = jvmProxies;
      this.delegate = new JdkProxySelector(proxyConfiguration);
    }

    @Override
    public List<Proxy> select(URI uri) {
      final var jvmDefault = ProxySelector.getDefault();
      if (jvmDefault == null || proxyConfiguration.getProxyDetails(uri.getScheme()).isPresent()) {
        return delegate.select(uri).stream().map(HostNameProxySelector::unresolved).toList();
      }
      final var selected =
          jvmDefault.select(uri).stream().map(HostNameProxySelector::unresolved).toList();
      selected.stream()
          .map(Proxy::address)
          .filter(InetSocketAddress.class::isInstance)
          .map(InetSocketAddress.class::cast)
          .forEach(address -> jvmProxies.add(address(address.getHostString(), address.getPort())));
      return selected;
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
