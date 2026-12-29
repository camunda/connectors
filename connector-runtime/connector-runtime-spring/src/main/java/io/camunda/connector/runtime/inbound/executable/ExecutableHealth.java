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
package io.camunda.connector.runtime.inbound.executable;

import io.camunda.connector.api.inbound.Health;

/**
 * Health of executables that never became active. The error codes are part of the management API
 * contract: Web Modeler and Hub read {@link #CONNECTOR_NOT_REGISTERED} to tell a connector that
 * runs in another runtime (for example a customer-hosted one) apart from a real failure.
 */
public final class ExecutableHealth {

  public static final String CONNECTOR_NOT_REGISTERED = "CONNECTOR_NOT_REGISTERED";
  public static final String ACTIVATION_FAILURE = "ACTIVATION_FAILURE";

  private ExecutableHealth() {}

  public static Health notRegistered(String type) {
    return Health.down(
        new Health.Error(CONNECTOR_NOT_REGISTERED, "Connector " + type + " not registered"));
  }

  public static Health activationFailure(String reason) {
    return Health.down(new Health.Error(ACTIVATION_FAILURE, reason));
  }

  public static Health invalidDefinition(String reason) {
    return Health.down(
        new Health.Error(ACTIVATION_FAILURE, "Invalid connector definition: " + reason));
  }
}
