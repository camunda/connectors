/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.agentcore.codeinterpreter.model.request;

import io.camunda.connector.api.annotation.FEEL;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

public class CodeInterpreterInput {

  @TemplateProperty(
      group = "codeExecution",
      label = "Language",
      description = "The programming language to use.",
      type = TemplateProperty.PropertyType.Dropdown,
      choices = {
        @TemplateProperty.DropdownPropertyChoice(value = "python", label = "Python"),
        @TemplateProperty.DropdownPropertyChoice(value = "javascript", label = "JavaScript"),
        @TemplateProperty.DropdownPropertyChoice(value = "typescript", label = "TypeScript")
      })
  private @Nullable Language language;

  @FEEL
  @NotBlank
  @TemplateProperty(
      group = "codeExecution",
      label = "Code",
      description = "The code to execute in the Code Interpreter sandbox.")
  private @Nullable String code;

  @TemplateProperty(
      group = "session",
      label = "Code Interpreter ID",
      description = "The Code Interpreter identifier. Defaults to the AWS managed default.",
      defaultValue = "aws.codeinterpreter.v1",
      optional = true)
  private @Nullable String codeInterpreterIdentifier;

  @TemplateProperty(
      group = "session",
      label = "Session timeout",
      description =
          "Session timeout as ISO 8601 duration (e.g. PT5M for 5 minutes). Defaults to PT5M.",
      defaultValue = "PT5M",
      optional = true)
  private @Nullable Duration sessionTimeout;

  @Min(1)
  @TemplateProperty(
      group = "session",
      label = "Max files to retrieve",
      description = "Maximum number of generated files to retrieve. Defaults to 10.",
      defaultValue = "10",
      defaultValueType = TemplateProperty.DefaultValueType.Number,
      optional = true)
  private @Nullable Integer maxFiles;

  @Min(1)
  @TemplateProperty(
      group = "session",
      label = "Max total file size",
      description = "Maximum total size of retrieved files in bytes. Defaults to 10 MB.",
      defaultValue = "10485760",
      defaultValueType = TemplateProperty.DefaultValueType.Number,
      optional = true)
  private @Nullable Long maxTotalFileSize;

  public @Nullable Language getLanguage() {
    return language;
  }

  public void setLanguage(@Nullable Language language) {
    this.language = language;
  }

  public @Nullable String getCode() {
    return code;
  }

  public void setCode(@Nullable String code) {
    this.code = code;
  }

  public @Nullable String getCodeInterpreterIdentifier() {
    return codeInterpreterIdentifier;
  }

  public void setCodeInterpreterIdentifier(@Nullable String codeInterpreterIdentifier) {
    this.codeInterpreterIdentifier = codeInterpreterIdentifier;
  }

  public @Nullable Duration getSessionTimeout() {
    return sessionTimeout;
  }

  public void setSessionTimeout(@Nullable Duration sessionTimeout) {
    this.sessionTimeout = sessionTimeout;
  }

  public @Nullable Integer getMaxFiles() {
    return maxFiles;
  }

  public void setMaxFiles(@Nullable Integer maxFiles) {
    this.maxFiles = maxFiles;
  }

  public @Nullable Long getMaxTotalFileSize() {
    return maxTotalFileSize;
  }

  public void setMaxTotalFileSize(@Nullable Long maxTotalFileSize) {
    this.maxTotalFileSize = maxTotalFileSize;
  }
}
