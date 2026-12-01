/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.testutil;

import java.util.Map;

public final class TestDeepSchemas {

  private TestDeepSchemas() {}

  /**
   * An input schema with one parameter that holds {@code levels} nested maps and ends in the type
   * {@code document}. Its JSON nesting depth is {@code levels + 2}. Never print or compare it: the
   * string form of a map is recursive.
   */
  public static Map<String, Object> inputSchemaNested(int levels) {
    Map<String, Object> nested = Map.of("type", "document");
    for (int i = 1; i < levels; i++) {
      nested = Map.of("a", nested);
    }
    return Map.of("type", "object", "properties", Map.of("deep", nested));
  }
}
