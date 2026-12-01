/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.testutil;

import io.camunda.connector.agenticai.common.jsonschema.JsonSchemaLimits;

public final class TestJsonSchemaLimits {

  /** The limits of the tool input schemas with the default values of the properties. */
  public static final JsonSchemaLimits TOOL_SCHEMA_LIMITS =
      new JsonSchemaLimits("camunda.connector.agenticai.tools.schema", 64, 262_144);

  /** The limits of the response schema with the default values of the properties. */
  public static final JsonSchemaLimits RESPONSE_SCHEMA_LIMITS =
      new JsonSchemaLimits("camunda.connector.agenticai.aiagent.response-schema", 64, 262_144);

  private TestJsonSchemaLimits() {}
}
