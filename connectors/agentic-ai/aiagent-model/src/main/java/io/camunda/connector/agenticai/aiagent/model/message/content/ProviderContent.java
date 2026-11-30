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
 * Opaque, provider-specific content that has no provider-neutral representation. {@code payload} is
 * the lossless source used for replay. {@code text} is an optional human-readable rendering for
 * display only (e.g. agent instance history) and is never replayed.
 *
 * @param provider the id of the provider that returned the content
 * @param payload the provider-specific content
 * @param text a human-readable form of the content, if any
 * @param metadata the metadata of the content block
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ProviderContent(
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
  public ProviderContent {
    if (payload == null) {
      throw new IllegalArgumentException("Payload cannot be null");
    }
  }

  /**
   * Creates the block without a text.
   *
   * @param provider the id of the provider that returned the content
   * @param payload the provider-specific content
   * @param metadata the metadata of the content block
   * @throws IllegalArgumentException if {@code payload} is {@code null}
   */
  public ProviderContent(String provider, Object payload, @Nullable Map<String, Object> metadata) {
    this(provider, payload, null, metadata);
  }

  /**
   * The block of the given payload, without text and metadata.
   *
   * @param provider the id of the provider that returned the content
   * @param payload the provider-specific content
   * @return the block
   * @throws IllegalArgumentException if {@code payload} is {@code null}
   */
  public static ProviderContent providerContent(String provider, Object payload) {
    return new ProviderContent(provider, payload, null, null);
  }
}
