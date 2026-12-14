/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.configuration;

import io.camunda.connector.agenticai.aiagent.model.document.DocumentContentKind;
import io.camunda.connector.agenticai.common.retry.RetriesProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.NestedConfigurationProperty;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "camunda.connector.agenticai")
public record AgenticAiConnectorsConfigurationProperties(
    @Valid @DefaultValue AiAgentProperties aiagent) {

  /** AI Agent connector settings. */
  public record AiAgentProperties(
      @Valid @DefaultValue ChatModelProperties chatModel,
      @Valid @DefaultValue AgentInstanceProperties agentInstance,
      @Valid @DefaultValue DocumentsProperties documents) {

    public record AgentInstanceProperties(
        @Valid @DefaultValue @NestedConfigurationProperty RetriesProperties retries) {}

    /**
     * Operator overrides for document content handling.
     *
     * @param maxSize optional per-kind maximum document size limits (for example {@code text},
     *     {@code pdf}, {@code image}, {@code office}); each entry can only lower a provider's
     *     declared limit for that kind
     */
    public record DocumentsProperties(@Nullable Map<String, DataSize> maxSize) {

      /**
       * Converts the configured per-kind {@link DataSize} limits into byte counts keyed by {@link
       * DocumentContentKind}.
       *
       * @throws IllegalArgumentException if a configured size is zero or negative, or if a kind
       *     name is invalid
       */
      public Map<DocumentContentKind, Long> maxSizeBytes() {
        if (maxSize == null || maxSize.isEmpty()) {
          return Map.of();
        }
        final var result = new LinkedHashMap<DocumentContentKind, Long>(maxSize.size());
        for (final var entry : maxSize.entrySet()) {
          final var kind = DocumentContentKind.of(entry.getKey());
          final var size = entry.getValue();
          final long bytes = size.toBytes();
          if (bytes <= 0) {
            throw new IllegalArgumentException(
                "Property 'camunda.connector.agenticai.aiagent.documents.max-size.%s' must be positive, got: %s"
                    .formatted(kind, size));
          }
          result.put(kind, bytes);
        }
        return Map.copyOf(result);
      }
    }
  }

  public record ChatModelProperties(
      @Valid @DefaultValue ApiProperties api, @Valid @DefaultValue AzureProperties azure) {
    public record ApiProperties(@DefaultValue("PT3M") Duration defaultTimeout) {}

    public record AzureProperties(@Valid @DefaultValue CredentialCacheProperties credentialCache) {
      public record CredentialCacheProperties(
          @DefaultValue("true") boolean enabled,
          @DefaultValue("100") @PositiveOrZero Long maximumSize,
          @DefaultValue("PT10M") Duration expireAfterAccess) {}
    }
  }
}
