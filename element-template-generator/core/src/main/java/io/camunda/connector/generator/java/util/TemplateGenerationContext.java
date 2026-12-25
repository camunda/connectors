/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. Camunda licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.camunda.connector.generator.java.util;

import io.camunda.connector.generator.api.GeneratorConfiguration;
import io.camunda.connector.generator.api.GeneratorConfiguration.ConnectorElementType;
import java.util.Set;

public sealed interface TemplateGenerationContext {

  /** The runtime connector type, or null for a standalone template. */
  String connectorType();

  Set<GeneratorConfiguration.ConnectorElementType> elementTypes();

  record Inbound(String connectorType, Set<ConnectorElementType> elementTypes)
      implements TemplateGenerationContext {}

  record Outbound(String connectorType, Set<ConnectorElementType> elementTypes)
      implements TemplateGenerationContext {}

  record UserTask(Set<ConnectorElementType> elementTypes) implements TemplateGenerationContext {
    @Override
    public String connectorType() {
      return null;
    }
  }
}
