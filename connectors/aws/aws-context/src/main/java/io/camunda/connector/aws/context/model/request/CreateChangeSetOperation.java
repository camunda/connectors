/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context.model.request;

import io.camunda.connector.generator.java.annotation.FeelMode;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateSubType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

@TemplateSubType(
    id = "createChangeSet",
    label = "Send change set",
    description =
        "Send a correction or new definition to AWS Context. A curation policy may hold it for review.",
    keywords = {
      "change set",
      "correction",
      "feedback",
      "add definition",
      "update graph",
      "human in the loop"
    })
public record CreateChangeSetOperation(
    @NotEmpty
        @Size(max = 1000)
        @Valid
        @TemplateProperty(
            id = "createChangeSet.changes",
            group = "createChangeSet",
            label = "Changes",
            tooltip =
                "List of changes. Each change has an action (put, update or delete), the nodeId of a node or the edge (from and to node IDs), and properties for put and update.",
            placeholder =
                "[{action: \"put\", nodeId: \"term:weighted-default-risk\", properties: {definition: \"Average default risk weighted by loan exposure\"}}]",
            feel = FeelMode.required)
        List<Change> changes,
    @Size(min = 1, max = 64)
        @TemplateProperty(
            id = "createChangeSet.clientToken",
            group = "createChangeSet",
            label = "Idempotency token",
            tooltip =
                "Optional. AWS Context ignores a repeated request with the same token for 8 hours, so a retried job does not create a second change set.",
            optional = true)
        String clientToken)
    implements AwsContextOperation {

  public enum Action {
    PUT,
    UPDATE,
    DELETE
  }

  public record Change(
      @NotNull Action action, String nodeId, @Valid Edge edge, Map<String, Object> properties) {}

  public record Edge(@NotNull String from, @NotNull String to) {}
}
