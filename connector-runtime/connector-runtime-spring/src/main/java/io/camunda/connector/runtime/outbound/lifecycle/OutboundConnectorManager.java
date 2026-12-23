/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. Camunda licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.camunda.connector.runtime.outbound.lifecycle;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.client.CamundaClient;
import io.camunda.client.annotation.value.JobWorkerValue;
import io.camunda.client.annotation.value.SourceAware;
import io.camunda.client.annotation.value.SourceAware.FromAnnotation;
import io.camunda.client.jobhandling.JobCallbackCommandWrapperFactory;
import io.camunda.client.jobhandling.JobHandlerFactory;
import io.camunda.client.jobhandling.JobWorkerManager;
import io.camunda.client.jobhandling.ManagedJobWorker;
import io.camunda.client.lifecycle.CamundaClientLifecycleAware;
import io.camunda.client.metrics.MetricsRecorder;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.outbound.OutboundConnectorFunction;
import io.camunda.connector.api.validation.ValidationProvider;
import io.camunda.connector.runtime.core.config.OutboundConnectorConfiguration;
import io.camunda.connector.runtime.core.intrinsic.IntrinsicFunctionAllowListFactory;
import io.camunda.connector.runtime.core.outbound.OutboundConnectorFactory;
import io.camunda.connector.runtime.core.secret.SecretFilterFactory;
import io.camunda.connector.runtime.core.secret.SecretProviderAggregator;
import io.camunda.connector.runtime.metrics.ConnectorOutboundMetrics;
import io.camunda.connector.runtime.outbound.job.SpringConnectorJobHandler;
import io.camunda.connector.runtime.tenant.PhysicalTenantClients;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Opens the outbound job workers of each client: one per active connector, and one per {@link
 * RejectedJob}. A rejected job type wins over a connector serving it: the connector gets no worker,
 * and every job of that type fails with an incident carrying the configured reason.
 */
public class OutboundConnectorManager implements CamundaClientLifecycleAware {

  static final String REJECTED_WORKER_NAME_PREFIX = "rejected-job:";

  /**
   * A variable no process sets: a worker with no variables to fetch would fetch all of them, and a
   * rejected job needs none.
   */
  static final String NO_VARIABLE = "camundaConnectorsRejectedJobNoVariable";

  private static final Logger LOG = LoggerFactory.getLogger(OutboundConnectorManager.class);
  private final JobWorkerManager jobWorkerManager;
  private final OutboundConnectorFactory connectorFactory;
  private final JobCallbackCommandWrapperFactory jobCallbackCommandWrapperFactory;
  private final SecretProviderAggregator secretProviderAggregator;
  private final ValidationProvider validationProvider;
  private final Map<String, DocumentFactory> documentFactoriesByPhysicalTenantId;
  private final Map<String, ObjectMapper> objectMappersByPhysicalTenantId;
  private final MetricsRecorder metricsRecorder;
  private final Map<String, SecretFilterFactory> secretFilterFactoriesByPhysicalTenantId;
  private final Map<String, IntrinsicFunctionAllowListFactory>
      intrinsicFunctionAllowListFactoriesByPhysicalTenantId;
  private final MeterRegistry meterRegistry;
  private final List<RejectedJob> rejectedJobs;

  /**
   * One {@link OutboundConnectorFunction} instance per (physical tenant, connector type) pair —
   * connectors are re-created per physical tenant for isolation, rather than sharing the single
   * globally-cached instance {@link OutboundConnectorFactory#getInstance(String)} would return.
   * Entries persist for the process lifetime and are reused across an {@code onStop}+{@code
   * onStart} cycle for the same tenant (e.g. a client reconnect) — connectors have no
   * close/lifecycle contract to invoke on teardown.
   */
  private final Map<InstanceCacheKey, OutboundConnectorFunction>
      connectorInstancesByPhysicalTenant = new ConcurrentHashMap<>();

  private record InstanceCacheKey(String physicalTenantId, String connectorType) {}

