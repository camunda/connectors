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
package io.camunda.connector.runtime;

import static io.camunda.process.test.api.CamundaAssert.assertThat;

import io.camunda.client.CamundaClient;
import io.camunda.connector.runtime.boot4.app.Boot4TestApplication;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.process.test.api.CamundaSpringProcessTest;
import io.camunda.zeebe.model.bpmn.Bpmn;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** End-to-end test. A Camunda engine in Testcontainers runs a job with an outbound connector. */
@SpringBootTest(
    classes = Boot4TestApplication.class,
    properties = "camunda.connector.polling.enabled=false")
@CamundaSpringProcessTest
@SlowTest
class SpringBoot4StarterProcessTest {

  @Autowired CamundaClient client;

  @Test
  void executesOutboundConnectorJob() {
    var model =
        Bpmn.createExecutableProcess("boot4-connector")
            .startEvent()
            .serviceTask(
                "connector",
                t ->
                    t.zeebeJobType(Boot4TestApplication.CONNECTOR_TYPE)
                        .zeebeTaskHeader("resultVariable", "result"))
            .endEvent()
            .done();
    client.newDeployResourceCommand().addProcessModel(model, "boot4.bpmn").send().join();

    var instance =
        client
            .newCreateInstanceCommand()
            .bpmnProcessId("boot4-connector")
            .latestVersion()
            .send()
            .join();

    assertThat(instance).isCompleted().hasVariable("result", Map.of("ok", true));
  }
}
