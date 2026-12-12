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

/**
 * A job type this runtime answers by failing every job with an incident, for example a connector
 * that is not available on this cluster. Configured as {@code
 * camunda.connector.rejected-jobs[n].job-type} and {@code
 * camunda.connector.rejected-jobs[n].reason}.
 *
 * @param jobType the job type to reject
 * @param reason the incident message, which tells the user why the job cannot run here
 */
public record RejectedJob(String jobType, String reason) {

  public static final String PROPERTY = "camunda.connector.rejected-jobs";

  public RejectedJob {
    if (jobType == null || jobType.isBlank()) {
      throw new IllegalArgumentException(
          "Expected a job type in every entry of '%s'".formatted(PROPERTY));
    }
    if (reason == null || reason.isBlank()) {
      throw new IllegalArgumentException(
          "Expected a reason for the rejected job type '%s' in '%s'".formatted(jobType, PROPERTY));
    }
  }
}
