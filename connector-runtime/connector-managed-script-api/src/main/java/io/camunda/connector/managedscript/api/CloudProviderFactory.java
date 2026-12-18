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
package io.camunda.connector.managedscript.api;

import java.io.IOException;

/** Creates a provider for one execution environment, not for the whole runtime. */
@FunctionalInterface
public interface CloudProviderFactory {
  int DEFAULT_MEMORY_MB = 512;
  int DEFAULT_LOG_RETENTION_DAYS = 30;
  int DEFAULT_MAX_INSTANCE_COUNT = 1000;

  ManagedCodeProvider create(
      ManagedCodeSettings settings, String region, Configuration configuration) throws IOException;

  record Configuration(
      String authentication,
      String accessKeyId,
      String secretAccessKey,
      String executionRoleArn,
      String projectId,
      String serviceAccountKey,
      String functionServiceAccount,
      String buildServiceAccount,
      String deployerServiceAccount,
      Integer memoryMb,
      Integer logRetentionDays,
      Integer reservedConcurrency,
      Integer maxInstanceCount) {
    @Override
    public String toString() {
      return "Configuration[redacted]";
    }
  }
}
