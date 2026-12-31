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
package io.camunda.connector.generator.java.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Enables template generation for a Connector or standalone User Task descriptor. */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface ElementTemplate {

  /** Element template ID. Must be unique among the templates used in your project. */
  String id();

  /** Element template name. Will be displayed in Camunda Modeler as the template label. */
  String name();

  /**
   * References to the template input data classes. The element template is generated from the
   * properties of these classes, merged in declaration order. A single class may be supplied
   * without braces ({@code inputDataClass = Foo.class}).
   *
   * <p>Multiple classes let a connector compose its template model from several sources (for
   * example, a connector-scoped class plus an element-scoped class). This is purely a
   * template-generation concern: runtime semantics such as the deduplication scope are declared
   * separately on {@code @InboundConnector} ({@code deduplicationClasses}).
   */
  Class<?>[] inputDataClass() default {};

  Class<?> outputDataClass() default Void.class;

  /**
   * List of optional extension properties to be added to the element template as hidden properties.
   */
  ExtensionProperty[] extensionProperties() default {};

  /**
   * Configuration classes whose templates are embedded in the generated element template. Each
   * class must be annotated with {@code @Configuration}; its {@link TemplateProperty}-annotated
   * fields become the embedded template's properties, and its {@code id}, {@code kind}, {@code
   * version}, and {@code name} become the template's corresponding fields.
   */
  Class<?>[] configurations() default {};

  /**
   * Element template version. The version should be incremented every time the template is changed
   * to make use of the version upgrade mechanism in Camunda Modeler.
   *
   * <p>If not specified, the default value is 0.
   *
   * <p><b>NB</B>: It is recommended to specify the version explicitly for element templates used in
   * production.
   */
  long version() default 0;

  /**
   * Element template category. Will be displayed as a group label in the Camunda Modeler element
   * template selection.
   *
   * <p>If not specified, defaults to the {@code connectors} / {@code Connectors} category.
   */
  Category category() default @Category(id = "connectors", name = "Connectors");

  /**
   * Link to the documentation page for the connector. Will be used by the Camunda Modeler to
   * redirect users to the documentation page when they click on the corresponding button.
   *
   * <p>If not specified, the button will not be displayed.
   */
  String documentationRef() default "";

  /** Semantic version range */
  String engineVersion() default "";

  /**
   * Controls the root {@code entriesVisible} field. {@link EntriesVisible#DEFAULT} omits it. {@link
   * EntriesVisible#TRUE} and {@link EntriesVisible#FALSE} emit JSON booleans.
   */
  EntriesVisible entriesVisible() default EntriesVisible.DEFAULT;

  /**
   * Element template description. Will be displayed along with the connector name in Camunda
   * Modeler.
   *
   * <p>If not specified, the description will be empty.
   */
  String description() default "";

  /**
   * Keywords used by Camunda Modeler to improve connector discoverability in search. Emitted at the
   * root level of the generated element template JSON.
   */
  String[] keywords() default {};

  /**
   * Manual configuration for the connector property groups.
   *
   * <p>By default, the property groups are generated from the connector's input data class based on
   * the data provided in the {@link TemplateProperty} annotations. Group IDs and labels are
   * generated from the field names. The default property order is undefined.
   *
   * <p>Use this property to override the default behavior and provide custom labels or ordering.
   * The order of the property groups in the array defines the order in which they will be displayed
   * in Camunda Modeler.
   */
  PropertyGroup[] propertyGroups() default {};

  /**
   * Icon for the connector. Will be displayed in Camunda Modeler along with the connector name.
   * Should be a classpath resource path. The classpath resource should either be an SVG or PNG
   * image.
   *
   * <p>It is recommended to use squared SVG graphics. The icons get rendered 18x18 pixels in the
   * element on the modeling canvas, and 32x32 pixels in the properties panel.
   */
  String icon() default "";

  ConnectorElementType[] elementTypes() default {};

  /**
   * Default result variable value.
   *
   * <p>If not specified, no default variable value will be set.
   */
  String defaultResultVariable() default "";

  /**
   * Default result expression value.
   *
   * <p>If not specified, no default expression value will be set.
   */
  String defaultResultExpression() default "";

  /**
   * The template's changelog, emitted as {@code updatePaths}: what changed in each version and,
   * optionally, how to move user input to renamed bindings. Camunda Modeler shows {@link
   * UpdatePath#changes()} when users review an update to the latest version. Older Modelers ignore
   * it.
   *
   * <p>The list is append-only, oldest first. Add an entry when bumping {@link #version()} for a
   * change users should know about, with {@link UpdatePath#beforeVersion()} set to the new version.
   */
  UpdatePath[] updatePaths() default {};

  @interface Category {

    /** Element template category ID, e.g. {@code connectors}. */
    String id();

    /**
     * Human-readable element template category name displayed in Camunda Modeler, e.g. {@code
     * Connectors}.
     */
    String name();
  }

  @interface PropertyGroup {

    String id();

    String label() default "";

    String tooltip() default "";

    boolean openByDefault() default true;
  }

  /**
   * An update entry of the template's {@code updatePaths}: what changed in this template, for
   * elements on a lower version. Migrations from other templates ({@code templateId}) are not
   * supported by the annotation.
   */
  @interface UpdatePath {

    /** Applies to elements on a version below this one: usually the version of the change. */
    long beforeVersion();

    /** What changed, and what users need to check or do, as Markdown. */
    String changes() default "";

    /** Values to move from one binding to another, e.g. for a renamed property. */
    Hint[] hints() default {};

    /** Moves the value of the {@link #from()} binding to the {@link #to()} binding. */
    @interface Hint {

      Binding from();

      Binding to();

      /** Maps source values to target values. Use {@code *} as the source for any other value. */
      ValueMapping[] values() default {};
    }

    /**
     * A property binding. {@link #name()} is the binding's name, key or property, depending on the
     * {@link #type()}.
     */
    @interface Binding {

      BindingType type() default BindingType.ZEEBE_INPUT;

      String name();
    }

    enum BindingType {
      /** {@code zeebe:input}, {@code name} */
      ZEEBE_INPUT,
      /** {@code zeebe:taskHeader}, {@code key} */
      ZEEBE_TASK_HEADER,
      /** {@code zeebe:taskDefinition}, {@code property} */
      ZEEBE_TASK_DEFINITION,
      /** {@code zeebe:property}, {@code name} */
      ZEEBE_PROPERTY,
      /** {@code bpmn:Message#zeebe:subscription#property}, {@code name} */
      ZEEBE_SUBSCRIPTION_PROPERTY,
      /** {@code bpmn:Message#property}, {@code name} */
      MESSAGE_PROPERTY
    }

    @interface ValueMapping {

      String from();

      String to();
    }
  }

  @interface ExtensionProperty {
    String name();

    String value();

    TemplateProperty.PropertyCondition condition() default
        @TemplateProperty.PropertyCondition(property = "");
  }

  @interface ConnectorElementType {

    /**
     * BPMN element types the template is applicable to, e.g. "bpmn:Task".
     *
     * <p>If not specified, the default value is chosen by the underlying generator implementation.
     *
     * @see #elementType() allows to configure the resulting element type.
     */
    BpmnType[] appliesTo() default {};

    /**
     * The target element types of the template, e.g. "bpmn:ServiceTask". When template is applied,
     * the element is transformed to this type.
     *
     * <p>Multiple element types are supported. If not specified, the default value is chosen by the
     * underlying generator implementation. If another value is specified in
     * {io.camunda.connector.generator.api.GeneratorConfiguration#elementTypes()}, the value from
     * the configuration will be used.
     *
     * @see #appliesTo() allows to configure the types the template can be applied to.
     */
    BpmnType elementType();

    /**
     * If set, overrides the element template name for this element type. If not set, the value from
     * the annotation on the class level is used by default (see {@link ElementTemplate#name()}),
     * suffixed with the element type short name, e.g. "My Connector (Service Task)".
     */
    String templateNameOverride() default "";

    /**
     * If set, overrides the element template ID for this element type. If not set, the value from
     * the annotation on the class level is used by default (see {@link ElementTemplate#id()}),
     * suffixed with the element type short name, e.g. "my-connector:ServiceTask".
     */
    String templateIdOverride() default "";
  }

  /** Visibility of the default properties panel entries when the template is applied. */
  enum EntriesVisible {
    DEFAULT,
    TRUE,
    FALSE
  }
}