  public OutboundConnectorManager(
      JobWorkerManager jobWorkerManager,
      OutboundConnectorFactory connectorFactory,
      JobCallbackCommandWrapperFactory jobCallbackCommandWrapperFactory,
      SecretProviderAggregator secretProviderAggregator,
      ValidationProvider validationProvider,
      Map<String, DocumentFactory> documentFactoriesByPhysicalTenantId,
      Map<String, ObjectMapper> objectMappersByPhysicalTenantId,
      MetricsRecorder metricsRecorder,
      Map<String, SecretFilterFactory> secretFilterFactoriesByPhysicalTenantId,
      Map<String, IntrinsicFunctionAllowListFactory>
          intrinsicFunctionAllowListFactoriesByPhysicalTenantId,
      MeterRegistry meterRegistry,
      List<RejectedJob> rejectedJobs) {
    ensureUniqueJobTypes(rejectedJobs);
    this.rejectedJobs = List.copyOf(rejectedJobs);
    this.jobWorkerManager = jobWorkerManager;
    this.connectorFactory = connectorFactory;
    this.jobCallbackCommandWrapperFactory = jobCallbackCommandWrapperFactory;
    this.secretProviderAggregator = secretProviderAggregator;
    this.validationProvider = validationProvider;
    this.documentFactoriesByPhysicalTenantId = documentFactoriesByPhysicalTenantId;
    this.objectMappersByPhysicalTenantId = objectMappersByPhysicalTenantId;
    this.metricsRecorder = metricsRecorder;
    this.secretFilterFactoriesByPhysicalTenantId = secretFilterFactoriesByPhysicalTenantId;
    this.intrinsicFunctionAllowListFactoriesByPhysicalTenantId =
        intrinsicFunctionAllowListFactoriesByPhysicalTenantId;
    this.meterRegistry = meterRegistry;
  }

  /**
   * Required by {@link CamundaClientLifecycleAware}; in practice unreachable in a Spring context,
   * since {@code CamundaClientEventListener} always invokes the 2-arg {@link
   * #onStart(CamundaClient, String)} overload instead. Kept as a thin single-client-compatible
   * delegation for interface compliance and direct/manual invocation (e.g. tests).
   */
  @Override
  public void onStart(final CamundaClient client) {
    onStart(client, "default");
  }

  /** See {@link #onStart(CamundaClient)}. */
  @Override
  public void onStop(CamundaClient client) {
    onStop(client, "default");
  }

  @Override
  public void onStart(final CamundaClient client, final String clientName) {
    var physicalTenantId = resolvePhysicalTenantId(client, clientName);
    var documentFactory = documentFactoriesByPhysicalTenantId.get(physicalTenantId);
    var secretFilterFactory = secretFilterFactoriesByPhysicalTenantId.get(physicalTenantId);
    var intrinsicFunctionAllowListFactory =
        intrinsicFunctionAllowListFactoriesByPhysicalTenantId.get(physicalTenantId);
    var objectMapper = objectMappersByPhysicalTenantId.get(physicalTenantId);
    if (documentFactory == null
        || secretFilterFactory == null
        || intrinsicFunctionAllowListFactory == null
        || objectMapper == null) {
      throw new IllegalStateException(
          "No DocumentFactory/SecretFilterFactory/IntrinsicFunctionAllowListFactory/ObjectMapper"
              + " configured for physical tenant '"
              + physicalTenantId
              + "'");
    }
    // Currently, existing Spring beans have a higher priority
    // One result is that you will not disable Spring Bean Connectors by providing environment
    // variables for a specific connector
    Set<OutboundConnectorConfiguration> outboundConnectors =
        new TreeSet<>(new OutboundConnectorConfigurationComparator());
    outboundConnectors.addAll(connectorFactory.getActiveConfigurations());
    var rejectedJobTypes =
        rejectedJobs.stream().map(RejectedJob::jobType).collect(Collectors.toSet());
    outboundConnectors.stream()
        .filter(connector -> {
          if (rejectedJobTypes.contains(connector.type())) {
            LOG.info(
                "Connector {} serves the rejected job type '{}', so it gets no worker",
                connector.name(),
                connector.type());
            return false;
          }
          return true;
        })
        .forEach(connector ->
            openWorkerForOutboundConnector(
                client,
                clientName,
                physicalTenantId,
                documentFactory,
                secretFilterFactory,
                intrinsicFunctionAllowListFactory,
                objectMapper,
                connector));
    rejectedJobs.forEach(rejectedJob -> openRejectingWorker(client, clientName, rejectedJob));
  }

