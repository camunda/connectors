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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;

/**
 * An element of an ad-hoc sub-process that the agent can call as a tool.
 *
 * @param elementId the id of the BPMN element
 * @param elementName the name of the BPMN element, or {@code null}
 * @param documentation the documentation of the BPMN element, or {@code null}
 * @param properties the extension properties of the BPMN element
 * @param parameters the parameters of the tool, read from the {@code fromAi} calls of the element
 */
@AgenticAiRecord
@JsonDeserialize(builder = AdHocToolElement.AdHocToolElementJacksonProxyBuilder.class)
public record AdHocToolElement(
    String elementId,
    @Nullable String elementName,
    @Nullable String documentation,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, String> properties,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<AdHocToolElementParameter> parameters)
    implements AdHocToolElementBuilder.With {

  /**
   * Returns the documentation if it is non-null, non-blank, and not only whitespace. Otherwise, it
   * falls back to returning the elementName, which may itself be null.
   *
   * @return the documentation if available and valid; otherwise, the elementName, or {@code null}
   *     if both are null.
   */
  public @Nullable String documentationWithNameFallback() {
    return Optional.ofNullable(documentation)
        .map(String::trim)
        .filter(StringUtils::isNotBlank)
        .orElse(elementName);
  }

  /**
   * Returns a new builder.
   *
   * @return an empty builder
   */
  public static AdHocToolElementBuilder builder() {
    return AdHocToolElementBuilder.builder();
  }

  /** The builder with which Jackson reads an element from JSON. */
  @JsonPOJOBuilder(withPrefix = "")
  public static class AdHocToolElementJacksonProxyBuilder extends AdHocToolElementBuilder {

    /** Creates an empty builder. */
    public AdHocToolElementJacksonProxyBuilder() {}
  }
}
