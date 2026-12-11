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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.response.ActivatedJob;
import io.camunda.client.api.worker.JobClient;
import io.camunda.client.jobhandling.JobHandlerFactory.JobHandlerFactoryContext;
import io.camunda.client.jobhandling.JobWorkerManager;
import io.camunda.client.jobhandling.ManagedJobWorker;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.outbound.OutboundConnectorFunction;
import io.camunda.connector.runtime.core.config.OutboundConnectorConfiguration;
import io.camunda.connector.runtime.core.outbound.OutboundConnectorFactory;
import io.camunda.connector.runtime.core.secret.SecretFilterFactory;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

class OutboundConnectorManagerRejectedJobsTest {

  private static final String TENANT = "tenant-a";
  private static final RejectedJob MANAGED_SCRIPT =
      new RejectedJob("io.camunda:managed-script:1", "Not available on this cluster");

  private final JobWorkerManager jobWorkerManager = mock(JobWorkerManager.class);
  private final OutboundConnectorFactory connectorFactory = mock(OutboundConnectorFactory.class);
  private final CamundaClient client = clientOfTenant();

  private static CamundaClient clientOfTenant() {
    var client = mock(CamundaClient.class, RETURNS_DEEP_STUBS);
    when(client.getConfiguration().getPhysicalTenantId()).thenReturn(TENANT);
    return client;
  }

  private static OutboundConnectorConfiguration connector(String type) {
    return new OutboundConnectorConfiguration(
        type, new String[0], type, () -> mock(OutboundConnectorFunction.class), null, false);
  }

  private OutboundConnectorManager managerRejecting(List<RejectedJob> rejectedJobs) {
    return OutboundConnectorManagerTest.managerWith(
        jobWorkerManager,
        connectorFactory,
        Map.of(TENANT, mock(DocumentFactory.class)),
        Map.of(TENANT, mock(SecretFilterFactory.class)),
        rejectedJobs);
  }

  private List<ManagedJobWorker> openedWorkers(int count) {
    var workers = ArgumentCaptor.forClass(ManagedJobWorker.class);
    verify(jobWorkerManager, times(count))
        .createJobWorker(eq(client), workers.capture(), any(), eq("engine-a"));
    return workers.getAllValues();
  }

  private static List<String> types(List<ManagedJobWorker> workers) {
    return workers.stream().map(worker -> worker.jobWorkerValue().getType().value()).toList();
  }

  @Test
  void opensARejectingWorkerPerRejectedJobType() {
    when(connectorFactory.getActiveConfigurations()).thenReturn(List.of(connector("other")));
    var manager =
        managerRejecting(
            List.of(MANAGED_SCRIPT, new RejectedJob("io.camunda:http-json:1", "Not here")));

    manager.onStart(client, "engine-a");

    var workers = openedWorkers(3);
    assertThat(types(workers))
        .containsExactly("other", "io.camunda:managed-script:1", "io.camunda:http-json:1");
    var rejecting = workers.get(1).jobWorkerValue();
    assertThat(rejecting.getName().value()).isEqualTo("rejected-job:io.camunda:managed-script:1");
    assertThat(rejecting.getFetchVariables())
        .singleElement()
        .satisfies(variable ->
            assertThat(variable.value()).isEqualTo(OutboundConnectorManager.NO_VARIABLE));
  }

  @Test
  void aRejectionWinsOverTheConnectorServingTheJobType() {
    when(connectorFactory.getActiveConfigurations())
        .thenReturn(List.of(connector(MANAGED_SCRIPT.jobType()), connector("other")));
    var manager = managerRejecting(List.of(MANAGED_SCRIPT));

    manager.onStart(client, "engine-a");

    var workers = openedWorkers(2);
    assertThat(types(workers)).containsExactly("other", MANAGED_SCRIPT.jobType());
    assertThat(workers.get(1).jobWorkerValue().getName().value()).startsWith("rejected-job:");
  }

