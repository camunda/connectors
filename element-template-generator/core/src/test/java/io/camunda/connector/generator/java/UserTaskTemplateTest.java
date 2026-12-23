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

import static io.camunda.connector.generator.java.annotation.BpmnType.*;
import static io.camunda.connector.generator.java.annotation.TemplateProperty.BindingType.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion.VersionFlag;
import io.camunda.connector.generator.BaseTest;
import io.camunda.connector.generator.api.GeneratorConfiguration;
import io.camunda.connector.generator.api.GeneratorConfiguration.ConnectorElementType;
import io.camunda.connector.generator.api.GeneratorConfiguration.ConnectorMode;
import io.camunda.connector.generator.dsl.DropdownProperty;
import io.camunda.connector.generator.dsl.DropdownProperty.DropdownChoice;
import io.camunda.connector.generator.dsl.NumberProperty;
import io.camunda.connector.generator.dsl.Property;
import io.camunda.connector.generator.dsl.PropertyBinding.*;
import io.camunda.connector.generator.dsl.PropertyCondition;
import io.camunda.connector.generator.java.annotation.ElementTemplate;
import io.camunda.connector.generator.java.annotation.FeelMode;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyBinding;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyType;
import io.camunda.connector.generator.java.json.ElementTemplateModule;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.skyscreamer.jsonassert.JSONAssert;

class UserTaskTemplateTest extends BaseTest {

  private static final String SCHEMA_VERSION = "0.47.0";

  private static final String SCHEMA_URL =
      "https://unpkg.com/@camunda/zeebe-element-templates-json-schema@"
          + SCHEMA_VERSION
          + "/resources/schema.json";

  private final ClassBasedTemplateGenerator generator = new ClassBasedTemplateGenerator();

  private final ObjectMapper mapper =
      ConnectorsObjectMapperSupplier.getCopy().registerModule(new ElementTemplateModule());

