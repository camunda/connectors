/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import io.camunda.connector.test.utils.proxy.RecordingProxy;
import java.net.URI;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sts.StsAsyncClient;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.StsClientBuilder;

class AwsHttpProxySupportTest {

  // never resolvable: only the proxy can have received the request
  private static final String TARGET = "http://aws.invalid";

  private final RecordingProxy proxy = RecordingProxy.start();

  @AfterEach
  void stopProxy() {
    proxy.close();
  }

  private AwsHttpProxySupport viaTestProxy() {
    return new AwsHttpProxySupport(
        protocol -> Optional.of(new ProxyDetails("http", proxy.host(), proxy.port(), null, null)));
  }

  private static <B extends AwsClientBuilder<B, ?>> B client(B builder, AwsHttpProxySupport proxy) {
    URI endpoint = URI.create(TARGET);
    return proxy.configure(
        builder
            .region(Region.EU_CENTRAL_1)
            .credentialsProvider(
                StaticCredentialsProvider.create(AwsBasicCredentials.create("key", "secret")))
            .endpointOverride(endpoint),
        endpoint);
  }

  @Test
  void routesSyncClientThroughProxy() {
    try (StsClient sts = client(StsClient.builder(), viaTestProxy()).build()) {
      catchThrowable(sts::getCallerIdentity);
    }

    assertThat(proxy.requestLines()).isNotEmpty().allMatch(l -> l.contains("aws.invalid"));
  }

  @Test
  void routesAsyncClientThroughProxy() {
    try (StsAsyncClient sts = client(StsAsyncClient.builder(), viaTestProxy()).build()) {
      catchThrowable(() -> sts.getCallerIdentity().join());
    }

    assertThat(proxy.requestLines()).isNotEmpty().allMatch(l -> l.contains("aws.invalid"));
  }

  @Test
  void leavesBuilderUntouchedWithoutProxy() {
    StsClientBuilder builder = mock(StsClientBuilder.class);

    new AwsHttpProxySupport(ProxyConfiguration.NONE)
        .configure(builder, URI.create("https://sts.amazonaws.com"));

    verifyNoInteractions(builder);
  }

  @Test
  void syncClientSendsProxyCredentialsUpFront() {
    var withCredentials =
        new AwsHttpProxySupport(protocol ->
            Optional.of(new ProxyDetails("http", proxy.host(), proxy.port(), "user", "secret")));

    try (StsClient sts = client(StsClient.builder(), withCredentials).build()) {
      catchThrowable(sts::getCallerIdentity);
    }

    // base64 of user:secret, on the first request already
    assertThat(proxy.proxyAuthorizations()).first().isEqualTo("Basic dXNlcjpzZWNyZXQ=");
  }

  @Test
  void bracketsIpv6ProxyHosts() {
    var endpoint =
        AwsHttpProxySupport.proxyEndpoint(new ProxyDetails("http", "::1", 3128, null, null));

    assertThat(endpoint.getHost()).isEqualTo("[::1]");
    assertThat(endpoint.getPort()).isEqualTo(3128);
  }
}