  @Test
  void rejectingWorkerFailsTheJobWithNoRetriesAndTheReason() throws Exception {
    when(connectorFactory.getActiveConfigurations()).thenReturn(List.of());
    managerRejecting(List.of(MANAGED_SCRIPT)).onStart(client, "engine-a");
    var worker = openedWorkers(1).getFirst();
    var handler =
        worker
            .jobHandlerFactory()
            .getJobHandler(new JobHandlerFactoryContext(worker.jobWorkerValue(), client));
    var jobClient = mock(JobClient.class, RETURNS_DEEP_STUBS);
    var job = mock(ActivatedJob.class);

    handler.handle(jobClient, job);

    verify(jobClient.newFailCommand(job).retries(0)).errorMessage(MANAGED_SCRIPT.reason());
  }

  @Test
  void rejectsAJobTypeListedTwice() {
    var duplicate = List.of(MANAGED_SCRIPT, new RejectedJob(MANAGED_SCRIPT.jobType(), "Again"));

    assertThatThrownBy(() -> managerRejecting(duplicate))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("io.camunda:managed-script:1");
  }

  @Test
  void rejectsAnEntryWithoutJobTypeOrReason() {
    assertThatThrownBy(() -> new RejectedJob(" ", "reason"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RejectedJob("type", null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("type");
  }

  @Test
  void bindsEntriesFromProperties() {
    var source =
        new MapConfigurationPropertySource(
            Map.of(
                "camunda.connector.rejected-jobs[0].job-type", "io.camunda:managed-script:1",
                "camunda.connector.rejected-jobs[0].reason", "Not available on this cluster"));

    var rejectedJobs =
        new Binder(source).bind(RejectedJob.PROPERTY, Bindable.listOf(RejectedJob.class)).get();

    assertThat(rejectedJobs).containsExactly(MANAGED_SCRIPT);
  }

  @Test
  void failsToBindAnEntryWithoutReason() {
    var binder =
        new Binder(
            new MapConfigurationPropertySource(
                Map.of(
                    "camunda.connector.rejected-jobs[0].job-type", "io.camunda:managed-script:1")));

    assertThatThrownBy(() -> binder.bind(RejectedJob.PROPERTY, Bindable.listOf(RejectedJob.class)))
        .hasRootCauseInstanceOf(IllegalArgumentException.class);
  }

  private static List<RejectedJob> bindWithEnvironment(Map<String, Object> environmentVariables) {
    var environment = new StandardEnvironment();
    var sources = environment.getPropertySources();
    sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
    sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
    sources.addFirst(
        new SystemEnvironmentPropertySource(
            StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, environmentVariables));
    sources.addLast(
        new MapPropertySource(
            "application.properties",
            Map.of(
                "camunda.connector.rejected-jobs[0].job-type", MANAGED_SCRIPT.jobType(),
                "camunda.connector.rejected-jobs[0].reason", MANAGED_SCRIPT.reason())));
    ConfigurationPropertySources.attach(environment);
    return Binder.get(environment)
        .bind(RejectedJob.PROPERTY, Bindable.listOf(RejectedJob.class))
        .orElse(List.of());
  }

  @Test
  void anEmptyEnvironmentVariableClearsTheRejectedJobs() {
    assertThat(bindWithEnvironment(Map.of("CAMUNDA_CONNECTOR_REJECTEDJOBS", ""))).isEmpty();
  }

  @Test
  void environmentVariablesReplaceTheWholeList() {
    var rejectedJobs =
        bindWithEnvironment(
            Map.of(
                "CAMUNDA_CONNECTOR_REJECTEDJOBS_0_JOBTYPE", "io.camunda:http-json:1",
                "CAMUNDA_CONNECTOR_REJECTEDJOBS_0_REASON", "Not here"));

    assertThat(rejectedJobs).containsExactly(new RejectedJob("io.camunda:http-json:1", "Not here"));
  }

  @Test
  void withoutEnvironmentVariablesTheApplicationPropertiesApply() {
    assertThat(bindWithEnvironment(Map.of())).containsExactly(MANAGED_SCRIPT);
  }
}
