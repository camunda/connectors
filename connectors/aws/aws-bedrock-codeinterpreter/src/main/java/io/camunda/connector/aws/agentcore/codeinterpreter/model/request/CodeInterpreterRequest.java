/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.agentcore.codeinterpreter.model.request;

import io.camunda.connector.aws.model.impl.AwsBaseRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.Nullable;

public class CodeInterpreterRequest extends AwsBaseRequest {

  @SuppressWarnings("MultipleNullnessAnnotations")
  @Valid
  @NotNull
  private @Nullable CodeInterpreterInput input;

  public @Nullable CodeInterpreterInput getInput() {
    return input;
  }

  public void setInput(@Nullable CodeInterpreterInput input) {
    this.input = input;
  }
}
