/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.tool;

import java.util.Map;
import java.util.Set;

/**
 * The state that a {@link GatewayToolHandler} builds from the properties that it stored before, see
 * {@link GatewayToolHandler#upgradeStoredState}.
 *
 * @param state the whole new value of the entry of the agent context {@code properties} under the
 *     {@link GatewayToolHandler#type()} of the handler
 * @param replacedKeys the keys of the agent context {@code properties} that {@code state} replaces
 */
public record StoredStateUpgrade(Map<String, Object> state, Set<String> replacedKeys) {}
