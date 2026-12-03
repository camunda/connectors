/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.model.result;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;
import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aPart;
import io.camunda.connector.agenticai.common.annotation.AgenticAiRecord;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

@AgenticAiRecord
@JsonDeserialize(builder = A2aArtifact.A2aArtifactJacksonProxyBuilder.class)
public record A2aArtifact(
    String artifactId,
    @Nullable String name,
    @Nullable String description,
    List<A2aPart> parts,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, Object> metadata,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> extensions) {

  public static A2aArtifactBuilder builder() {
    return A2aArtifactBuilder.builder();
  }

  @JsonPOJOBuilder(withPrefix = "")
  public static class A2aArtifactJacksonProxyBuilder extends A2aArtifactBuilder {
    // Reads results that connector versions before 8.11 stored with the field name "contents".
    @JsonAlias("contents")
    @Override
    public A2aArtifactJacksonProxyBuilder parts(List<A2aPart> parts) {
      super.parts(parts);
      return this;
    }
  }
}
