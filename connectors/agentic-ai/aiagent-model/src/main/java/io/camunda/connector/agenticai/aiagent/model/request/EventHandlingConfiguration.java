/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.request;

import io.camunda.connector.generator.java.annotation.TemplateProperty;
import jakarta.validation.constraints.NotNull;

/**
 * How the agent handles the result of an event sub-process.
 *
 * @param behavior what the agent does with the tool calls that have no result yet
 */
public record EventHandlingConfiguration(
    @TemplateProperty(
            label = "Event handling behavior",
            description = "Behavior on completing an event sub-process.",
            group = "events",
            type = TemplateProperty.PropertyType.Dropdown,
            defaultValue = "WAIT_FOR_TOOL_CALL_RESULTS",
            choices = {
              @TemplateProperty.DropdownPropertyChoice(
                  value = "WAIT_FOR_TOOL_CALL_RESULTS",
                  label = "Wait for tool call results"),
              @TemplateProperty.DropdownPropertyChoice(
                  value = "INTERRUPT_TOOL_CALLS",
                  label = "Cancel tool calls")
            })
        @NotNull
        EventHandlingBehavior behavior) {

  /** What the agent does with the tool calls that have no result when an event arrives. */
  public enum EventHandlingBehavior {
    /** The agent waits for the results of the tool calls. */
    WAIT_FOR_TOOL_CALL_RESULTS,
    /** The agent gives each tool call without a result a canceled result. */
    INTERRUPT_TOOL_CALLS
  }
}
