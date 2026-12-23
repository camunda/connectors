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

import static java.lang.Integer.MAX_VALUE;
import static java.lang.Integer.MIN_VALUE;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * This annotation can be used to customize the generated element template for a property.
 *
 * <p>By default, the generator will create a property for each field of the class and use the field
 * name as the property ID. Label will also be derived from the field name. The type of the property
 * will be determined based on the field type.
 *
 * <p>This annotation can be used to customize the generated element template for a property and
 * apply custom labels, descriptions, conditions, or even override the property type.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
public @interface TemplateProperty {
  boolean OPTIONAL_DEFAULT = false;

  /** Custom property ID that can be referenced in conditions */
  String id() default "";

  /** Custom label of the property */
  String label() default "";

  /** Selects the Zeebe binding and its parameters. Defaults to the context-specific binding. */
  PropertyBinding binding() default @PropertyBinding;

  /** Description of the property */
  String description() default "";

  /** Whether the property should be marked as optional in the element template */
  boolean optional() default OPTIONAL_DEFAULT;

  /**
   * Overrides the property type. By default, the generator will use the field type to determine the
   * property type. Most primitive fields will be mapped to String properties by default.
   *
   * <p>If you use the {@link PropertyType#Dropdown} type, you can also specify the choices for the
   * dropdown using the {@link #choices()} property.
   */
  PropertyType type() default PropertyType.Unknown;

  /**
   * If the property type is set to {@link PropertyType#Dropdown}, you can use this property to
   * specify the choices for the dropdown. Otherwise, this property will be ignored.
   */
  DropdownPropertyChoice[] choices() default {};

  /**
   * For string and text fields, FEEL defaults to optional on outbound Connectors and User Tasks and
   * disabled on inbound Connectors. Number and Boolean properties default to static FEEL. Hidden
   * User Task properties omit FEEL metadata.
   */
  FeelMode feel() default FeelMode.system_default;

  /** Default value for the property */
  String defaultValue() default "";

  /**
   * JSON type of the default value. Numeric defaults for outbound Connectors and User Tasks require
   * a numeric Java type with a String constructor, such as Integer.
   */
  DefaultValueType defaultValueType() default DefaultValueType.String;

  String exampleValue() default "";

  /**
   * Group ID for the property.
   *
   * <p>Use {@link ElementTemplate#propertyGroups()} to override group labels or ordering.
   */
  String group() default "";

  /**
   * Condition for the property. Conditions can reference other properties to decide whether the
   * property should be rendered by the Modeler. This field can either be an 'Equals' condition or a
   * 'One of' condition.
   *
   * <p>It is recommended to explicitly define custom IDs for properties that are used in
   * conditions.
   */
  PropertyCondition condition() default @PropertyCondition(property = "");

  /**
   * Sealed-hierarchy subtypes to leave out of this field's discriminator dropdown. Applies only to
   * the annotated usage, unlike {@link TemplateSubType#ignore()}, which removes a subtype from
   * every template that maps its hierarchy. Use it when a shared sealed union is narrower in one
   * place than another - a reusable credential ({@link
   * io.camunda.connector.api.annotation.Configuration}) that supports fewer authentication
   * mechanisms than the inline fields it substitutes for, for example.
   *
   * <p>The excluded subtypes' properties are not emitted either, and a {@link
   * TemplateDiscriminatorProperty#defaultValue()} naming an excluded subtype is dropped rather than
   * emitted as a default that is no longer a valid choice. Exclusion does not recurse into nested
   * sealed hierarchies; it applies to the annotated field's own type.
   */
  Class<?>[] excludeSubTypes() default {};

  /**
   * Can be used to make the class field invisible to the template generator, e.g. exclude fields
   * that contain implementation details or define constants.
   */
  boolean ignore() default false;

  /**
   * Constraints for the property that are used by the Modeler to validate the input. Constraints
   * can also be set using the Java Bean Validation API annotations, which takes precedence over the
   * constraints defined in this annotation.
   */
  PropertyConstraints constraints() default @PropertyConstraints;

  /** Tooltip for the property */
  String tooltip() default "";

  /** Placeholder text shown in the property input field when it is empty (String and Text only) */
  String placeholder() default "";

