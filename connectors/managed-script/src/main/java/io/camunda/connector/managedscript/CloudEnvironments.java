/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.managedscript;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.client.CamundaClient;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.error.ConnectorRetryException;
import io.camunda.connector.api.outbound.JobContext;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import io.camunda.connector.managedscript.api.CloudProviderFactory;
import io.camunda.connector.managedscript.api.ManagedCodeProvider;
import io.camunda.connector.managedscript.api.ManagedCodeSettings;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;
import org.slf4j.LoggerFactory;

final class CloudEnvironments implements AutoCloseable {
  private static final int CAPACITY = 32;
  private final Map<String, CloudProviderFactory> factories;
  private final ManagedCodeProperties properties;
  private final boolean saas;
  private final LongSupplier nanoTime;
  private final ObjectMapper mapper = ConnectorsObjectMapperSupplier.getCopy();
  private final ScriptResources resources = new ScriptResources(256);
  private final TenantLimiter tenants;
  private final Map<String, Entry> entries = new LinkedHashMap<>(CAPACITY, 0.75f, true);
  private final LinkedHashMap<String, ExecutorReadiness.History> evicted = new LinkedHashMap<>();

  CloudEnvironments(
      Map<String, CloudProviderFactory> factories, ManagedCodeProperties properties, boolean saas) {
    this(factories, properties, saas, System::nanoTime);
  }

  CloudEnvironments(
      Map<String, CloudProviderFactory> factories,
      ManagedCodeProperties properties,
      boolean saas,
      LongSupplier nanoTime) {
    this.nanoTime = nanoTime;
    this.factories = factories;
    this.properties = properties;
    this.saas = saas;
    tenants = new TenantLimiter(properties.maxConcurrentScriptsPerTenant());
  }

  ManagedScriptJobHandler.Outcome handle(
      CamundaClient client, String physicalTenant, JobContext job, ManagedScriptRequest request) {
    var config = request.environment();
    var factory = factories.get("managedScript." + config.provider(saas));
    if (factory == null) {
      throw new ConnectorException("INVALID_JOB", "The selected cloud provider is not installed");
    }
    String region = request.region();
    // Credential rotation replaces the clients, not the deployed functions.
    String deployment =
        digest(
            physicalTenant,
            job.getTenantId(),
            region,
            config.authentication(),
            config.executionRoleArn(),
            config.projectId(),
            config.functionServiceAccount(),
            config.buildServiceAccount(),
            config.deployerServiceAccount(),
            config.memoryMb(),
            config.logRetentionDays(),
            config.reservedConcurrency(),
            config.maxInstanceCount(),
            properties.executionTimeout().toMillis());
    String key =
        digest(
            deployment,
            config.deploymentNamePrefix(),
            config.accessKeyId(),
            config.secretAccessKey(),
            config.serviceAccountKey());
    Entry entry = acquire(key, job.getRetries());
    try {
      return entry
          .handler(factory, config, region, deployment)
          .handle(client, physicalTenant, job, request.scriptInput());
    } finally {
      synchronized (this) {
        entry.users--;
      }
    }
  }

  private String digest(Object... values) {
    try {
      return HexFormat.of()
          .formatHex(MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(values)));
    } catch (IOException | NoSuchAlgorithmException e) {
      throw new IllegalStateException("Cannot identify managed script environment");
    }
  }

  private synchronized Entry acquire(String key, Integer retries) {
    Entry entry = entries.get(key);
    if (entry == null) {
      if (entries.size() >= CAPACITY) {
        var oldest =
            entries.entrySet().stream()
                .filter(e -> e.getValue().idle())
                .findFirst()
                .orElseThrow(() ->
                    ConnectorRetryException.builder()
                        .errorCode("CONCURRENCY_LIMITED")
                        .retries(retries)
                        .message("All managed script execution environments are busy")
                        .backoffDuration(properties.provisioningRetryBackoff())
                        .build());
        var removed = entries.remove(oldest.getKey());
        removed.close();
        evicted.put(oldest.getKey(), removed.history);
        if (evicted.size() > 256) {
          evicted.pollFirstEntry();
        }
      }
      entry = new Entry(evicted.remove(key));
      entries.put(key, entry);
    }
    entry.users++;
    return entry;
  }

  @Override
  public synchronized void close() {
    entries.values().forEach(Entry::close);
    entries.clear();
    evicted.clear();
  }

  private final class Entry {
    private final ExecutorReadiness.History history;
    private int users;
    private ManagedCodeProvider provider;
    private ExecutorReadiness readiness;
    private ManagedScriptJobHandler handler;

    Entry(ExecutorReadiness.History previous) {
      history = previous == null ? new ExecutorReadiness.History() : previous;
    }

    boolean idle() {
      return users == 0 && (readiness == null || !readiness.provisioning());
    }

    // Client construction can load workload identity. Do not block unrelated environments.
    synchronized ManagedScriptJobHandler handler(
        CloudProviderFactory factory, ExecutionConfiguration c, String region, String deployment) {
      if (handler == null) {
        try {
          var settings =
              new ManagedCodeSettings(
                  c.deploymentNamePrefix() + deployment.substring(0, 12) + "-",
                  properties.executionTimeout());
          provider =
              factory.create(
                  settings,
                  region,
                  new CloudProviderFactory.Configuration(
                      c.authentication(),
                      c.accessKeyId(),
                      c.secretAccessKey(),
                      c.executionRoleArn(),
                      c.projectId(),
                      c.serviceAccountKey(),
                      c.functionServiceAccount(),
                      c.buildServiceAccount(),
                      c.deployerServiceAccount(),
                      c.memoryMb(),
                      c.logRetentionDays(),
                      c.reservedConcurrency(),
                      c.maxInstanceCount()));
        } catch (IOException | RuntimeException e) {
          // Provider errors can quote the submitted credentials.
          throw new ConnectorException(
              "INVALID_JOB",
              "Cannot initialize managed script environment. Check deployment settings and credentials.");
        }
        readiness =
            new ExecutorReadiness(
                provider,
                properties.provisioningRetryBackoff(),
                properties.grantPropagationWindow(),
                nanoTime,
                history,
                properties.provisioningTimeout().multipliedBy(2));
        handler =
            new ManagedScriptJobHandler(
                provider,
                readiness,
                resources,
                mapper,
                properties.provisioningTimeout(),
                properties.executionTimeout(),
                properties.provisioningRetryBackoff(),
                tenants);
      }
      return handler;
    }

    synchronized void close() {
      if (readiness != null) {
        readiness.close();
      }
      if (provider instanceof AutoCloseable client) {
        try {
          client.close();
        } catch (Exception e) {
          LoggerFactory.getLogger(CloudEnvironments.class)
              .warn("Closing managed script provider failed: {}", e.getClass().getSimpleName());
        }
      }
    }
  }
}
