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
package io.camunda.connector.runtime.boot4.app;

import io.camunda.connector.api.annotation.OutboundConnector;
import io.camunda.connector.api.outbound.OutboundConnectorContext;
import io.camunda.connector.api.outbound.OutboundConnectorFunction;
import java.util.Map;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

/**
 * Test application. It uses the starter in the same way as a consumer application.
 *
 * <p>This package contains only test classes. For this reason, component scanning does not find the
 * configuration classes of the runtime. Only the auto-configuration of the starter registers them.
 * Then all conditions of the starter apply.
 */
@SpringBootApplication
public class Boot4TestApplication {

  public static final String CONNECTOR_TYPE = "io.camunda:boot4-test:1";

  @Bean
  TestConnector testConnector() {
    return new TestConnector();
  }

  @OutboundConnector(
      name = "BOOT4_TEST",
      type = CONNECTOR_TYPE,
      inputVariables = {})
  public static class TestConnector implements OutboundConnectorFunction {
    @Override
    public Object execute(OutboundConnectorContext context) {
      return Map.of("ok", true);
    }
  }
}
