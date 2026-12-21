/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context.model.request;

import io.camunda.connector.generator.java.annotation.FeelMode;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateProperty.DropdownPropertyChoice;
import io.camunda.connector.generator.java.annotation.TemplateSubType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.List;

@TemplateSubType(
    id = "traverse",
    label = "Traverse",
    description = "Get the entities connected to a node in an AWS Context agent context",
    keywords = {"traverse graph", "related entities", "neighbors", "relationships"})
public record TraverseOperation(
    @NotBlank
        @TemplateProperty(
            id = "traverse.nodeId",
            group = "traverse",
            label = "Start node ID",
            tooltip = "ID of the node to start from, for example a nodeId from a search result.")
        String nodeId,
    @TemplateProperty(
            id = "traverse.direction",
            group = "traverse",
            label = "Direction",
            tooltip = "Which edges to follow from each node.",
            type = TemplateProperty.PropertyType.Dropdown,
            defaultValue = "BOTH",
            choices = {
              @DropdownPropertyChoice(value = "BOTH", label = "Both"),
              @DropdownPropertyChoice(value = "OUTGOING", label = "Outgoing"),
              @DropdownPropertyChoice(value = "INCOMING", label = "Incoming")
            })
        Direction direction,
    @Min(1)
        @Max(3)
        @TemplateProperty(
            id = "traverse.maxDepth",
            group = "traverse",
            label = "Max depth",
            tooltip = "How many hops to follow from the start node, from 1 to 3. Defaults to 1.",
            placeholder = "1",
            optional = true)
        Integer maxDepth,
    @TemplateProperty(
            id = "traverse.edgeTypes",
            group = "traverse",
            label = "Edge types",
            tooltip = "Only follow edges of these types. Leave empty to follow all edges.",
            placeholder = "[\"HAS_RULE\", \"DEFINED_BY\"]",
            feel = FeelMode.required,
            optional = true)
        List<String> edgeTypes,
    @Min(1)
        @Max(1000)
        @TemplateProperty(
            id = "traverse.maxResults",
            group = "traverse",
            label = "Max results",
            tooltip = "Maximum number of connected nodes to return, from 1 to 1000.",
            optional = true)
        Integer maxResults,
    @TemplateProperty(
            id = "traverse.nextToken",
            group = "traverse",
            label = "Pagination token",
            tooltip = "The nextToken from a previous response, to get the next page.",
            optional = true)
        String nextToken)
    implements AwsContextOperation {

  public enum Direction {
    BOTH,
    OUTGOING,
    INCOMING
  }
}
