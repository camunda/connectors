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

import io.camunda.client.CamundaClient;
import io.camunda.client.annotation.value.JobWorkerValue;
import io.camunda.client.annotation.value.SourceAware.FromAnnotation;
import io.camunda.client.jobhandling.JobWorkerManager;
import io.camunda.client.jobhandling.ManagedJobWorker;
import io.camunda.client.lifecycle.CamundaClientLifecycleAware;
import io.camunda.connector.runtime.core.config.OutboundConnectorConfiguration;
import io.camunda.connector.runtime.core.outbound.OutboundConnectorFactory;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Opens one worker per {@link RejectedJob} on each client. The worker fails every job of its type
 * with an incident that carries the configured reason, so that a process using a connector this
 * runtime does not offer stops with a clear message instead of waiting forever.
 *
 * <p>A job type that a connector of this runtime serves is not rejected: the connector wins, and a
 * warning names the entry to remove.
 */
public class RejectedJobWorkerManager implements CamundaClientLifecycleAware {

  static final String WORKER_NAME_PREFIX = "rejected-job:";

  /**
   * A variable no process sets: a worker with no variables to fetch would fetch all of them, and
   * the rejected job needs none.
   */
  static final String NO_VARIABLE = "camundaConnectorsRejectedJobNoVariable";

  private static final Logger LOG = LoggerFactory.getLogger(RejectedJobWorkerManager.class);

  private final JobWorkerManager jobWorkerManager;
  private final OutboundConnectorFactory connectorFactory;
  private final List<RejectedJob> rejectedJobs;

  public RejectedJobWorkerManager(
      JobWorkerManager jobWorkerManager,
      OutboundConnectorFactory connectorFactory,
      List<RejectedJob> rejectedJobs) {
    ensureUniqueJobTypes(rejectedJobs);
    this.jobWorkerManager = jobWorkerManager;
    this.connectorFactory = connectorFactory;
    this.rejectedJobs = List.copyOf(rejectedJobs);
  }

  @Override
  public void onStart(CamundaClient client) {
    onStart(client, "default");
  }

  @Override
  public void onStop(CamundaClient client) {
    onStop(client, "default");
  }

  @Override
  public void onStart(CamundaClient client, String clientName) {
    Set<String> servedTypes =
        connectorFactory.getActiveConfigurations().stream()
            .map(OutboundConnectorConfiguration::type)
            .collect(Collectors.toSet());
    for (RejectedJob rejectedJob : rejectedJobs) {
      if (servedTypes.contains(rejectedJob.jobType())) {
        LOG.warn(
            "A connector of this runtime serves the job type '{}', so its jobs are not rejected."
                + " Remove the entry from '{}'.",
            rejectedJob.jobType(),
            RejectedJob.PROPERTY);
        continue;
      }
      jobWorkerManager.createJobWorker(
          client,
          new ManagedJobWorker(
              workerValue(rejectedJob), ctx -> new RejectedJobHandler(rejectedJob.reason())),
          this,
          clientName);
      LOG.info(
          "Rejecting jobs of type '{}' on client '{}': {}",
          rejectedJob.jobType(),
          clientName,
          rejectedJob.reason());
    }
  }

  @Override
  public void onStop(CamundaClient client, String clientName) {
    jobWorkerManager.closeJobWorkers(this, client);
  }

  private static JobWorkerValue workerValue(RejectedJob rejectedJob) {
    var value = new JobWorkerValue();
    value.setName(new FromAnnotation<>(WORKER_NAME_PREFIX + rejectedJob.jobType()));
    value.setType(new FromAnnotation<>(rejectedJob.jobType()));
    value.setFetchVariables(List.of(new FromAnnotation<>(NO_VARIABLE)));
    return value;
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
}
