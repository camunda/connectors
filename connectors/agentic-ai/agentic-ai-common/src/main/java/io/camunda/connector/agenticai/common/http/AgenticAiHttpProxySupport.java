/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.common.http;

import io.camunda.connector.http.client.client.jdk.proxy.JdkHttpClientProxyConfigurator;
import io.camunda.connector.http.client.proxy.NonProxyHosts;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URI;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Provides HTTP proxy support utilities for Agentic AI connectors. */
public class AgenticAiHttpProxySupport {
  private static final Logger LOG = LoggerFactory.getLogger(AgenticAiHttpProxySupport.class);

  private final ProxyConfiguration proxyConfiguration;
  private final JdkHttpClientProxyConfigurator jdkHttpClientProxyConfigurator;

  public AgenticAiHttpProxySupport(ProxyConfiguration proxyConfiguration) {
    this.proxyConfiguration = proxyConfiguration;
    this.jdkHttpClientProxyConfigurator = new JdkHttpClientProxyConfigurator(proxyConfiguration);
  }

  public ProxyConfiguration getProxyConfiguration() {
    return proxyConfiguration;
  }

  public JdkHttpClientProxyConfigurator getJdkHttpClientProxyConfigurator() {
    return jdkHttpClientProxyConfigurator;
  }

  /**
   * Returns the proxy configured for the scheme of the target, if any, together with any
   * credentials for an OkHttp-based SDK's own proxy authenticator (e.g. anthropic-java,
   * openai-java, which accept a {@link Proxy} rather than a pre-built HTTP client).
   *
   * <p>The rules apply in this order:
   *
   * <ol>
   *   <li>When the host of the target matches a non-proxy host pattern ({@link
   *       NonProxyHosts#isNonProxyHost}), returns {@link Proxy#NO_PROXY}, a direct connection,
   *       whether or not a connector proxy is configured.
   *   <li>Otherwise, returns the connector proxy of the scheme of the target.
   *   <li>Otherwise, returns empty.
   * </ol>
   *
   * <p>A target without a parsed host, such as a host name with an underscore, skips the first
   * rule.
   */
  public Optional<OkHttpProxy> okHttpProxy(URI target) {
    final var host = target.getHost();
    if (host != null && NonProxyHosts.isNonProxyHost(host)) {
      return Optional.of(new OkHttpProxy(Proxy.NO_PROXY, null, null));
    }
    final var scheme = target.getScheme();
    return proxyConfiguration
        .getProxyDetails(scheme)
        .map(proxyDetails -> {
          LOG.debug(
              "Using proxy for target scheme [{}] => [{}:{}]",
              scheme,
              proxyDetails.host(),
              proxyDetails.port());
          final var proxy =
              new Proxy(
                  Proxy.Type.HTTP, new InetSocketAddress(proxyDetails.host(), proxyDetails.port()));
          return proxyDetails.hasCredentials()
              ? new OkHttpProxy(proxy, proxyDetails.user(), proxyDetails.password())
              : new OkHttpProxy(proxy, null, null);
        });
  }

  /** Proxy plus optional credentials in a form neutral to any OkHttp-based SDK. */
  public record OkHttpProxy(Proxy proxy, @Nullable String username, @Nullable String password) {
    /**
     * Returns whether the proxy has a username and a password, as {@code ProxyDetails} requires.
     */
    public boolean hasCredentials() {
      return username != null && !username.isBlank() && password != null && !password.isEmpty();
    }
  }
}
