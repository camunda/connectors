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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.response.ActivatedJob;
import io.camunda.client.api.worker.JobClient;
import io.camunda.client.jobhandling.JobHandlerFactory.JobHandlerFactoryContext;
import io.camunda.client.jobhandling.JobWorkerManager;
import io.camunda.client.jobhandling.ManagedJobWorker;
import io.camunda.connector.api.outbound.OutboundConnectorFunction;
import io.camunda.connector.runtime.core.config.OutboundConnectorConfiguration;
import io.camunda.connector.runtime.core.outbound.OutboundConnectorFactory;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class RejectedJobWorkerManagerTest {

  private static final RejectedJob MANAGED_SCRIPT =
      new RejectedJob("io.camunda:managed-script:1", "Not available on this cluster");

  private final JobWorkerManager jobWorkerManager = mock(JobWorkerManager.class);
  private final OutboundConnectorFactory connectorFactory = mock(OutboundConnectorFactory.class);
  private final CamundaClient client = mock(CamundaClient.class);

  private static OutboundConnectorConfiguration servedConnector(String type) {
    return new OutboundConnectorConfiguration(
        type, new String[0], type, () -> mock(OutboundConnectorFunction.class), null, false);
  }

  @Test
  void opensOneWorkerPerRejectedJobType() {
    when(connectorFactory.getActiveConfigurations()).thenReturn(List.of(servedConnector("other")));
    var manager =
        new RejectedJobWorkerManager(
            jobWorkerManager,
            connectorFactory,
            List.of(MANAGED_SCRIPT, new RejectedJob("io.camunda:other:1", "Not here either")));

    manager.onStart(client, "engine-a");

    var workers = ArgumentCaptor.forClass(ManagedJobWorker.class);
    verify(jobWorkerManager, times(2))
        .createJobWorker(eq(client), workers.capture(), eq(manager), eq("engine-a"));
    var first = workers.getAllValues().getFirst().jobWorkerValue();
    assertThat(first.getType().value()).isEqualTo("io.camunda:managed-script:1");
    assertThat(first.getName().value()).isEqualTo("rejected-job:io.camunda:managed-script:1");
    assertThat(first.getFetchVariables())
        .singleElement()
        .satisfies(variable ->
            assertThat(variable.value()).isEqualTo(RejectedJobWorkerManager.NO_VARIABLE));
  }

  @Test
  void doesNotRejectAJobTypeThatAConnectorServes() {
    when(connectorFactory.getActiveConfigurations())
        .thenReturn(List.of(servedConnector(MANAGED_SCRIPT.jobType())));
    var manager =
        new RejectedJobWorkerManager(jobWorkerManager, connectorFactory, List.of(MANAGED_SCRIPT));

    manager.onStart(client, "engine-a");

    verify(jobWorkerManager, never()).createJobWorker(any(), any(), any(), any());
  }

  @Test
  void opensNoWorkerWithoutRejectedJobs() {
    var manager = new RejectedJobWorkerManager(jobWorkerManager, connectorFactory, List.of());

    manager.onStart(client, "engine-a");

    verify(jobWorkerManager, never()).createJobWorker(any(), any(), any(), any());
  }

  @Test
  void closesTheWorkersOfTheStoppedClient() {
    var manager =
        new RejectedJobWorkerManager(jobWorkerManager, connectorFactory, List.of(MANAGED_SCRIPT));

    manager.onStop(client, "engine-a");

    verify(jobWorkerManager).closeJobWorkers(manager, client);
  }

  @Test
  void workerFailsTheJobWithNoRetriesAndTheReason() throws Exception {
    when(connectorFactory.getActiveConfigurations()).thenReturn(List.of());
    var manager =
        new RejectedJobWorkerManager(jobWorkerManager, connectorFactory, List.of(MANAGED_SCRIPT));
    manager.onStart(client, "engine-a");
    var workers = ArgumentCaptor.forClass(ManagedJobWorker.class);
    verify(jobWorkerManager).createJobWorker(any(), workers.capture(), any(), any());
    var worker = workers.getValue();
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

    assertThatThrownBy(
            () -> new RejectedJobWorkerManager(jobWorkerManager, connectorFactory, duplicate))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("io.camunda:managed-script:1");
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

  @Test
  void rejectsAnEntryWithoutJobTypeOrReason() {
    assertThatThrownBy(() -> new RejectedJob(" ", "reason"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RejectedJob("type", null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("type");
  }
}
