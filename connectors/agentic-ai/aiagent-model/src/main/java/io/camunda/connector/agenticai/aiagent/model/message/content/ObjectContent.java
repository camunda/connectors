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
 * A value of any type as a content block, such as the data of an event.
 *
 * @param content the value
 * @param metadata the metadata of the content block
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ObjectContent(
    Object content,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable Map<String, Object> metadata)
    implements Content {
  /**
   * Creates the block.
   *
   * @throws IllegalArgumentException if {@code content} is {@code null}
   */
  public ObjectContent {
    if (content == null) {
      throw new IllegalArgumentException("Content cannot be null");
    }
  }

  /**
   * The block of the given value.
   *
   * @param content the value
   * @return the block, without metadata
   */
  public static ObjectContent objectContent(Object content) {
    return new ObjectContent(content, null);
  }
}
