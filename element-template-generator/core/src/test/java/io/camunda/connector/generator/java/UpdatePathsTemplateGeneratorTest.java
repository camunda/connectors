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
package io.camunda.connector.generator.java;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.api.annotation.OutboundConnector;
import io.camunda.connector.api.outbound.OutboundConnectorContext;
import io.camunda.connector.api.outbound.OutboundConnectorFunction;
import io.camunda.connector.generator.api.GeneratorConfiguration;
import io.camunda.connector.generator.api.GeneratorConfiguration.ConnectorMode;
import io.camunda.connector.generator.dsl.PropertyBinding.ZeebeInput;
import io.camunda.connector.generator.dsl.PropertyBinding.ZeebeTaskHeader;
import io.camunda.connector.generator.dsl.UpdatePath;
import io.camunda.connector.generator.java.annotation.ElementTemplate;
import io.camunda.connector.generator.java.annotation.ElementTemplate.UpdatePath.Binding;
import io.camunda.connector.generator.java.annotation.ElementTemplate.UpdatePath.BindingType;
import io.camunda.connector.generator.java.annotation.ElementTemplate.UpdatePath.Hint;
import io.camunda.connector.generator.java.annotation.ElementTemplate.UpdatePath.ValueMapping;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.json.ElementTemplateModule;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;

class UpdatePathsTemplateGeneratorTest {

  private final ClassBasedTemplateGenerator generator = new ClassBasedTemplateGenerator();
  private final ObjectMapper objectMapper =
      new ObjectMapper().registerModule(new ElementTemplateModule());

  record Input(@TemplateProperty(label = "Endpoint") String endpoint) {}

  abstract static class NoOpFunction implements OutboundConnectorFunction {
    @Override
    public Object execute(OutboundConnectorContext context) {
      return null;
    }
  }

  @OutboundConnector(name = "Plain", type = "test:plain")
  @ElementTemplate(id = "test.plain", name = "Plain", version = 3, inputDataClass = Input.class)
  static class WithoutUpdatePaths extends NoOpFunction {}

  @OutboundConnector(name = "Changelog", type = "test:changelog")
  @ElementTemplate(
      id = "test.changelog",
      name = "Changelog",
      version = 3,
      inputDataClass = Input.class,
      updatePaths = {
        @ElementTemplate.UpdatePath(
            templateId = "test.legacy",
            message = "Migration to the new connector is available.",
            changes = "- URL is now called endpoint."),
        @ElementTemplate.UpdatePath(
            beforeVersion = 2,
            changes = "- Timeout is now called request timeout.",
            hints = {
              @Hint(from = @Binding(name = "url"), to = @Binding(name = "endpoint")),
              @Hint(
                  from = @Binding(type = BindingType.ZEEBE_TASK_HEADER, name = "method"),
                  to = @Binding(type = BindingType.ZEEBE_TASK_HEADER, name = "method"),
                  values = {
                    @ValueMapping(from = "GET", to = "get"),
                    @ValueMapping(from = "*", to = "post")
                  })
            }),
        @ElementTemplate.UpdatePath(
            beforeVersion = 3,
            changes =
                """
                Fixes documents being dropped.

                Update and redeploy your process.
                """)
      })
  static class WithUpdatePaths extends NoOpFunction {}

  @Test
  void updatePaths_omittedWhenNotDeclared() throws Exception {
    var template = generator.generate(WithoutUpdatePaths.class).getFirst();

    assertThat(template.updatePaths()).isEmpty();
    assertThat(objectMapper.valueToTree(template).has("updatePaths")).isFalse();
  }

  @Test
  void updatePaths_mappedFromAnnotation() {
    var template = generator.generate(WithUpdatePaths.class).getFirst();

    assertThat(template.updatePaths())
        .containsExactly(
            UpdatePath.migration(
                "test.legacy",
                "Migration to the new connector is available.",
                "- URL is now called endpoint.",
                List.of()),
            UpdatePath.update(
                2,
                "- Timeout is now called request timeout.",
                List.of(
                    new UpdatePath.Hint(new ZeebeInput("url"), new ZeebeInput("endpoint"), null),
                    new UpdatePath.Hint(
                        new ZeebeTaskHeader("method"),
                        new ZeebeTaskHeader("method"),
                        Map.of("GET", "get", "*", "post")))),
            UpdatePath.update(
                3, "Fixes documents being dropped.\n\nUpdate and redeploy your process.", null));
  }

