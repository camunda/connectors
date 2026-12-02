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
package io.camunda.connector.e2e.agenticai.aiagent.task.provider.anthropic;

import io.camunda.connector.e2e.ElementTemplate;
import io.camunda.connector.e2e.agenticai.aiagent.task.BaseAgentTaskTest;
import java.util.function.Function;

/**
 * Base class for native Anthropic e2e tests of the AI Agent Task. Points the provider at WireMock.
 */
abstract class BaseAnthropicTaskTest extends BaseAgentTaskTest {

  private static final String MODEL = "claude-sonnet-4-6";

  @Override
  protected Function<ElementTemplate, ElementTemplate> providerConfigurer() {
    return this::configureAnthropicBackend;
  }

  private ElementTemplate configureAnthropicBackend(ElementTemplate template) {
    return template
        .property("provider.type", "anthropic")
        .property("provider.anthropic.backend.type", "custom")
        .property("provider.anthropic.backend.custom.endpoint", wireMock.getHttpBaseUrl())
        .property("provider.anthropic.backend.custom.authentication.type", "apiKey")
        .property("provider.anthropic.backend.custom.authentication.apiKey", "dummy")
        .property("provider.anthropic.model.model", MODEL);
  }
}
