/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.model.part;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** A file part that references its content by URL. The connector does not download it. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record A2aUrlPart(
    String url,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String mediaType,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String filename,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable Map<String, Object> metadata)
    implements A2aPart {
  public A2aUrlPart {
    if (url == null || url.isBlank()) {
      throw new IllegalArgumentException("URL cannot be null or empty");
    }
  }
}