  @Test
  void updatePaths_serializedPerSchema() throws Exception {
    var template = generator.generate(WithUpdatePaths.class).getFirst();

    var json =
        objectMapper.writeValueAsString(objectMapper.valueToTree(template).get("updatePaths"));

    JSONAssert.assertEquals(
        """
        [
          {
            "templateId": "test.legacy",
            "message": "Migration to the new connector is available.",
            "changes": "- URL is now called endpoint."
          },
          {
            "beforeVersion": 2,
            "changes": "- Timeout is now called request timeout.",
            "hints": [
              {
                "from": { "type": "zeebe:input", "name": "url" },
                "to": { "type": "zeebe:input", "name": "endpoint" }
              },
              {
                "from": { "type": "zeebe:taskHeader", "key": "method" },
                "to": { "type": "zeebe:taskHeader", "key": "method" },
                "values": { "GET": "get", "*": "post" }
              }
            ]
          },
          {
            "beforeVersion": 3,
            "changes": "Fixes documents being dropped.\\n\\nUpdate and redeploy your process."
          }
        ]
        """,
        json,
        JSONCompareMode.STRICT);
  }

  @Test
  void updatePaths_emittedAfterTemplateContent() throws Exception {
    var template = generator.generate(WithUpdatePaths.class).getFirst();

    var fieldNames = objectMapper.valueToTree(template).fieldNames();
    var names = new java.util.ArrayList<String>();
    fieldNames.forEachRemaining(names::add);

    assertThat(names).containsSubsequence("properties", "updatePaths");
  }

  @Test
  void updatePaths_carriedIntoHybridTemplate() {
    var template =
        generator
            .generate(
                WithUpdatePaths.class,
                new GeneratorConfiguration(ConnectorMode.HYBRID, null, null, null, null, Map.of()))
            .getFirst();

    assertThat(template.id()).isNotEqualTo("test.changelog");
    assertThat(template.updatePaths()).hasSize(3);
  }

  @OutboundConnector(name = "Ahead", type = "test:ahead")
  @ElementTemplate(
      id = "test.ahead",
      name = "Ahead",
      version = 2,
      inputDataClass = Input.class,
      updatePaths = @ElementTemplate.UpdatePath(beforeVersion = 3, changes = "Too new."))
  static class BeforeVersionAboveTemplateVersion extends NoOpFunction {}

  @Test
  void updatePaths_rejectBeforeVersionAboveTemplateVersion() {
    assertThatThrownBy(() -> generator.generate(BeforeVersionAboveTemplateVersion.class))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("beforeVersion 3 must not exceed the template version 2");
  }

  @OutboundConnector(name = "Unordered", type = "test:unordered")
  @ElementTemplate(
      id = "test.unordered",
      name = "Unordered",
      version = 3,
      inputDataClass = Input.class,
      updatePaths = {
        @ElementTemplate.UpdatePath(beforeVersion = 3, changes = "Newer."),
        @ElementTemplate.UpdatePath(beforeVersion = 2, changes = "Older.")
      })
  static class UnorderedUpdatePaths extends NoOpFunction {}

  @Test
  void updatePaths_rejectNewestFirst() {
    assertThatThrownBy(() -> generator.generate(UnorderedUpdatePaths.class))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("oldest first");
  }

  @OutboundConnector(name = "Unidentified", type = "test:unidentified")
  @ElementTemplate(
      id = "test.unidentified",
      name = "Unidentified",
      version = 3,
      inputDataClass = Input.class,
      updatePaths = @ElementTemplate.UpdatePath(changes = "Which one?"))
  static class UnidentifiedUpdatePath extends NoOpFunction {}

  @Test
  void updatePaths_requireBeforeVersionOrTemplateId() {
    assertThatThrownBy(() -> generator.generate(UnidentifiedUpdatePath.class))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("exactly one of beforeVersion or templateId");
  }

  @Test
  void updatePath_rejectsMessageOnUpdate() {
    assertThatThrownBy(() -> new UpdatePath(2L, null, "Offer", "Changes", null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("message is only allowed on a migration");
  }

  @Test
  void updatePath_rejectsBothIdentifiers() {
    assertThatThrownBy(() -> new UpdatePath(2L, "test.legacy", null, "Changes", null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("exactly one of beforeVersion or templateId");
  }
}
