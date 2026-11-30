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
package io.camunda.connector.runtime.configuration;

import io.camunda.client.api.worker.probe.ActivatedProbe;
import io.camunda.client.api.worker.probe.ProbeAnswer;
import io.camunda.client.api.worker.probe.ProbeHandler;
import io.camunda.connector.runtime.core.configuration.ConfigurationValidationService;

/**
 * Answers the validation probes of one configuration with {@link ConfigurationValidationService}.
 * Every result, including every failure, is answered as {@code OK} with the result in {@code data}.
 *
 * <p>The cluster has already evaluated the input and injected its {@code camunda.secrets.*} values.
 * The runtime resolves no secret of its own: a legacy {@code {{secrets.X}}} reference reaches the
 * validator as plain text, since the input is written by whoever created the probe.
 */
public class ConfigurationValidationProbeHandler implements ProbeHandler {

  private final String configurationId;
  private final ConfigurationValidationService validationService;

  public ConfigurationValidationProbeHandler(
      String configurationId, ConfigurationValidationService validationService) {
    this.configurationId = configurationId;
    this.validationService = validationService;
  }

  @Override
  public ProbeAnswer handle(ActivatedProbe probe) {
    return ProbeAnswer.ok(
        ConfigurationValidationResponse.from(
            validationService.validate(configurationId, probe.getInput())));
  }
}
