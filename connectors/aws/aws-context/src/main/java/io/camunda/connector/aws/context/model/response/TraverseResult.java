/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context.model.response;

import java.util.List;
import java.util.Map;

public record TraverseResult(
    List<Node> items, String nextToken, AuthorizationRequired authorizationRequired) {

  public record Node(
      String nodeId, Integer depth, Map<String, Object> properties, List<PathEdge> pathEdges) {}

  public record PathEdge(Edge edge, Map<String, Object> properties) {}
}
