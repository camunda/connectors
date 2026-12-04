/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.model;

import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.TestConstructor.AutowireMode;
import org.springframework.test.context.junit.jupiter.SpringExtension;

@ExtendWith(SpringExtension.class)
@Import(ValidationAutoConfiguration.class)
@TestConstructor(autowireMode = AutowireMode.ALL)
class A2aConnectionConfigurationValidationTest {

  private final Validator validator;

  A2aConnectionConfigurationValidationTest(Validator validator) {
    this.validator = validator;
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "https://93.184.216.34",
        "https://93.184.216.34/a2a",
        "HTTPS://93.184.216.34",
        "http://user@93.184.216.34:8443/a2a?tenant=a#card"
      })
  void validationSucceedsForHttpUrl(String url) {
    assertThat(validator.validate(new A2aConnectionConfiguration(url, castToNonNull(null))))
        .isEmpty();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "localhost:8080",
        "ftp://localhost/a2a",
        "file:///tmp/agent-card.json",
        "http://",
        "https:///a2a",
        "http://not a host"
      })
  void validationFailsWhenUrlIsNotAnHttpUrl(String url) {
    assertThat(validator.validate(new A2aConnectionConfiguration(url, castToNonNull(null))))
        .extracting(ConstraintViolation::getMessage)
        .contains("Must be an HTTP or HTTPS URL");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "http://localhost:8080",
        "http://127.0.0.1/a2a",
        "http://10.0.0.5:8080",
        "http://169.254.169.254/latest"
      })
  void validationFailsForALoopbackOrPrivateServerUrl(String url) {
    assertThat(validator.validate(new A2aConnectionConfiguration(url, castToNonNull(null))))
        .extracting(violation -> violation.getPropertyPath().toString())
        .containsExactly("url");
  }

  @ParameterizedTest
  @ValueSource(strings = {"127.0.0.1", "localhost", "10.0.0.5", "169.254.169.254"})
  void validationFailsForALoopbackOrPrivateTrustedHost(String host) {
    final var configuration =
        new A2aConnectionConfiguration("https://93.184.216.34", castToNonNull(null), List.of(host));

    assertThat(validator.validate(configuration))
        .extracting(violation -> violation.getPropertyPath().toString())
        .containsExactly("additionalTrustedHosts[0].<list element>");
  }

  @Test
  void validationSucceedsForAPublicTrustedHost() {
    final var configuration =
        new A2aConnectionConfiguration(
            "https://93.184.216.34", castToNonNull(null), List.of("93.184.216.35"));

    assertThat(validator.validate(configuration)).isEmpty();
  }
}
