/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model;

import io.camunda.connector.agenticai.common.annotation.AgenticAiRecord;
import io.camunda.connector.api.outbound.JobContext;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Metadata about an AI Agent's execution context, used for detecting process definition migrations.
 *
 * @param processDefinitionKey The key of the process definition this agent was initialized with
 * @param processInstanceKey The key of the process instance this agent is executing in
 * @param agentInstanceKey The key of the agent instance created on the engine, if any
 * @param lastIterationKey The highest turn iterationKey persisted so far, if any. Authoritative
 *     counter for the next turn's iterationKey; absent for conversations created before this field
 *     was introduced.
 * @param configurationFingerprintHistory The turn iterationKey at which {@link
 *     AgentConfiguration#fingerprint()} changed, mapped to the fingerprint it changed to. Only
 *     entries where it actually changed are recorded (not one per turn), so the fingerprint
 *     effective at any given iteration is the value of the entry with the largest key at or before
 *     it. Empty for conversations created before this field was introduced.
 */
@AgenticAiRecord
public record AgentMetadata(
    Long processDefinitionKey,
    Long processInstanceKey,
    @Nullable AgentInstanceKey agentInstanceKey,
    @Nullable Integer lastIterationKey,
    Map<Integer, String> configurationFingerprintHistory)
    implements AgentMetadataBuilder.With {

  /**
   * Creates the metadata. A {@code null} {@code configurationFingerprintHistory} becomes an empty
   * map; any other value is copied.
   */
  public AgentMetadata {
    // Jackson binds a missing JSON field to null for a pre-existing persisted AgentContext whose
    // metadata was written before this field was introduced.
    configurationFingerprintHistory =
        configurationFingerprintHistory != null
            ? Map.copyOf(configurationFingerprintHistory)
            : Map.of();
  }

  /**
   * Convenience constructor for callers that don't care about {@link
   * #configurationFingerprintHistory()} (e.g. most existing tests); defaults it to empty.
   *
   * @param processDefinitionKey the key of the process definition this agent was initialized with
   * @param processInstanceKey the key of the process instance this agent is executing in
   * @param agentInstanceKey the key of the agent instance created on the engine, if any
   * @param lastIterationKey the highest turn iterationKey persisted so far, if any
   */
  public AgentMetadata(
      Long processDefinitionKey,
      Long processInstanceKey,
      @Nullable AgentInstanceKey agentInstanceKey,
      @Nullable Integer lastIterationKey) {
    this(processDefinitionKey, processInstanceKey, agentInstanceKey, lastIterationKey, Map.of());
  }

  /**
   * Creates the metadata for the process definition and process instance of the given job, without
   * an agent instance key, a last iteration key or a fingerprint history.
   *
   * @param jobContext the job context
   * @return the metadata of the job
   */
  public static AgentMetadata of(JobContext jobContext) {
    return new AgentMetadata(
        jobContext.getProcessDefinitionKey(),
        jobContext.getProcessInstanceKey(),
        null,
        null,
        Map.of());
  }

  /**
   * Returns the {@link AgentConfiguration#fingerprint()} that was effective as of the given
   * iteration, or {@code null} if none is recorded at or before it.
   *
   * @param iterationKey the turn iterationKey
   * @return the fingerprint effective at the given iteration, or {@code null} if none is recorded
   */
  public @Nullable String configurationFingerprintAt(int iterationKey) {
    return configurationFingerprintHistory.entrySet().stream()
        .filter(entry -> entry.getKey() <= iterationKey)
        .max(Map.Entry.comparingByKey())
        .map(Map.Entry::getValue)
        .orElse(null);
  }
}
