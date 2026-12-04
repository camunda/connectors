/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws;

import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.aws.model.impl.AwsBaseRequest;
import java.net.URI;
import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.regions.Region;

public class AwsClientSupport {

  /**
   * Set to {@code true} on a runtime to allow processes to send requests to a custom endpoint via
   * {@code configuration.endpoint}. Off by default.
   */
  public static final String ENDPOINT_OVERRIDE_ENABLED_ENV_VAR =
      "CAMUNDA_CONNECTOR_AWS_ENDPOINT_OVERRIDE_ENABLED";

  public static <B extends AwsClientBuilder<B, C>, C extends AutoCloseable> C createClient(
      B builder, AwsBaseRequest request) {
    AwsUtils.extractRegionOrDefault(request.getConfiguration(), null);
    return configureClient(builder, request).build();
  }

  public static <B extends AwsClientBuilder<B, C>, C extends AutoCloseable> B configureClient(
      B builder, AwsBaseRequest request) {
    return configureClient(
        builder,
        request,
        AwsHttpProxySupport.fromEnvironment(),
        "true".equalsIgnoreCase(System.getenv(ENDPOINT_OVERRIDE_ENABLED_ENV_VAR)));
  }

  static <B extends AwsClientBuilder<B, C>, C extends AutoCloseable> B configureClient(
      B builder, AwsBaseRequest request, boolean endpointOverrideEnabled) {
    return configureClient(
        builder, request, AwsHttpProxySupport.fromEnvironment(), endpointOverrideEnabled);
  }

  static <B extends AwsClientBuilder<B, C>, C extends AutoCloseable> B configureClient(
      B builder,
      AwsBaseRequest request,
      AwsHttpProxySupport proxySupport,
      boolean endpointOverrideEnabled) {
    builder.credentialsProvider(CredentialsProviderSupport.credentialsProvider(request));
    var config = request.getConfiguration();
    if (config != null && config.region() != null && !config.region().isBlank()) {
      builder.region(Region.of(config.region()));
    }
    URI endpointOverride = null;
    if (config != null && config.endpoint() != null && !config.endpoint().isBlank()) {
      if (!endpointOverrideEnabled) {
        throw new ConnectorInputException(
            "A custom AWS endpoint ('configuration.endpoint') is not allowed on this runtime. Remove"
                + " it from the process, or set "
                + ENDPOINT_OVERRIDE_ENABLED_ENV_VAR
                + "=true on the connector runtime to allow it.");
      }
      endpointOverride = URI.create(config.endpoint());
      builder.endpointOverride(endpointOverride);
    }
    return proxySupport.configure(builder, endpointOverride);
  }
}
