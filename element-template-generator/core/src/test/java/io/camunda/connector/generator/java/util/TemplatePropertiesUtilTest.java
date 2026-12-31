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

import static io.camunda.connector.generator.java.annotation.TemplateProperty.BindingType.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.generator.dsl.PropertyBinding.ConfigurationTemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyBinding;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

public class TemplatePropertiesUtilTest {

  record Header(
      @TemplateProperty(binding = @PropertyBinding(type = ZEEBE_TASK_HEADER, key = "tag"))
          String tag) {}

  record Marker(
      @TemplateProperty(binding = @PropertyBinding(type = ZEEBE_USER_TASK)) String marker) {}

  record Listener(
      @TemplateProperty(
              binding = @PropertyBinding(type = ZEEBE_TASK_LISTENER, eventType = "creating"))
          String listener) {}

  @ParameterizedTest
  @ValueSource(classes = {Header.class, Marker.class, Listener.class})
  void rejectsUserTaskBindingsOnConnectors(Class<?> input) {
    for (var context :
        List.of(
            new TemplateGenerationContext.Inbound("test", Set.of()),
            new TemplateGenerationContext.Outbound("test", Set.of()))) {
      assertThatThrownBy(
              () -> TemplatePropertiesUtil.extractTemplatePropertiesFromType(input, context))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("ZEEBE_")
          .hasMessageContaining(context.getClass().getSimpleName());
    }
  }

  @io.camunda.connector.api.annotation.Configuration(
      id = "io.camunda:test-credential:1",
      version = 1,
      name = "Test Credential")
  record TestCredential(
      @TemplateProperty(
              id = "nested.clientId",
              binding = @TemplateProperty.PropertyBinding(name = "clientId"))
          String clientId) {}

  @ParameterizedTest
  @CsvSource({
    "myProperty, My property",
    "myPropertyWithCamelCase, My property with camel case",
    "myPropertyWithCamelCaseAndNumbers123, My property with camel case and numbers 123",
    "MY_UPPERCASE_PROPERTY,MY_UPPERCASE_PROPERTY"
  })
  void transformIntoLabel(String input, String expected) {
    // when
    var actual = TemplatePropertiesUtil.transformIdIntoLabel(input);

    // then
    assertThat(actual).isEqualTo(expected);
  }

  @Test
  void configurationPropertyKeepsUiIdAndUsesOutboundRuntimeBinding() {
    var properties =
        TemplatePropertiesUtil.extractConfigurationTemplatePropertiesFromType(
            TestCredential.class, new TemplateGenerationContext.Outbound("test", Set.of()));

    assertThat(properties)
        .singleElement()
        .satisfies(property -> {
          assertThat(property.getId()).isEqualTo("nested.clientId");
          assertThat(property.getBinding())
              .isEqualTo(new ConfigurationTemplateProperty("clientId"));
        });
  }

  @Test
  void configurationPropertyKeepsUiIdAndUsesInboundRuntimeBinding() {
    var properties =
        TemplatePropertiesUtil.extractConfigurationTemplatePropertiesFromType(
            TestCredential.class, new TemplateGenerationContext.Inbound("test", Set.of()));

    assertThat(properties)
        .singleElement()
        .satisfies(property -> {
          assertThat(property.getId()).isEqualTo("nested.clientId");
          assertThat(property.getBinding())
              .isEqualTo(new ConfigurationTemplateProperty("clientId"));
        });
  }
}
