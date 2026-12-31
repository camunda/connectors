/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.managedscript;

import io.camunda.client.annotation.customizer.JobWorkerValueCustomizer;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import io.camunda.connector.managedscript.api.CloudProviderFactory;
import io.camunda.connector.managedscript.api.ManagedCodeProvider;
import io.camunda.connector.managedscript.local.LocalManagedCodeConfiguration;
import io.camunda.connector.runtime.tenant.PhysicalTenantClientSelector;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.boot.actuate.autoconfigure.endpoint.condition.ConditionalOnAvailableEndpoint;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Scope;

@AutoConfiguration
@ConditionalOnProperty(
    prefix = "camunda.connector.managed-code",
    name = "enabled",
    havingValue = "true")
@EnableConfigurationProperties(ManagedCodeProperties.class)
@Import(LocalManagedCodeConfiguration.class)
public class ManagedCodeAutoConfiguration {

  private static final int RESOURCE_CACHE_SIZE = 256;

  /** Closed with the context, which stops its threads. */
  @Bean
  @ConditionalOnProperty("camunda.connector.managed-code.provider")
  ExecutorReadiness managedCodeExecutorReadiness(
      ObjectProvider<ManagedCodeProvider> providers, ManagedCodeProperties properties) {
    return new ExecutorReadiness(
        requireProvider(providers, properties),
        properties.provisioningRetryBackoff(),
        properties.grantPropagationWindow());
  }

  /** Once the runtime is ready, so that a slow provider does not hold back its startup. */
  @Bean
  @ConditionalOnProperty("camunda.connector.managed-code.provider")
  ApplicationListener<ApplicationReadyEvent> managedCodeExecutorsOnReady(
      ExecutorReadiness readiness) {
    return event -> readiness.startAll();
  }

  @Bean
  @ConditionalOnProperty("camunda.connector.managed-code.provider")
  ManagedScriptJobHandler managedScriptJobHandler(
      ObjectProvider<ManagedCodeProvider> providers,
      ExecutorReadiness readiness,
      ManagedCodeProperties properties) {
    return new ManagedScriptJobHandler(
        requireProvider(providers, properties),
        readiness,
        new ScriptResources(RESOURCE_CACHE_SIZE),
        ConnectorsObjectMapperSupplier.getCopy(),
        properties.provisioningTimeout(),
        properties.executionTimeout(),
        properties.provisioningRetryBackoff(),
        new TenantLimiter(properties.maxConcurrentScriptsPerTenant()));
  }

  @Bean
  CloudEnvironments managedScriptEnvironments(
      Optional<Map<String, CloudProviderFactory>> factories,
      ManagedCodeProperties properties,
      @Value("${camunda.connector.runtime.saas:false}") boolean saas) {
    return new CloudEnvironments(
        factories.orElseGet(Map::of),
        properties,
        saas || System.getenv().containsKey("CAMUNDA_CONNECTOR_RUNTIME_SAAS"));
  }

  /**
   * Bounds the managed-script jobs each worker holds, when {@code max-jobs-active} is set. Applied
   * like a value of the connector's annotation: it wins over {@code
   * camunda.client.worker.defaults}, and an override of the job type in {@code
   * camunda.client.worker.override} still wins over it.
   */
  @Bean
  JobWorkerValueCustomizer managedScriptJobWorkerCustomizer(ManagedCodeProperties properties) {
    return new ManagedScriptJobWorkerCustomizer(properties.maxJobsActive());
  }

  /**
   * Served by the connector runtime like any outbound connector. Prototype-scoped so that the
   * runtime builds its instance per physical tenant through this method; every instance shares the
   * handler, and with it the executors.
   */
  @Bean
  @Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
  public ManagedScriptFunction managedScriptFunction(
      ObjectProvider<ManagedScriptJobHandler> handler,
      PhysicalTenantClientSelector clients,
      CloudEnvironments environments) {
    return new ManagedScriptFunction(handler.getIfAvailable(), clients, environments);
  }

  /**
   * Only a fixed provider can report every executor. A cache miss must not be interpreted as
   * permission to delete a customer's functions.
   */
  @Bean
  @ConditionalOnAvailableEndpoint
  @ConditionalOnProperty("camunda.connector.managed-code.provider")
  ManagedCodeEndpoint managedCodeEndpoint(
      ObjectProvider<ManagedCodeProvider> providers, ManagedCodeProperties properties) {
    return new ManagedCodeEndpoint(
        requireProvider(providers, properties), properties.deploymentNamePrefix());
  }

  /**
   * Selects the provider bean named by {@code camunda.connector.managed-code.provider}. Provider
   * beans come from separate modules, or from a jar added to the classpath.
   */
  private static ManagedCodeProvider requireProvider(
      ObjectProvider<ManagedCodeProvider> providers, ManagedCodeProperties properties) {
    if (properties.provider().isBlank()) {
      throw new IllegalStateException(
          "camunda.connector.managed-code.provider must be set when managed code is enabled");
    }
    final var matching =
        providers
            .orderedStream()
            // Ignoring case, as the condition on the property of a provider's configuration does.
            .filter(provider -> properties.provider().equalsIgnoreCase(provider.name()))
            .toList();
    if (matching.isEmpty()) {
      throw new IllegalStateException(
          "No managed-code provider '%s' is available: add the module of the provider to the"
                  .formatted(properties.provider())
              + " runtime's classpath");
    }
    if (matching.size() > 1) {
      throw new IllegalStateException(
          "%d managed-code provider beans are named '%s'"
              .formatted(matching.size(), properties.provider()));
    }
    return matching.getFirst();
  }
}