  private void openRejectingWorker(
      CamundaClient client, String clientName, RejectedJob rejectedJob) {
    var value = new JobWorkerValue();
    value.setName(new FromAnnotation<>(REJECTED_WORKER_NAME_PREFIX + rejectedJob.jobType()));
    value.setType(new FromAnnotation<>(rejectedJob.jobType()));
    value.setFetchVariables(List.of(new FromAnnotation<>(NO_VARIABLE)));
    jobWorkerManager.createJobWorker(
        client,
        new ManagedJobWorker(value, ctx -> new RejectedJobHandler(rejectedJob.reason())),
        this,
        clientName);
    LOG.info(
        "Rejecting jobs of type '{}' on client '{}': {}",
        rejectedJob.jobType(),
        clientName,
        rejectedJob.reason());
  }

  private static void ensureUniqueJobTypes(List<RejectedJob> rejectedJobs) {
    var seen = new HashSet<String>();
    for (RejectedJob rejectedJob : rejectedJobs) {
      if (!seen.add(rejectedJob.jobType())) {
        throw new IllegalArgumentException(
            "The job type '%s' is listed more than once in '%s'"
                .formatted(rejectedJob.jobType(), RejectedJob.PROPERTY));
      }
    }
  }

  @Override
  public void onStop(final CamundaClient client, final String clientName) {
    // client-scoped: tearing down one physical tenant's client must not close every other
    // physical tenant's job workers registered by this manager
    jobWorkerManager.closeJobWorkers(this, client);
  }

  /**
   * Resolves the physical tenant ID for a job-worker-opening client: the explicitly configured
   * {@code physical-tenant-id} if present, otherwise the Spring client bean name ({@code
   * clientName}) itself. Falls back to {@code clientName} if the configuration cannot be read at
   * all — some test doubles defer real initialization until a test container is ready and throw if
   * queried too early. Unlike the inbound side, no {@code CamundaClientRegistry} lookup is needed
   * here: {@code onStart(client, clientName)} is already handed the real client instance directly.
   */
  private static String resolvePhysicalTenantId(CamundaClient client, String clientName) {
    try {
      var physicalTenantId = PhysicalTenantClients.configuredPhysicalTenantId(client);
      return physicalTenantId != null ? physicalTenantId : clientName;
    } catch (RuntimeException e) {
      return clientName;
    }
  }

  private void openWorkerForOutboundConnector(
      CamundaClient client,
      String clientName,
      String physicalTenantId,
      DocumentFactory documentFactory,
      SecretFilterFactory secretFilterFactory,
      IntrinsicFunctionAllowListFactory intrinsicFunctionAllowListFactory,
      ObjectMapper objectMapper,
      OutboundConnectorConfiguration connector) {
    JobWorkerValue jobWorkerValue = new JobWorkerValue();
    jobWorkerValue.setName(new FromAnnotation<>(connector.name()));
    jobWorkerValue.setType(new FromAnnotation<>(connector.type()));
    jobWorkerValue.setFetchVariables(
        Arrays.stream(connector.inputVariables())
            .map(FromAnnotation::new)
            .map(fa -> (SourceAware<String>) fa)
            .toList());

    if (connector.timeout() != null) {
      jobWorkerValue.setTimeout(new FromAnnotation<>(Duration.ofMillis(connector.timeout())));
    }

    if (connector.withLease()) {
      jobWorkerValue.setWithLease(new FromAnnotation<>(true));
    }

    OutboundConnectorFunction connectorFunction =
        connectorInstancesByPhysicalTenant.computeIfAbsent(
            new InstanceCacheKey(physicalTenantId, connector.type()),
            key -> connector.instanceSupplier().get());
    LOG.trace(
        "Opening worker for connector {} on physical tenant '{}'",
        connector.name(),
        physicalTenantId);

    JobHandlerFactory jobHandlerFactory =
        ctx ->
            new SpringConnectorJobHandler(
                new ConnectorOutboundMetrics(metricsRecorder, meterRegistry, physicalTenantId),
                jobCallbackCommandWrapperFactory,
                secretProviderAggregator,
                validationProvider,
                documentFactory,
                objectMapper,
                connectorFunction,
                secretFilterFactory,
                intrinsicFunctionAllowListFactory,
                client);
    jobWorkerManager.createJobWorker(
        client, new ManagedJobWorker(jobWorkerValue, jobHandlerFactory), this, clientName);
  }
}
