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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import io.camunda.client.jobhandling.JobWorkerManager;
import io.camunda.connector.api.annotation.OutboundConnector;
import io.camunda.connector.api.outbound.OutboundConnectorContext;
import io.camunda.connector.api.outbound.OutboundConnectorFunction;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootVersion;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
    classes = SpringBoot4StarterSmokeTest.TestApplication.class,
    properties = {
      "camunda.connector.polling.enabled=false",
      "camunda.client.request-timeout=PT1S",
      "management.endpoint.health.show-components=always",
      "management.endpoint.health.show-details=always"
    })
@AutoConfigureMockMvc
class SpringBoot4StarterSmokeTest {

  @Autowired ApplicationContext context;
  @Autowired JobWorkerManager jobWorkerManager;
  @Autowired MockMvc mockMvc;

  @Test
  void runsOnSpringBoot4() {
    assertThat(SpringBootVersion.getVersion()).startsWith("4.");
  }

  @Test
  void registersSpringBoot4HealthIndicators() throws Exception {
    assertThat(context.getBean("zeebeClientHealthIndicator")).isInstanceOf(HealthIndicator.class);
    assertThat(context.getBean(ProcessDefinitionImportHealthIndicator.class))
        .isInstanceOf(HealthIndicator.class);

    // No cluster runs, so the overall status is DOWN. Only make sure that the components exist.
    mockMvc
        .perform(get("/actuator/health"))
        .andExpect(jsonPath("$.components.zeebeClient").exists())
        .andExpect(jsonPath("$.components.processDefinitionImport.status").value("UP"));
  }

  @Test
  void registersOutboundConnectorAsJobWorker() {
    assertThat(jobWorkerManager.findJobWorkerConfigByName("BOOT4_TEST")).isPresent();
  }

  @Test
  void providesJackson2HttpMessageConverter() {
    assertThat(context.getBean(MappingJackson2HttpMessageConverter.class)).isNotNull();
  }

  @SpringBootApplication
  static class TestApplication {

    @Bean
    Boot4TestConnector boot4TestConnector() {
      return new Boot4TestConnector();
    }
  }

  @OutboundConnector(
      name = "BOOT4_TEST",
      type = "io.camunda:boot4-test:1",
      inputVariables = {})
  static class Boot4TestConnector implements OutboundConnectorFunction {
    @Override
    public Object execute(OutboundConnectorContext context) {
      return null;
    }
  }
}