  /**
   * Language hint for the property editor (e.g., "json" to enable a JSON visual editor). Currently,
   * only "json" is supported.
   */
  String language() default "";

  /**
   * Marks this property as a secret-bearing field. Used only within configuration templates. When
   * {@code true}, the configuration editor renders an obfuscated input or secret picker. Has no
   * effect on host element-template properties.
   */
  boolean secret() default false;

  enum PropertyType {
    Boolean,
    Number,
    Dropdown,
    Hidden,
    String,
    Text,
    Configuration,
    Unknown
  }

  enum DefaultValueType {
    String,
    Boolean,
    Number
  }

  /** Zeebe bindings supported by annotated properties. */
  enum BindingType {
    /** Input mapping for User Tasks and outbound Connectors, property for inbound Connectors. */
    DEFAULT,
    /** Task header. Requires an explicit, non-blank {@link PropertyBinding#key()}. */
    ZEEBE_TASK_HEADER,
    /** Hidden marker for a Camunda-managed User Task. Cannot be optional. */
    ZEEBE_USER_TASK,
    /**
     * Hidden User Task listener. Cannot be optional. Supply the job type via {@link
     * TemplateProperty#defaultValue()}.
     */
    ZEEBE_TASK_LISTENER
  }

  /** Configures the binding of one template property. */
  @interface PropertyBinding {
    /** Defaults to the binding selected by the generation context. */
    BindingType type() default BindingType.DEFAULT;

    /** Overrides the binding name derived from the field. Blank uses the field name. */
    String name() default "";

    /**
     * Required for {@link BindingType#ZEEBE_TASK_HEADER}. The generator uses the non-blank key
     * unchanged, without adding a nested path or operation variable name.
     */
    String key() default "";

    /**
     * Required for task listeners. Supported events are creating, assigning, updating, completing
     * and canceling.
     */
    String eventType() default "";
  }

  enum EqualsBoolean {
    TRUE,
    FALSE,
    NULL;

    public static EqualsBoolean fromBoolean(Boolean value) {
      if (value == null) {
        return NULL;
      } else if (value) {
        return TRUE;
      } else {
        return FALSE;
      }
    }

    public Boolean toBoolean() {
      if (this == NULL) {
        return null;
      } else {
        return this == TRUE;
      }
    }
  }

  /**
   * A tri-state boolean for annotation attributes that need to distinguish "not set" from an
   * explicit {@code true}/{@code false} value. Not named after any specific attribute so it can be
   * reused by future boolean-condition attributes.
   */
  enum NullableBoolean {
    TRUE,
    FALSE,
    NULL;

    public static NullableBoolean fromBoolean(Boolean value) {
      if (value == null) {
        return NULL;
      } else if (value) {
        return TRUE;
      } else {
        return FALSE;
      }
    }

    public Boolean toBoolean() {
      if (this == NULL) {
        return null;
      } else {
        return this == TRUE;
      }
    }
  }

  @interface PropertyCondition {
    String property();

    String equals() default "";

    EqualsBoolean equalsBoolean() default EqualsBoolean.NULL;

    String[] oneOf() default {};

    NestedPropertyCondition[] allMatch() default {};

    boolean isActive() default false;

    /** Checks if the referenced property's value is empty (true) or not empty (false). */
    NullableBoolean isEmpty() default NullableBoolean.NULL;
  }

  @interface NestedPropertyCondition {
    String property();

    /** For string properties */
    String equals() default "";

    EqualsBoolean equalsBoolean() default EqualsBoolean.NULL;

    String[] oneOf() default {};

    boolean isActive() default false;

    /** Checks if the referenced property's value is empty (true) or not empty (false). */
    NullableBoolean isEmpty() default NullableBoolean.NULL;
  }

  @interface DropdownPropertyChoice {
    String value();

    String label();
  }

  @interface PropertyConstraints {
    boolean notEmpty() default false;

    int minLength() default MIN_VALUE;

    int maxLength() default MAX_VALUE;

    Pattern pattern() default @Pattern(value = "", message = "");
  }

  @interface Pattern {
    String value();

    String message();
  }
}
