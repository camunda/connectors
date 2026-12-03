/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.awslambda;

import io.camunda.connector.aws.AwsHttpProxySupport;
import java.net.URI;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.lambda.LambdaClient;

public class AwsLambdaSupplier {

  public LambdaClient awsLambdaService(
      final AwsCredentialsProvider credentialsProvider, final String region) {
    return AwsHttpProxySupport.fromEnvironment()
        .configure(
            LambdaClient.builder()
                .credentialsProvider(credentialsProvider)
                .region(Region.of(region)),
            null)
        .build();
  }

  public LambdaClient awsLambdaService(
      final AwsCredentialsProvider credentialsProvider,
      final String region,
      final String endpoint) {
    URI endpointOverride = URI.create(endpoint);
    return AwsHttpProxySupport.fromEnvironment()
        .configure(
            LambdaClient.builder()
                .credentialsProvider(credentialsProvider)
                .region(Region.of(region))
                .endpointOverride(endpointOverride),
            endpointOverride)
        .build();
  }
}
