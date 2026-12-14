/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context.model.response;

import java.util.List;
import java.util.Map;

/** Rows are maps from column name to value, in column order. */
public record SqlResult(List<Column> columns, List<Map<String, Object>> rows) {

  public record Column(String name, String type) {}
}
