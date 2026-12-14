/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.request.provider.shared;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.RECORD_COMPONENT;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.constraints.Pattern;
import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

/**
 * The annotated string is a Google Cloud region that can be part of a host name: letters, digits
 * and hyphens only, in any case. {@code null} is valid; combine with {@code @NotBlank} where a
 * value is required.
 *
 * <p>The element template pattern MUST come from {@link #TEMPLATE_PATTERN}, because the template
 * value can also be a FEEL expression or a secret reference that is resolved before validation.
 */
@Documented
@Target({FIELD, PARAMETER, RECORD_COMPONENT})
@Retention(RUNTIME)
@Constraint(validatedBy = {})
@Pattern(regexp = GoogleCloudRegion.REGEXP, message = GoogleCloudRegion.MESSAGE)
public @interface GoogleCloudRegion {
  String REGEXP = "^[A-Za-z0-9-]+$";
  String MESSAGE = "Must be a region name (letters, digits and hyphens only)";
  String TEMPLATE_PATTERN =
      "^(=(?![\\s\\S]*camunda\\.secrets\\.)|([A-Za-z0-9-]+|secrets\\..+|\\{\\{\\s*secrets\\..+\\}\\})$)";
  String TEMPLATE_MESSAGE =
      "Must be a region name (letters, digits and hyphens only), a FEEL expression or a secret";

  String message() default MESSAGE;

  Class<?>[] groups() default {};

  Class<? extends Payload>[] payload() default {};
}
