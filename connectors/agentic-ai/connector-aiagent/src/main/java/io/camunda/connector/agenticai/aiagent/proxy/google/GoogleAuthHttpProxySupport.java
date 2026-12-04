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
import java.util.stream.Stream;
import org.apache.http.HttpHost;
import org.apache.http.HttpResponse;
import org.apache.http.auth.AuthScope;
import org.apache.http.auth.Credentials;
import org.apache.http.auth.NTCredentials;
import org.apache.http.auth.UsernamePasswordCredentials;
import org.apache.http.impl.client.BasicCredentialsProvider;
import org.apache.http.impl.client.DefaultHttpClient;
import org.apache.http.impl.client.TargetAuthenticationStrategy;
import org.apache.http.protocol.HttpContext;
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
   * the JVM proxy of a scheme without a connector proxy with the JVM proxy credentials. It answers
   * no challenge of the token server. The JDK transport cannot send Basic proxy credentials on
   * CONNECT tunnels, and the non-deprecated Apache transport is a separate artifact.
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

    final var created =
        new ApacheHttpTransport.Builder()
            .setProxySelector(new HostNameProxySelector(proxyConfiguration))
            .build();
    final var credentialsProvider =
        new ProxyCredentialsProvider(
            proxies.stream().map(proxy -> new AuthScope(proxy.host(), proxy.port())).toList());
    proxies.stream()
        .filter(ProxyDetails::hasCredentials)
        .forEach(proxy ->
            credentialsProvider.setCredentials(
                new AuthScope(proxy.host(), proxy.port()),
                new UsernamePasswordCredentials(proxy.user(), proxy.password())));
    final var client = (DefaultHttpClient) created.getHttpClient();
    client.setCredentialsProvider(credentialsProvider);
    client.setTargetAuthenticationStrategy(
        new TargetAuthenticationStrategy() {
          @Override
          public boolean isAuthenticationRequested(
              HttpHost host, HttpResponse response, HttpContext context) {
            return false;
          }
        });
    return created;
  }

  /**
   * Answers proxy challenges with the configured connector proxy credentials. For any other proxy,
   * which the JVM proxy settings selected, it falls back to the proxy credentials of the JVM {@code
   * Authenticator}, then to the {@code http(s).proxyUser} and {@code http(s).proxyPassword} system
   * properties. A connector proxy never gets JVM credentials.
   */
  private static final class ProxyCredentialsProvider extends BasicCredentialsProvider {
    private final List<AuthScope> connectorProxies;

    ProxyCredentialsProvider(List<AuthScope> connectorProxies) {
      this.connectorProxies = connectorProxies;
    }

    @Override
    public @Nullable Credentials getCredentials(AuthScope scope) {
      final var configured = super.getCredentials(scope);
      if (configured != null
          || connectorProxies.stream().anyMatch(proxy -> scope.match(proxy) >= 0)) {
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
              + System.getProperty(protocol + ".proxyPort");
      return user != null && proxy.equalsIgnoreCase(scope.getHost() + ":" + scope.getPort())
          ? new PasswordAuthentication(
              user, System.getProperty(protocol + ".proxyPassword", "").toCharArray())
          : null;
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
