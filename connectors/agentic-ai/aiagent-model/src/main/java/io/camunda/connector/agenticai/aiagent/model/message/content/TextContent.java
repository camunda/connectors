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
 * A text as a content block.
 *
 * @param text the text, never blank
 * @param metadata the metadata of the content block
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TextContent(
    String text, @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable Map<String, Object> metadata)
    implements Content {
  /**
   * Creates the block.
   *
   * @throws IllegalArgumentException if {@code text} is {@code null} or blank
   */
  public TextContent {
    if (text == null || text.isBlank()) {
      throw new IllegalArgumentException("Text cannot be null or empty");
    }
  }

  /**
   * The block of the given text.
   *
   * @param text the text
   * @return the block, without metadata
   * @throws IllegalArgumentException if {@code text} is {@code null} or blank
   */
  public static TextContent textContent(String text) {
    return new TextContent(text, null);
  }
}
