/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.tool;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;
import io.camunda.connector.agenticai.common.annotation.AgenticAiRecord;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * A parameter of an {@link AdHocToolElement}, read from a {@code fromAi} call of the element.
 *
 * @param name the name given in the {@code fromAi} call
 * @param description the description of the parameter, or {@code null}
 * @param type the type given in the {@code fromAi} call, or {@code null}
 * @param schema further JSON Schema entries of the parameter, or {@code null}
 * @param options the options of the parameter, such as {@code required}, or {@code null}
 */
@AgenticAiRecord
@JsonDeserialize(
    builder = AdHocToolElementParameter.AdHocToolElementParameterJacksonProxyBuilder.class)
public record AdHocToolElementParameter(
    String name,
    @Nullable String description,
    @Nullable String type,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable Map<String, Object> schema,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable Map<String, Object> options)
    implements AdHocToolElementParameterBuilder.With {

  /**
   * A parameter with only a name.
   *
   * @param name the name given in the {@code fromAi} call
   */
  public AdHocToolElementParameter(String name) {
    this(name, null, null, null, null);
  }

  /**
   * A parameter with a name and a description.
   *
   * @param name the name given in the {@code fromAi} call
   * @param description the description of the parameter
   */
  public AdHocToolElementParameter(String name, String description) {
    this(name, description, null, null, null);
  }

  /**
   * A parameter with a name, a description and a type.
   *
   * @param name the name given in the {@code fromAi} call
   * @param description the description of the parameter
   * @param type the type given in the {@code fromAi} call
   */
  public AdHocToolElementParameter(String name, String description, String type) {
    this(name, description, type, null, null);
  }

  /**
   * A parameter without options.
   *
   * @param name the name given in the {@code fromAi} call
   * @param description the description of the parameter
   * @param type the type given in the {@code fromAi} call
   * @param schema further JSON Schema entries of the parameter
   */
  public AdHocToolElementParameter(
      String name, String description, String type, Map<String, Object> schema) {
    this(name, description, type, schema, null);
  }

  /**
   * Returns a new builder.
   *
   * @return an empty builder
   */
  public static AdHocToolElementParameterBuilder builder() {
    return AdHocToolElementParameterBuilder.builder();
  }

  /** The builder with which Jackson reads a parameter from JSON. */
  @JsonPOJOBuilder(withPrefix = "")
  public static class AdHocToolElementParameterJacksonProxyBuilder
      extends AdHocToolElementParameterBuilder {

    /** Creates an empty builder. */
    public AdHocToolElementParameterJacksonProxyBuilder() {}
  }
}
