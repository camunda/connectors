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
package io.camunda.connector.generator.dsl;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.camunda.connector.generator.java.annotation.BpmnType;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

@JsonPropertyOrder({
  "$schema",
  "name",
  "id",
  "description",
  "keywords",
  "documentationRef",
  "version",
  "entriesVisible",
  "category",
  "appliesTo",
  "elementType",
  "engines",
  "groups",
  "properties",
  "steps",
  "presets",
  "configurationTemplates",
  "updatePaths"
})
@JsonInclude(Include.NON_NULL)
public record ElementTemplate(
    String id,
    String name,
    long version,
    Boolean entriesVisible,
    ElementTemplateCategory category,
    String documentationRef,
    Engines engines,
    String description,
    String[] keywords,
    Set<String> appliesTo,
    ElementTypeWrapper elementType,
    List<PropertyGroup> groups,
    List<Property> properties,
    ElementTemplateIcon icon,
    List<Step> steps,
    List<Preset> presets,
    @JsonInclude(Include.NON_EMPTY) List<ConfigurationTemplate> configurationTemplates,
    @JsonInclude(Include.NON_EMPTY) List<UpdatePath> updatePaths) {

  static final String SCHEMA_FIELD_NAME = "$schema";
  static final String SCHEMA_URL =
      "https://unpkg.com/@camunda/zeebe-element-templates-json-schema/resources/schema.json";

  /** Compatibility constructor for templates predating updatePaths. */
  public ElementTemplate(
      String id,
      String name,
      long version,
      ElementTemplateCategory category,
      String documentationRef,
      Engines engines,
      String description,
      String[] keywords,
      Set<String> appliesTo,
      ElementTypeWrapper elementType,
      List<PropertyGroup> groups,
      List<Property> properties,
      ElementTemplateIcon icon,
      List<Step> steps,
      List<Preset> presets,
      List<ConfigurationTemplate> configurationTemplates) {
    this(
        id,
        name,
        version,
        category,
        documentationRef,
        engines,
        description,
        keywords,
        appliesTo,
        elementType,
        groups,
        properties,
        icon,
        steps,
        presets,
        configurationTemplates,
        List.of());
  }

  /** Compatibility constructor for templates that do not specify entriesVisible. */
  public ElementTemplate(
      String id,
      String name,
      long version,
      ElementTemplateCategory category,
      String documentationRef,
      Engines engines,
      String description,
      String[] keywords,
      Set<String> appliesTo,
      ElementTypeWrapper elementType,
      List<PropertyGroup> groups,
      List<Property> properties,
      ElementTemplateIcon icon,
      List<Step> steps,
      List<Preset> presets,
      List<ConfigurationTemplate> configurationTemplates,
      List<UpdatePath> updatePaths) {
    this(
        id,
        name,
        version,
        null,
        category,
        documentationRef,
        engines,
        description,
        keywords,
        appliesTo,
        elementType,
        groups,
        properties,
        icon,
        steps,
        presets,
        configurationTemplates,
        updatePaths);
  }

  public ElementTemplate {
    List<String> errors = new ArrayList<>();
    if (id == null) {
      errors.add("id is required");
    }
    if (name == null) {
      errors.add("name is required");
    }
    if (version < 0) {
      errors.add("version cannot be negative");
    }
    if (category == null
        || category.id() == null
        || category.id().isBlank()
        || category.name() == null
        || category.name().isBlank()) {
      errors.add("category id and name must be non-blank");
    }
    if (appliesTo == null || appliesTo.isEmpty() || appliesTo.stream().allMatch(String::isBlank)) {
      errors.add("appliesTo must be defined");
    }
    if (elementType == null || elementType.value == null || elementType.value.isBlank()) {
      errors.add("elementType must be defined");
    }
    if (groups == null) {
      errors.add("groups is required");
    }
    if (properties == null) {
      errors.add("properties is required");
    } else {
      boolean userTask =
          elementType != null && BpmnType.USER_TASK.getName().equals(elementType.value);
      validateUserTaskBindings(userTask, properties, errors);
      if (userTask) {
        properties =
            properties.stream()
                .map(p ->
                    p instanceof HiddenProperty && p.getFeel() != null
                        ? p.toBuilder().feel(null).build()
                        : p)
                .toList();
      }
      Set<String> propIdOccurrences = new HashSet<>();
      for (var property : properties) {
        if (property.id == null) {
          continue;
        }
        if (propIdOccurrences.contains(property.id)) {
          errors.add("duplicate property " + property.id);
        }
        propIdOccurrences.add(property.id);
      }
    }

    validateUpdatePaths(version, updatePaths, errors);

    if (!errors.isEmpty()) {
      throw new IllegalArgumentException(String.join(", ", errors));
    }
    if (icon != null && !icon.contents().matches("^(data):.*")) {
      throw new IllegalArgumentException("icon contents must be base64 encoded");
    }
    if (configurationTemplates == null) {
      configurationTemplates = List.of();
    }
    updatePaths = updatePaths == null ? List.of() : List.copyOf(updatePaths);
  }

  private static void validateUserTaskBindings(
      boolean userTask, List<Property> properties, List<String> errors) {
    int markerCount = 0;
    boolean hasListeners = false;
    for (var property : properties) {
      var binding = property.getBinding();
      if (binding instanceof PropertyBinding.ZeebeUserTask) {
        markerCount++;
      } else if (binding instanceof PropertyBinding.ZeebeTaskListener) {
        hasListeners = true;
        var generated = property.getGeneratedValue();
        if (generated != null && !"uuid".equals(generated.type())) {
          errors.add("zeebe:taskListener generatedValue type must be uuid");
        } else if (generated == null
            && (!(property.getValue() instanceof String jobType) || jobType.isBlank())) {
          errors.add("zeebe:taskListener requires a job type or generatedValue");
        }
      } else {
        if (userTask && binding instanceof PropertyBinding.ZeebeTaskDefinition) {
          errors.add("UserTask templates cannot use zeebe:taskDefinition bindings");
        }
        continue;
      }
      if (!(property instanceof HiddenProperty)) {
        errors.add(binding.type() + " requires a Hidden property");
      }
      if (Boolean.TRUE.equals(property.isOptional())) {
        errors.add(binding.type() + " does not support optional=true");
      }
    }
    if (!userTask && (markerCount > 0 || hasListeners)) {
      errors.add("UserTask markers and task listeners require bpmn:UserTask");
    }
    if (markerCount > 1) {
      errors.add("Only one zeebe:userTask marker is allowed");
    }
    if (hasListeners && markerCount == 0) {
      errors.add("Task listeners require an explicit zeebe:userTask marker");
    }
  }

  /**
   * Checks the {@code updatePaths} rules that the JSON schema cannot express: an update path
   * ({@code beforeVersion}) must not point beyond this template's version, and update paths are
   * listed oldest first, without duplicates.
   */
  private static void validateUpdatePaths(
      long version, List<UpdatePath> updatePaths, List<String> errors) {
    if (updatePaths == null) {
      return;
    }
    long previous = 0;
    for (var path : updatePaths) {
      if (path.beforeVersion() == null) {
        continue;
      }
      long beforeVersion = path.beforeVersion();
      if (beforeVersion > version) {
        errors.add(
            "update path beforeVersion "
                + beforeVersion
                + " must not exceed the template version "
                + version);
      }
      if (beforeVersion <= previous) {
        errors.add(
            "update paths must be listed oldest first with distinct beforeVersion values, but "
                + beforeVersion
                + " follows "
                + previous);
      }
      previous = beforeVersion;
    }
  }

  @JsonIgnore
  public boolean isUserTask() {
    return elementType != null && BpmnType.USER_TASK.getName().equals(elementType.value);
  }

  public static ElementTemplateBuilder builderForOutbound() {
    return ElementTemplateBuilder.createOutbound();
  }

  public static ElementTemplateBuilder builderForInbound() {
    return ElementTemplateBuilder.createInbound();
  }

  @JsonProperty(SCHEMA_FIELD_NAME)
  public String schema() {
    return SCHEMA_URL;
  }

  @JsonInclude(Include.NON_NULL)
  public record ElementTypeWrapper(
      String value, String eventDefinition, @JsonIgnore BpmnType originalType) {

    /**
     * {@link BpmnType}s whose generated {@code eventDefinition} is non-null. Note this is
     * deliberately not {@link BpmnType#isMessage()}: {@code RECEIVE_TASK.isMessage()} is {@code
     * true}, but a receive task has no {@code eventDefinition} of its own, so it must be excluded
     * here too -- {@link #from(BpmnType)} and {@link #resolveType()} both consult this set so they
     * can never disagree on which types carry one.
     */
    private static final Set<BpmnType> TYPES_WITH_EVENT_DEFINITION =
        Set.of(
            BpmnType.INTERMEDIATE_CATCH_EVENT,
            BpmnType.INTERMEDIATE_THROW_EVENT,
            BpmnType.MESSAGE_START_EVENT,
            BpmnType.MESSAGE_END_EVENT,
            BpmnType.BOUNDARY_EVENT);

    private static final String MESSAGE_EVENT_DEFINITION = "bpmn:MessageEventDefinition";

    public static ElementTypeWrapper from(BpmnType value) {
      return new ElementTypeWrapper(value.getName(), eventDefinitionFor(value), value);
    }

    private static String eventDefinitionFor(BpmnType candidate) {
      return TYPES_WITH_EVENT_DEFINITION.contains(candidate) ? MESSAGE_EVENT_DEFINITION : null;
    }

    /**
     * Returns the {@link BpmnType} this wrapper was built from. Falls back to reconstructing it
     * from {@code value} and {@code eventDefinition} when {@code originalType} is unavailable, e.g.
     * for a wrapper deserialized from JSON, where {@code originalType} is {@code @JsonIgnore}d.
     *
     * <p>Matches each candidate's exact expected {@code eventDefinition} value (via the same {@link
     * #eventDefinitionFor(BpmnType)} used by {@link #from(BpmnType)}), not merely whether one is
     * present -- so a serialized wrapper carrying an event definition this generator never produces
     * (e.g. a hand-authored {@code bpmn:TimerEventDefinition} on a start event) is left unresolved
     * instead of being silently reinterpreted as a message event.
     */
    public BpmnType resolveType() {
      if (originalType != null) {
        return originalType;
      }
      for (var candidate : BpmnType.values()) {
        if (candidate.getName().equals(value)
            && Objects.equals(eventDefinitionFor(candidate), eventDefinition)) {
          return candidate;
        }
      }
      return null;
    }
  }
}
