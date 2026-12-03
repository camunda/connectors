/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.model.result;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonGetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;
import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aPart;
import io.camunda.connector.agenticai.common.annotation.AgenticAiRecord;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

@AgenticAiRecord
@JsonDeserialize(builder = A2aMessage.A2aMessageJacksonProxyBuilder.class)
public record A2aMessage(
    Role role,
    String messageId,
    String contextId,
    @Nullable String taskId,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> referenceTaskIds,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, Object> metadata,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> extensions,
    List<A2aPart> parts)
    implements A2aSendMessageResult {

  public static final String MESSAGE = "message";

  @Override
  @JsonGetter
  public String kind() {
    return MESSAGE;
  }

  public enum Role {
    USER("user"),
    AGENT("agent"),
    UNKNOWN("unknown");

    private final String role;

    Role(String role) {
      this.role = role;
    }

    @JsonValue
    public String asString() {
      return this.role;
    }

    @JsonCreator
    public static Role fromString(String roleStr) {
      for (Role role : Role.values()) {
        if (role.role.equals(roleStr)) {
          return role;
        }
      }
      return UNKNOWN;
    }
  }

  public static A2aMessageBuilder builder() {
    return A2aMessageBuilder.builder();
  }

  @JsonPOJOBuilder(withPrefix = "")
  public static class A2aMessageJacksonProxyBuilder extends A2aMessageBuilder {
    // Reads results that connector versions before 8.11 stored with the field name "contents".
    @JsonAlias("contents")
    @Override
    public A2aMessageJacksonProxyBuilder parts(List<A2aPart> parts) {
      super.parts(parts);
      return this;
    }
  }
}
