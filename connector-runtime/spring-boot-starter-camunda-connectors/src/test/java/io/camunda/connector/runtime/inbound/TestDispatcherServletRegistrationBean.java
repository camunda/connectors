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
package io.camunda.connector.runtime.inbound;

import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletRegistrationBean;
import org.springframework.web.servlet.DispatcherServlet;

/**
 * Registers the dispatcher servlet with a custom path in tests.
 *
 * <p>The package of {@link DispatcherServletRegistrationBean} is different in Spring Boot 4. The
 * Spring Boot 4 starter module replaces this class with a Spring Boot 4 version.
 */
public class TestDispatcherServletRegistrationBean extends DispatcherServletRegistrationBean {

  public TestDispatcherServletRegistrationBean(DispatcherServlet servlet, String path) {
    super(servlet, path);
  }
}
