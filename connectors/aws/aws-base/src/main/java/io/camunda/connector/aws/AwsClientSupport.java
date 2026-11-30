/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws;

import io.camunda.connector.aws.model.impl.AwsBaseRequest;
import java.net.URI;
import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.regions.Region;

public class AwsClientSupport {

  public static <B extends AwsClientBuilder<B, C>, C extends AutoCloseable> C createClient(
      B builder, AwsBaseRequest request) {
    AwsUtils.extractRegionOrDefault(request.getConfiguration(), null);
    return configureClient(builder, request).build();
  }

  public static <B extends AwsClientBuilder<B, C>, C extends AutoCloseable> B configureClient(
      B builder, AwsBaseRequest request) {
    return configureClient(builder, request, AwsHttpProxySupport.fromEnvironment());
  }

  static <B extends AwsClientBuilder<B, C>, C extends AutoCloseable> B configureClient(
      B builder, AwsBaseRequest request, AwsHttpProxySupport proxySupport) {
    builder.credentialsProvider(CredentialsProviderSupport.credentialsProvider(request));
    var config = request.getConfiguration();
    if (config != null && config.region() != null && !config.region().isBlank()) {
      builder.region(Region.of(config.region()));
    }
    URI endpointOverride = null;
    if (config != null && config.endpoint() != null && !config.endpoint().isBlank()) {
      endpointOverride = URI.create(config.endpoint());
      builder.endpointOverride(endpointOverride);
    }
    return proxySupport.configure(builder, endpointOverride);
  }
}
