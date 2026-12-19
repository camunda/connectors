/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.managedscript.aws;

import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import io.camunda.connector.managedscript.api.CloudProviderFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;

@AutoConfiguration(beforeName = "io.camunda.connector.managedscript.ManagedCodeAutoConfiguration")
@ConditionalOnBooleanProperty("camunda.connector.managed-code.enabled")
public class AwsManagedCodeAutoConfiguration {

  @Bean("managedScript.aws")
  CloudProviderFactory awsLambdaProviderFactory() {
    return (shared, region, config) -> {
      final var aws =
          new AwsManagedCodeProperties(
              region,
              config.executionRoleArn(),
              config.memoryMb(),
              config.logRetentionDays(),
              config.reservedConcurrency());
      final var functionTimeoutSeconds =
          AwsLambdaManagedCodeProvider.functionTimeoutSeconds(shared.executionTimeout());
      final var credentials =
          switch (config.authentication()) {
            case "awsDefault" -> AwsClients.credentials();
            case "awsKeys" ->
                StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(config.accessKeyId(), config.secretAccessKey()));
            default -> throw new IllegalArgumentException("Unsupported AWS authentication");
          };
      return new AwsLambdaManagedCodeProvider(
          AwsClients.lambda(aws.region(), credentials),
          AwsClients.invoker(aws.region(), functionTimeoutSeconds, credentials),
          credentials,
          AwsClients.logs(aws.region(), credentials),
          ConnectorsObjectMapperSupplier.getCopy(),
          shared.deploymentNamePrefix(),
          aws,
          shared.executionTimeout());
    };
  }
}
