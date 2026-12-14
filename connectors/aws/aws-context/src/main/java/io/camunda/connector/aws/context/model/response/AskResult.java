/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context.model.response;

import java.util.List;

public record AskResult(
    String answer,
    List<Citation> citations,
    List<RetrievedContext> retrievedContext,
    AuthorizationRequired authorizationRequired) {

  public record Citation(Integer startIndex, Integer endIndex, List<Reference> references) {}

  public record Reference(String nodeId, Edge edge, String documentId) {}

  public record RetrievedContext(
      String nodeId,
      Edge edge,
      String documentId,
      String entityType,
      String summary,
      String text,
      String mimeType) {}
}
