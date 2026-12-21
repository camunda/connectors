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
        @Valid
        @TemplateProperty(
            id = "createChangeSet.changes",
            group = "createChangeSet",
            label = "Changes",
            tooltip =
                "List of changes, each with an action (put, update or delete) and properties. AWS Context finds or builds a node's ID from properties.nodeType and the node's identity properties, so a put of a node takes no nodeId. An update of a node needs those properties too, plus a nodeId that is only a placeholder, unique within the change set. A delete of a node needs its real nodeId. An edge change needs edge (from and to node IDs) and properties.edgeType.",
            placeholder =
                "[{action: \"put\", properties: {nodeType: \"BusinessTerm\", name: \"Weighted default risk\", definition: \"Average default risk weighted by loan exposure\"}}]",
            feel = FeelMode.required)
        List<Change> changes,
    @Size(max = 64)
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
