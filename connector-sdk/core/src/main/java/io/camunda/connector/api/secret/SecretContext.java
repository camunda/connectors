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
package io.camunda.connector.api.secret;

import org.jspecify.annotations.Nullable;

/**
 * Scope in which a secret is resolved.
 *
 * @param tenantId the logical (multi-tenancy) tenant the process belongs to
 * @param processDefinitionId the BPMN process definition ID the secret is resolved for
 * @param physicalTenantId identifies the orchestration cluster (engine) the process runs on, so
 *     that secrets can be resolved per engine in multi-engine deployments. {@code null} when the
 *     runtime could not determine it, e.g. against a cluster that predates multi-engine support.
 * @param processInstanceKey the process instance the secret is resolved for. Inside a call activity
 *     this is the called (child) instance. {@code null} for inbound connectors, which resolve
 *     secrets for a process definition rather than for a running instance.
 * @param rootProcessInstanceKey the top-level process instance of the call hierarchy, equal to
 *     {@code processInstanceKey} outside of call activities. {@code null} for inbound connectors,
 *     and whenever the job does not report it: jobs received over gRPC, which includes all streamed
 *     jobs, and process instances started before 8.9. A provider that restricts access by this key
 *     must refuse the secret when it is {@code null}, not fall back to a weaker check.
 */
public record SecretContext(
    String tenantId,
    String processDefinitionId,
    @Nullable String physicalTenantId,
    @Nullable Long processInstanceKey,
    @Nullable Long rootProcessInstanceKey) {

  public SecretContext {
    // clients report an unset physical tenant as an empty string (protobuf/REST default);
    // normalize it so providers only have to check for null
    if (physicalTenantId != null && physicalTenantId.isBlank()) {
      physicalTenantId = null;
    }
  }

  /**
   * Retains the pre-multi-engine constructor signature so code compiled against the previous record
   * shape keeps working. Leaves {@link #physicalTenantId()} unset.
   */
  public SecretContext(String tenantId, String processDefinitionId) {
    this(tenantId, processDefinitionId, null);
  }

  /**
   * Creates a context that is not tied to a process instance, as for inbound connectors. Also
   * retains the constructor signature that predates the instance keys.
   */
  public SecretContext(
      String tenantId, String processDefinitionId, @Nullable String physicalTenantId) {
    this(tenantId, processDefinitionId, physicalTenantId, null, null);
  }
}
