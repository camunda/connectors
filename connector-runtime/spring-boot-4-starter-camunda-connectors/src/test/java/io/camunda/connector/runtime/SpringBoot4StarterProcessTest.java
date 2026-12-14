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
import io.camunda.connector.api.annotation.OutboundConnector;
import io.camunda.connector.api.outbound.OutboundConnectorContext;
import io.camunda.connector.api.outbound.OutboundConnectorFunction;
import io.camunda.process.test.api.CamundaSpringProcessTest;
import io.camunda.zeebe.model.bpmn.Bpmn;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;

/** End-to-end test. A Camunda engine in Testcontainers runs a job with an outbound connector. */
@SpringBootTest(
    classes = SpringBoot4StarterProcessTest.TestApplication.class,
    properties = "camunda.connector.polling.enabled=false")
@CamundaSpringProcessTest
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
                    t.zeebeJobType("io.camunda:boot4-e2e:1")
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

  @SpringBootApplication
  static class TestApplication {

    @Bean
    E2eConnector e2eConnector() {
      return new E2eConnector();
    }
  }

  @OutboundConnector(
      name = "BOOT4_E2E",
      type = "io.camunda:boot4-e2e:1",
      inputVariables = {})
  static class E2eConnector implements OutboundConnectorFunction {
    @Override
    public Object execute(OutboundConnectorContext context) {
      return Map.of("ok", true);
    }
  }
}
