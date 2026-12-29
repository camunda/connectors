/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.util;

import com.azure.core.http.HttpClient;
import com.azure.core.http.ProxyOptions;
import com.azure.core.util.HttpClientOptions;
import io.camunda.connector.http.client.proxy.NonProxyHosts;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.Optional;
import java.util.stream.Collectors;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.http.apache.ApacheHttpClient;

public final class ProxyUtil {
  private ProxyUtil() {}

  public static URI toUri(ProxyConfiguration.ProxyDetails proxyDetails) {
    return URI.create(
        proxyDetails.scheme() + "://" + proxyDetails.host() + ":" + proxyDetails.port());
  }

  public static ProxyOptions toAzureProxyOptions(ProxyConfiguration.ProxyDetails proxyDetails) {
    ProxyOptions proxyOptions =
        new ProxyOptions(
            ProxyOptions.Type.HTTP,
            new InetSocketAddress(proxyDetails.host(), proxyDetails.port()));
    // Non-proxy hosts patterns are sanitized inside ProxyOptions
    proxyOptions.setNonProxyHosts(
        NonProxyHosts.getNonProxyHostsPatterns().distinct().collect(Collectors.joining("|")));
    if (proxyDetails.hasCredentials()) {
      proxyOptions.setCredentials(proxyDetails.user(), proxyDetails.password());
    }
    return proxyOptions;
  }

  /** Azure credential policies require HTTPS, so only the HTTPS proxy applies. */
  public static Optional<HttpClient> createAzureHttpClient(ProxyConfiguration proxyConfig) {
    return proxyConfig
        .getProxyDetails(ProxyConfiguration.SCHEME_HTTPS)
        .map(ProxyUtil::toAzureProxyOptions)
        .map(options -> HttpClient.createDefault(new HttpClientOptions().setProxyOptions(options)));
  }

  public static SdkHttpClient createAwsProxyAwareHttpClient(
      ProxyConfiguration proxyConfig, String schemeName) {
    software.amazon.awssdk.http.apache.ProxyConfiguration.Builder awsProxyConfigBuilder =
        software.amazon.awssdk.http.apache.ProxyConfiguration.builder()
            .useSystemPropertyValues(true);

    proxyConfig
        .getProxyDetails(schemeName)
        .ifPresent(proxyDetails -> {
          awsProxyConfigBuilder
              .scheme(proxyDetails.scheme())
              .endpoint(ProxyUtil.toUri(proxyDetails))
              // the SDK does not sanitize the patterns
              .nonProxyHosts(
                  NonProxyHosts.getNonProxyHostRegexPatterns().collect(Collectors.toSet()));

          if (proxyDetails.hasCredentials()) {
            awsProxyConfigBuilder.username(proxyDetails.user());
            awsProxyConfigBuilder.password(proxyDetails.password());
          }
        });

    return ApacheHttpClient.builder().proxyConfiguration(awsProxyConfigBuilder.build()).build();
  }
}
