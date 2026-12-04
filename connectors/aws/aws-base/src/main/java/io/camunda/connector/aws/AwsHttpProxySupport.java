/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws;

import io.camunda.connector.http.client.proxy.EnvironmentProxyConfiguration;
import io.camunda.connector.http.client.proxy.NonProxyHosts;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.client.builder.SdkAsyncClientBuilder;
import software.amazon.awssdk.core.client.builder.SdkClientBuilder;
import software.amazon.awssdk.core.client.builder.SdkSyncClientBuilder;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.http.nio.netty.NettyNioAsyncHttpClient;

/**
 * Routes AWS SDK clients through the connector HTTP proxy ({@code CONNECTOR_HTTP(S)_PROXY_*}, or
 * {@code CONNECTOR_HTTP(S)_PLAIN_PROXY_*} when set). The SDK does not read these variables itself,
 * so without this its clients connect directly.
 *
 * <p>When no proxy is configured for the target scheme, the builder is left untouched and the SDK
 * keeps its default HTTP client.
 */
public final class AwsHttpProxySupport {

  private static final Logger LOG = LoggerFactory.getLogger(AwsHttpProxySupport.class);

  private final ProxyConfiguration proxyConfiguration;

  public AwsHttpProxySupport(ProxyConfiguration proxyConfiguration) {
    this.proxyConfiguration = proxyConfiguration;
  }

  public static AwsHttpProxySupport fromEnvironment() {
    // the PLAIN variables take precedence: the SDK clients cannot use a proxy served over TLS
    return new AwsHttpProxySupport(EnvironmentProxyConfiguration.withPlainProxySupport());
  }

  /**
   * Sets a proxied HTTP client on a sync ({@link Apache5HttpClient}) or async ({@link
   * NettyNioAsyncHttpClient}) client builder.
   *
   * @param endpointOverride the custom endpoint, if any; its scheme selects the proxy to use
   */
  public <B extends SdkClientBuilder<B, ?>> B configure(B builder, URI endpointOverride) {
    String targetScheme =
        endpointOverride != null && endpointOverride.getScheme() != null
            ? endpointOverride.getScheme()
            : ProxyConfiguration.SCHEME_HTTPS;
    proxyConfiguration
        .getProxyDetails(targetScheme)
        .ifPresent(details -> {
          LOG.debug(
              "Using proxy for AWS target scheme [{}] => [{}://{}:{}]",
              targetScheme,
              details.scheme(),
              details.host(),
              details.port());
          if (builder instanceof SdkSyncClientBuilder<?, ?> sync) {
            sync.httpClientBuilder(syncHttpClient(details));
          } else if (builder instanceof SdkAsyncClientBuilder<?, ?> async) {
            async.httpClientBuilder(asyncHttpClient(details));
          } else {
            throw new IllegalStateException(
                "Cannot configure a proxy on AWS client builder " + builder.getClass().getName());
          }
        });
    return builder;
  }

  static Apache5HttpClient.Builder syncHttpClient(ProxyDetails details) {
    var proxy =
        software.amazon.awssdk.http.apache5.ProxyConfiguration.builder()
            .useSystemPropertyValues(false)
            .useEnvironmentVariableValues(false)
            .scheme(details.scheme())
            .endpoint(proxyEndpoint(details))
            .nonProxyHosts(nonProxyHosts());
    if (details.hasCredentials()) {
      // up front: a streamed request body (e.g. an S3 upload) cannot be resent after a 407
      proxy
          .username(details.user())
          .password(details.password())
          .preemptiveBasicAuthenticationEnabled(true);
    }
    return Apache5HttpClient.builder().proxyConfiguration(proxy.build());
  }

  static NettyNioAsyncHttpClient.Builder asyncHttpClient(ProxyDetails details) {
    var proxy =
        software.amazon.awssdk.http.nio.netty.ProxyConfiguration.builder()
            .useSystemPropertyValues(false)
            .useEnvironmentVariableValues(false)
            .scheme(details.scheme())
            .host(details.host())
            .port(details.port())
            .nonProxyHosts(nonProxyHosts());
    if (details.hasCredentials()) {
      proxy.username(details.user()).password(details.password());
    }
    return NettyNioAsyncHttpClient.builder().proxyConfiguration(proxy.build());
  }

  // the URI constructor brackets IPv6 literals: the SDK ignores a proxy endpoint without a host
  static URI proxyEndpoint(ProxyDetails details) {
    try {
      return new URI(details.scheme(), null, details.host(), details.port(), null, null, null);
    } catch (URISyntaxException e) {
      throw new IllegalArgumentException("Invalid proxy host: " + details.host(), e);
    }
  }

  // both AWS HTTP clients match non-proxy hosts as regular expressions
  private static Set<String> nonProxyHosts() {
    return NonProxyHosts.getNonProxyHostRegexPatterns().collect(Collectors.toSet());
  }
}
