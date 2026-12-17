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
package io.camunda.connector.runtime.core.testutil.response;

import io.camunda.client.api.response.ProcessInstanceResult;
import java.util.Collections;
import java.util.Map;
import java.util.Set;

public class ProcessInstanceResultDummy implements ProcessInstanceResult {

  private final Map<String, Object> variables;

  public ProcessInstanceResultDummy() {
    this(Collections.emptyMap());
  }

  public ProcessInstanceResultDummy(Map<String, Object> variables) {
    this.variables = variables;
  }

  @Override
  public long getProcessDefinitionKey() {
    return 0;
  }

  @Override
  public String getBpmnProcessId() {
    return null;
  }

  @Override
  public int getVersion() {
    return 0;
  }

  @Override
  public long getProcessInstanceKey() {
    return 42L;
  }

  @Override
  public String getVariables() {
    return "{}";
  }

  @Override
  public Map<String, Object> getVariablesAsMap() {
    return variables;
  }

  @Override
  public <T> T getVariablesAsType(Class<T> variableType) {
    return null;
  }

  @Override
  public Object getVariable(String name) {
    return variables.get(name);
  }

  @Override
  public String getTenantId() {
    return "default";
  }

  @Override
  public Set<String> getTags() {
    return Set.of();
  }

  @Override
  public String getBusinessId() {
    return null;
  }

  // No @Override: CI may compile this against a client snapshot from before the
  // method existed, where the annotation is a compile error.
  public String getProcessName() {
    return null;
  }
}