  private JsonSchema loadSchema() {
    try (HttpClient client =
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(10))
            .build()) {
      HttpRequest request =
          HttpRequest.newBuilder(URI.create(SCHEMA_URL))
              .timeout(Duration.ofSeconds(20))
              .GET()
              .build();
      HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() / 100 != 2) {
        throw new IllegalStateException(
            "Failed to fetch element-template schema from "
                + SCHEMA_URL
                + ": HTTP "
                + response.statusCode());
      }
      var schemaNode = mapper.readTree(response.body());
      return JsonSchemaFactory.getInstance(VersionFlag.V7).getSchema(schemaNode);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new RuntimeException("Interrupted while fetching element-template schema", e);
    } catch (IOException e) {
      throw new RuntimeException("Failed to load element-template schema from " + SCHEMA_URL, e);
    }
  }

  record Inputs(
      @TemplateProperty(
              group = "details",
              type = PropertyType.Dropdown,
              defaultValue = "short",
              choices = {
                @TemplateProperty.DropdownPropertyChoice(label = "Short", value = "short"),
                @TemplateProperty.DropdownPropertyChoice(label = "Detailed", value = "detailed")
              })
          String format,
      @TemplateProperty(
              group = "details",
              type = PropertyType.Text,
              feel = FeelMode.required,
              defaultValue = "=description",
              binding = @PropertyBinding(name = "text"),
              condition =
                  @TemplateProperty.PropertyCondition(property = "format", equals = "detailed"),
              constraints = @TemplateProperty.PropertyConstraints(notEmpty = true))
          String notes,
      @TemplateProperty(
              group = "details",
              defaultValue = "3",
              defaultValueType = TemplateProperty.DefaultValueType.Number)
          Integer count,
      @TemplateProperty(
              group = "options",
              optional = true,
              binding = @PropertyBinding(type = ZEEBE_TASK_HEADER, key = "tag"))
          String tag) {}

  record Execution(
      @TemplateProperty(
              type = PropertyType.Hidden,
              binding = @PropertyBinding(type = ZEEBE_USER_TASK))
          String execution,
      @TemplateProperty(
              type = PropertyType.Hidden,
              defaultValue = "on-creating",
              binding = @PropertyBinding(type = ZEEBE_TASK_LISTENER, eventType = "creating"))
          String creating,
      @TemplateProperty(
              type = PropertyType.Hidden,
              defaultValue = "on-assigning",
              binding = @PropertyBinding(type = ZEEBE_TASK_LISTENER, eventType = "assigning"))
          String assigning,
      @TemplateProperty(
              type = PropertyType.Hidden,
              defaultValue = "on-updating",
              binding = @PropertyBinding(type = ZEEBE_TASK_LISTENER, eventType = "updating"))
          String updating,
      @TemplateProperty(
              type = PropertyType.Hidden,
              defaultValue = "on-completing",
              binding = @PropertyBinding(type = ZEEBE_TASK_LISTENER, eventType = "completing"))
          String completing,
      @TemplateProperty(
              type = PropertyType.Hidden,
              defaultValue = "on-canceling",
              binding = @PropertyBinding(type = ZEEBE_TASK_LISTENER, eventType = "canceling"))
          String canceling) {}

  @ElementTemplate(
      id = "example.task",
      name = "Example task",
      version = 1,
      entriesVisible = ElementTemplate.EntriesVisible.FALSE,
      elementTypes =
          @ElementTemplate.ConnectorElementType(appliesTo = TASK, elementType = USER_TASK),
      propertyGroups = {
        @ElementTemplate.PropertyGroup(id = "details", label = "Details"),
        @ElementTemplate.PropertyGroup(id = "options", label = "Options")
      },
      inputDataClass = {Inputs.class, JobWorkerHeader.class})
  static class JobWorkerTask {}

  record JobWorkerHeader(
      @TemplateProperty(
              group = "options",
              type = PropertyType.Hidden,
              defaultValue = "manual",
              binding = @PropertyBinding(type = ZEEBE_TASK_HEADER, key = "task-mode"))
          String mode) {}

  @ElementTemplate(
      id = "example.task",
      name = "Example task",
      version = 2,
      entriesVisible = ElementTemplate.EntriesVisible.FALSE,
      elementTypes =
          @ElementTemplate.ConnectorElementType(appliesTo = TASK, elementType = USER_TASK),
      propertyGroups = {
        @ElementTemplate.PropertyGroup(id = "details", label = "Details"),
        @ElementTemplate.PropertyGroup(id = "options", label = "Options")
      },
      inputDataClass = {Inputs.class, ManagedHeader.class, Execution.class})
  static class ManagedTask {}

  record ManagedHeader(
      @TemplateProperty(
              group = "options",
              type = PropertyType.Hidden,
              defaultValue = "managed",
              binding = @PropertyBinding(type = ZEEBE_TASK_HEADER, key = "task-mode"))
          String mode) {}

  @ParameterizedTest
  @ValueSource(classes = {JobWorkerTask.class, ManagedTask.class})
  void matchesElementTemplateSchema(Class<?> descriptor) {
    var template = generator.generate(descriptor).getFirst();
    var json = mapper.valueToTree(template);
    assertThat(loadSchema().validate(json)).isEmpty();
  }

  @Test
  void jobWorkerTaskContainsOnlyDeclaredInputsAndHeaders() {
    var template = generator.generate(JobWorkerTask.class).getFirst();
    assertThat(template.version()).isEqualTo(1);
    assertThat(template.properties())
        .extracting(Property::getBinding)
        .containsExactly(
            new ZeebeInput("format"),
            new ZeebeInput("text"),
            new ZeebeInput("count"),
            new ZeebeTaskHeader("tag"),
            new ZeebeTaskHeader("task-mode"));
    assertThat(getPropertyById("mode", template).getValue()).isEqualTo("manual");
  }

  @Test
  void managedTaskUsesExplicitMarkerAndListenerJobTypes() {
    var template = generator.generate(ManagedTask.class).getFirst();
    assertThat(template.version()).isEqualTo(2);
    assertThat(template.properties())
        .extracting(Property::getId)
        .containsExactly(
            "execution",
            "creating",
            "assigning",
            "updating",
            "completing",
            "canceling",
            "format",
            "notes",
            "count",
            "tag",
            "mode");
    assertThat(getPropertyById("execution", template).getBinding()).isEqualTo(new ZeebeUserTask());
    assertThat(getPropertyById("mode", template).getValue()).isEqualTo("managed");
    for (var event : List.of("creating", "assigning", "updating", "completing", "canceling")) {
      var listener = getPropertyById(event, template);
      assertThat(listener.getBinding()).isEqualTo(new ZeebeTaskListener(event));
      assertThat(listener.getValue()).isEqualTo("on-" + event);
    }
    assertThat(template.properties()).noneMatch(p -> p.getBinding() instanceof ZeebeTaskDefinition);
  }

  @ParameterizedTest
  @ValueSource(classes = {JobWorkerTask.class, ManagedTask.class})
  void mapsSharedInputsAndNumericDefaults(Class<?> descriptor) {
    var template = generator.generate(descriptor).getFirst();
    assertThat(template.id()).isEqualTo("example.task");
    assertThat(template.name()).isEqualTo("Example task");
    assertThat(template.appliesTo()).containsExactly(TASK.getName());
    assertThat(template.elementType().value()).isEqualTo(USER_TASK.getName());
    checkPropertyGroups(
        List.of(Map.entry("details", "Details"), Map.entry("options", "Options")), template, true);
    var format = (DropdownProperty) getPropertyById("format", template);
    assertThat(format.getBinding()).isEqualTo(new ZeebeInput("format"));
    assertThat(format.getValue()).isEqualTo("short");
    assertThat(format.getChoices())
        .containsExactly(
            new DropdownChoice("Short", "short"), new DropdownChoice("Detailed", "detailed"));
    var notes = getPropertyById("notes", template);
    assertThat(notes.getBinding()).isEqualTo(new ZeebeInput("text"));
    assertThat(notes.getType()).isEqualTo("Text");
    assertThat(notes.getFeel()).isEqualTo(FeelMode.required);
    assertThat(notes.getValue()).isEqualTo("=description");
    assertThat(notes.getCondition()).isEqualTo(new PropertyCondition.Equals("format", "detailed"));
    assertThat(notes.getConstraints().notEmpty()).isTrue();
    var count = getPropertyById("count", template);
    assertThat(count.getBinding()).isEqualTo(new ZeebeInput("count"));
    assertThat(count).isInstanceOf(NumberProperty.class);
    assertThat(count.getValue()).isEqualTo(3);
    assertThat(count.getFeel()).isEqualTo(FeelMode.staticFeel);
  }

  @Test
  void serializesManagedTaskMarkerAndListeners() throws Exception {
    var template = generator.generate(ManagedTask.class).getFirst();
    var marker = mapper.valueToTree(getPropertyById("execution", template));
    assertThat(marker.path("type").asText()).isEqualTo("Hidden");
    assertThat(marker.has("value")).isFalse();
    assertThat(marker.has("feel")).isFalse();
    JSONAssert.assertEquals(
        """
        {"type":"zeebe:userTask"}
        """,
        marker.path("binding").toString(),
        true);

    for (var event : List.of("creating", "assigning", "updating", "completing", "canceling")) {
      var listener = mapper.valueToTree(getPropertyById(event, template));
      assertThat(listener.path("type").asText()).isEqualTo("Hidden");
      assertThat(listener.path("value").asText()).isEqualTo("on-" + event);
      assertThat(listener.has("feel")).isFalse();
      JSONAssert.assertEquals(
          """
          {"type":"zeebe:taskListener","eventType":"%s"}
          """
              .formatted(event),
          listener.path("binding").toString(),
          true);
    }
  }

  @ParameterizedTest
  @ValueSource(classes = {JobWorkerTask.class, ManagedTask.class})
  void serializesTaskHeadersWithoutConnectorDefaults(Class<?> descriptor) throws Exception {
    var template = generator.generate(descriptor).getFirst();
    var tag = mapper.valueToTree(getPropertyById("tag", template));
    assertThat(tag.path("optional").asBoolean()).isTrue();
    assertThat(tag.path("feel").asText()).isEqualTo("optional");
    JSONAssert.assertEquals(
        """
        {"type":"zeebe:taskHeader","key":"tag"}
        """,
        tag.path("binding").toString(),
        true);
    var mode = mapper.valueToTree(getPropertyById("mode", template));
    assertThat(mode.path("type").asText()).isEqualTo("Hidden");
    assertThat(mode.has("feel")).isFalse();
    JSONAssert.assertEquals(
        """
        {"type":"zeebe:taskHeader","key":"task-mode"}
        """,
        mode.path("binding").toString(),
        true);

    var properties = mapper.valueToTree(template).path("properties");
    assertThat(properties.size()).isEqualTo(template.properties().size());
    for (var property : properties) {
      assertThat(property.at("/binding/type").asText()).isNotEqualTo("zeebe:taskDefinition");
    }
  }

  @ElementTemplate(
      id = "default",
      name = "Default",
      elementTypes = @ElementTemplate.ConnectorElementType(elementType = USER_TASK))
  static class MinimalTask {}

  @Test
  void defaultsToTaskUnlessApplicabilityIsSpecified() {
    var template = generator.generate(MinimalTask.class).getFirst();
    assertThat(template.appliesTo()).containsExactly(TASK.getName());

    var target = new ConnectorElementType(Set.of(USER_TASK), USER_TASK, "Custom", "custom");
    var config =
        new GeneratorConfiguration(
            ConnectorMode.NORMAL, null, null, null, Set.of(target), Map.of());
    var custom = generator.generate(MinimalTask.class, config).getFirst();
    assertThat(custom.appliesTo()).containsExactly(USER_TASK.getName());
    assertThat(custom.name()).isEqualTo("Custom");
    assertThat(custom.id()).isEqualTo("custom");
  }

  @ElementTemplate(
      id = "missing-key",
      name = "Missing key",
      inputDataClass = MissingHeaderKey.class,
      elementTypes = @ElementTemplate.ConnectorElementType(elementType = USER_TASK))
  record MissingHeaderKey(
      @TemplateProperty(binding = @PropertyBinding(type = ZEEBE_TASK_HEADER, name = "alias"))
          String tag) {}

  @ElementTemplate(
      id = "blank-key",
      name = "Blank key",
      inputDataClass = BlankHeaderKey.class,
      elementTypes = @ElementTemplate.ConnectorElementType(elementType = USER_TASK))
  record BlankHeaderKey(
      @TemplateProperty(binding = @PropertyBinding(type = ZEEBE_TASK_HEADER, key = "   "))
          String tag) {}

  @ParameterizedTest
  @ValueSource(classes = {MissingHeaderKey.class, BlankHeaderKey.class})
  void rejectsMissingOrBlankTaskHeaderKeys(Class<?> descriptor) {
    assertThatThrownBy(() -> generator.generate(descriptor))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("ZEEBE_TASK_HEADER")
        .hasMessageContaining("key");
  }

  record Tags(
      @TemplateProperty(binding = @PropertyBinding(type = ZEEBE_TASK_HEADER, key = "task-tag"))
          String tag,
      String title) {}

  @ElementTemplate(
      id = "nested",
      name = "Nested",
      inputDataClass = NestedTask.class,
      elementTypes =
          @ElementTemplate.ConnectorElementType(appliesTo = USER_TASK, elementType = USER_TASK))
  record NestedTask(
      Tags options,
      @TemplateProperty(binding = @PropertyBinding(type = ZEEBE_TASK_HEADER, key = "metadata"))
          Tags details) {}

  @Test
  void nestedHeaderPreservesExplicitKey() {
    var template = generator.generate(NestedTask.class).getFirst();
    assertThat(template.appliesTo()).containsExactly(USER_TASK.getName());
    assertThat(getPropertyById("details", template).getBinding())
        .isEqualTo(new ZeebeTaskHeader("metadata"));
    assertThat(getPropertyById("options.tag", template).getBinding())
        .isEqualTo(new ZeebeTaskHeader("task-tag"));
    assertThat(getPropertyById("options.title", template).getBinding())
        .isEqualTo(new ZeebeInput("options.title"));
  }

  @ElementTemplate(
      id = "marker",
      name = "Marker",
      inputDataClass = TaskWithVisibleMarker.class,
      elementTypes = @ElementTemplate.ConnectorElementType(elementType = USER_TASK))
  record TaskWithVisibleMarker(
      @TemplateProperty(binding = @PropertyBinding(type = ZEEBE_USER_TASK)) String marker) {}

  @ElementTemplate(
      id = "listener",
      name = "Listener",
      inputDataClass = TaskWithVisibleListener.class,
      elementTypes = @ElementTemplate.ConnectorElementType(elementType = USER_TASK))
  record TaskWithVisibleListener(
      @TemplateProperty(
              type = PropertyType.Hidden,
              binding = @PropertyBinding(type = ZEEBE_USER_TASK))
          String marker,
      @TemplateProperty(
              defaultValue = "on-create",
              binding = @PropertyBinding(type = ZEEBE_TASK_LISTENER, eventType = "creating"))
          String listener) {}

  @ElementTemplate(
      id = "nested-marker",
      name = "Nested marker",
      inputDataClass = TaskWithNestedMarker.class,
      elementTypes = @ElementTemplate.ConnectorElementType(elementType = USER_TASK))
  record TaskWithNestedMarker(
      @TemplateProperty(binding = @PropertyBinding(type = ZEEBE_USER_TASK)) Tags marker) {}

  @ParameterizedTest
  @ValueSource(
      classes = {
        TaskWithVisibleMarker.class,
        TaskWithVisibleListener.class,
        TaskWithNestedMarker.class
      })
  void rejectsVisibleExecutionProperties(Class<?> descriptor) {
    assertThatThrownBy(() -> generator.generate(descriptor))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Hidden");
  }

  @ElementTemplate(
      id = "visible",
      name = "Visible",
      version = 2,
      updatePaths = @ElementTemplate.UpdatePath(beforeVersion = 2, changes = "Added inputs"),
      inputDataClass = NumericInputs.class,
      entriesVisible = ElementTemplate.EntriesVisible.TRUE,
      elementTypes =
          @ElementTemplate.ConnectorElementType(appliesTo = TASK, elementType = USER_TASK))
  static class VisibleTask {}

  record NumericInputs(
      int quantity,
      @TemplateProperty(
              defaultValue = "1.5",
              defaultValueType = TemplateProperty.DefaultValueType.Number)
          Double weight) {}

  @Test
  void mapsPrimitiveAndBoxedNumbers() {
    var template = generator.generate(VisibleTask.class).getFirst();
    assertThat(getPropertyById("quantity", template)).isInstanceOf(NumberProperty.class);
    var weight = getPropertyById("weight", template);
    assertThat(weight).isInstanceOf(NumberProperty.class);
    assertThat(weight.getValue()).isEqualTo(1.5);
  }

  @Test
  void omitsConnectorProperties() {
    var template = generator.generate(MinimalTask.class).getFirst();
    assertThat(template.properties()).isEmpty();
    assertThat(template.groups()).isEmpty();
    assertThat(mapper.valueToTree(template).get("properties").isEmpty()).isTrue();
  }

  @Test
  void serializesEntriesVisibleOnlyWhenExplicitlySet() {
    var defaults = generator.generate(MinimalTask.class).getFirst();
    var visible = generator.generate(VisibleTask.class).getFirst();
    var hidden = generator.generate(JobWorkerTask.class).getFirst();
    assertThat(mapper.valueToTree(defaults).has("entriesVisible")).isFalse();
    assertThat(mapper.valueToTree(visible).get("entriesVisible")).isEqualTo(BooleanNode.TRUE);
    assertThat(mapper.valueToTree(visible).at("/updatePaths/0/changes").asText())
        .isEqualTo("Added inputs");
    assertThat(mapper.valueToTree(hidden).get("entriesVisible")).isEqualTo(BooleanNode.FALSE);
  }

  @Test
  void rejectsHybridMode() {
    var config =
        new GeneratorConfiguration(ConnectorMode.HYBRID, null, null, null, Set.of(), Map.of());
    assertThatThrownBy(() -> generator.generate(MinimalTask.class, config))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Hybrid mode");
  }

  @Test
  void rejectsUnsupportedAndMixedElementTypes() {
    var service = new ConnectorElementType(Set.of(TASK), SERVICE_TASK, null, null);
    var user = new ConnectorElementType(Set.of(TASK), USER_TASK, null, null);
    for (var targets : List.of(Set.of(service), Set.of(service, user))) {
      var config =
          new GeneratorConfiguration(ConnectorMode.NORMAL, null, null, null, targets, Map.of());
      assertThatThrownBy(() -> generator.generate(MinimalTask.class, config))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("UserTask");
    }
  }
}
