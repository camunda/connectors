/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.common.suppliers;

import io.camunda.connector.aws.AwsHttpProxySupport;
import java.net.URI;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;

public class DefaultAmazonSQSClientSupplier implements AmazonSQSClientSupplier {

  public SqsClient sqsClient(
      final AwsCredentialsProvider credentialsProvider, final String region) {
    return AwsHttpProxySupport.fromEnvironment()
        .configure(
            SqsClient.builder().credentialsProvider(credentialsProvider).region(Region.of(region)),
            null)
        .build();
  }

  public SqsClient sqsClient(
      final AwsCredentialsProvider credentialsProvider,
      final String region,
      final String endpoint) {
    URI endpointOverride = URI.create(endpoint);
    return AwsHttpProxySupport.fromEnvironment()
        .configure(
            SqsClient.builder()
                .credentialsProvider(credentialsProvider)
                .region(Region.of(region))
                .endpointOverride(endpointOverride),
            endpointOverride)
        .build();
  }
}
