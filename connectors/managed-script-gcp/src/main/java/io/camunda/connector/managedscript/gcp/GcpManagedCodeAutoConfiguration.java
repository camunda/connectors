/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.managedscript.gcp;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.IdTokenProvider;
import com.google.auth.oauth2.ServiceAccountCredentials;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import io.camunda.connector.managedscript.api.CloudProviderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(beforeName = "io.camunda.connector.managedscript.ManagedCodeAutoConfiguration")
@ConditionalOnBooleanProperty("camunda.connector.managed-code.enabled")
public class GcpManagedCodeAutoConfiguration {

  @Bean("managedScript.gcp")
  CloudProviderFactory gcpCloudRunProviderFactory(
      ObjectProvider<GcpClients.ApplicationDefault> applicationDefault) {
    return (shared, region, config) -> {
      final var gcp =
          new GcpManagedCodeProperties(
              config.projectId(),
              region,
              config.functionServiceAccount(),
              config.buildServiceAccount(),
              config.deployerServiceAccount(),
              config.memoryMb(),
              config.maxInstanceCount());
      GcpCloudRunManagedCodeProvider.functionTimeoutSeconds(shared.executionTimeout());
      final var credentials =
          switch (config.authentication()) {
            case "gcpDefault" ->
                GcpClients.deployer(
                    applicationDefault
                        .getIfAvailable(() -> GoogleCredentials::getApplicationDefault)
                        .load(),
                    gcp.deployerServiceAccount());
            case "gcpKey" -> {
              final var key =
                  ServiceAccountCredentials.fromStream(
                      new ByteArrayInputStream(
                          config.serviceAccountKey().getBytes(StandardCharsets.UTF_8)));
              if (!"https://oauth2.googleapis.com/token".equals(key.getTokenServerUri().toString())
                  || !"googleapis.com".equals(key.getUniverseDomain())) {
                throw new IllegalArgumentException("Use a standard Google service account key");
              }
              yield GcpClients.deployer(key, null);
            }
            default -> throw new IllegalArgumentException("Unsupported GCP authentication");
          };
      return new GcpCloudRunManagedCodeProvider(
          GcpClients.functions(credentials),
          GcpClients.http(),
          (IdTokenProvider) credentials,
          ConnectorsObjectMapperSupplier.getCopy(),
          shared.deploymentNamePrefix(),
          gcp,
          shared.executionTimeout());
    };
  }
}
