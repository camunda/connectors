/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context.model.response;

import java.util.List;
import java.util.Map;

public record SearchResult(
    List<Item> items, String nextToken, AuthorizationRequired authorizationRequired) {

  public record Item(
      String nodeId,
      Edge edge,
      String entityType,
      String summary,
      Double score,
      Map<String, Object> properties) {}
}
