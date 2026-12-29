/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context.model.request;

import io.camunda.connector.aws.model.impl.AwsBaseRequest;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public class AwsContextRequest extends AwsBaseRequest {

  @NotBlank
  @TemplateProperty(
      group = "configuration",
      label = "Agent context ID",
      tooltip =
          "ID or ARN of the AWS Context agent context to use. Find it on the agent context page in the AWS Context console.",
      placeholder = "arn:aws:context:us-east-1:123456789012:agent-context/abc123")
  private String agentContextId;

  @Valid @NotNull private AwsContextOperation operation;

  public String getAgentContextId() {
    return agentContextId;
  }

  public void setAgentContextId(String agentContextId) {
    this.agentContextId = agentContextId;
  }

  public AwsContextOperation getOperation() {
    return operation;
  }

  public void setOperation(AwsContextOperation operation) {
    this.operation = operation;
  }
}
