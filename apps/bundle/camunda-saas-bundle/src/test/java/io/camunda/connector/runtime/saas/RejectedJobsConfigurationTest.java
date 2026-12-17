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
package io.camunda.connector.runtime.saas;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;

public class RejectedJobsConfigurationTest {

  /**
   * The shape of an entry; the runtime binds the same properties. Read from the sources: the test
   * resources have their own application.properties.
   */
  public record Entry(String jobType, String reason) {}

  @Test
  void enablesManagedScriptJobsWithSaasIdentityRestrictions() throws IOException {
    var properties =
        PropertiesLoaderUtils.loadProperties(
            new FileSystemResource("src/main/resources/application.properties"));

    var rejectedJobs =
        new Binder(new MapConfigurationPropertySource(properties))
            .bind("camunda.connector.rejected-jobs", Bindable.listOf(Entry.class))
            .orElse(java.util.List.of());

    assertThat(rejectedJobs).noneMatch(job -> job.jobType().equals("io.camunda:managed-script:1"));
    assertThat(properties.getProperty("camunda.connector.managed-code.enabled")).isEqualTo("true");
    assertThat(properties.getProperty("camunda.connector.runtime.saas")).isEqualTo("true");
  }
}
