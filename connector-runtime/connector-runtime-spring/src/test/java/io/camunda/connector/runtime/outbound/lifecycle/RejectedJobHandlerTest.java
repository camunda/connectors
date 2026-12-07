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

import io.camunda.client.CamundaClient;
import io.camunda.connector.runtime.inbound.EmptyConfiguration;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.process.test.api.CamundaSpringProcessTest;
import io.camunda.zeebe.model.bpmn.Bpmn;
import java.time.Duration;
import java.util.Map;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SlowTest
@SpringBootTest(classes = EmptyConfiguration.class)
@CamundaSpringProcessTest
class RejectedJobHandlerTest {

  private static final String JOB_TYPE = "io.camunda:managed-script:1";
  private static final String REASON = "Managed scripts are not available on this cluster";

  @Autowired private CamundaClient camundaClient;

  @Test
  void rejectedJobRaisesAnIncidentWithTheReason() {
    camundaClient
        .newDeployResourceCommand()
        .addProcessModel(
            Bpmn.createExecutableProcess("rejected")
                .startEvent()
                .serviceTask("script", task -> task.zeebeJobType(JOB_TYPE).zeebeJobRetries("3"))
                .endEvent()
                .done(),
            "rejected.bpmn")
        .send()
        .join();
    try (var worker =
        camundaClient
            .newWorker()
            .jobType(JOB_TYPE)
            .handler(new RejectedJobHandler(REASON))
            .fetchVariables(OutboundConnectorManager.NO_VARIABLE)
            .open()) {
      var processInstanceKey =
          camundaClient
              .newCreateInstanceCommand()
              .bpmnProcessId("rejected")
              .latestVersion()
              .variables(Map.of("payload", "x"))
              .send()
              .join()
              .getProcessInstanceKey();

      Awaitility.await()
          .atMost(Duration.ofSeconds(30))
          .untilAsserted(() -> {
            var incidents =
                camundaClient
                    .newIncidentSearchRequest()
                    .filter(filter -> filter.processInstanceKey(processInstanceKey))
                    .send()
                    .join()
                    .items();
            assertThat(incidents)
                .singleElement()
                .satisfies(incident -> assertThat(incident.getErrorMessage()).isEqualTo(REASON));
          });
    }
  }
}
