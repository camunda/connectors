/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.message.content;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The reasoning of the model, in the form of the provider that returned it.
 *
 * @param provider the id of the provider that returned the reasoning
 * @param payload the provider-specific reasoning
 * @param text a readable form of the reasoning, if any
 * @param metadata the metadata of the content block
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ReasoningContent(
    String provider,
    Object payload,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String text,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable Map<String, Object> metadata)
    implements Content {

  /**
   * Creates the block.
   *
   * @throws IllegalArgumentException if {@code payload} is {@code null}
   */
  public ReasoningContent {
    if (payload == null) {
      throw new IllegalArgumentException("Payload cannot be null");
    }
  }

  /**
   * The block of the given payload, without text and with empty metadata.
   *
   * @param provider the id of the provider that returned the reasoning
   * @param payload the provider-specific reasoning
   * @return the block
   * @throws IllegalArgumentException if {@code payload} is {@code null}
   */
  public static ReasoningContent reasoningContent(String provider, Object payload) {
    return new ReasoningContent(provider, payload, null, Map.of());
  }
}
