/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.model.auth;

import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.TestConstructor.AutowireMode;
import org.springframework.test.context.junit.jupiter.SpringExtension;

@ExtendWith(SpringExtension.class)
@Import(ValidationAutoConfiguration.class)
@TestConstructor(autowireMode = AutowireMode.ALL)
class A2aAuthenticationTest {

  private final Validator validator;

  A2aAuthenticationTest(Validator validator) {
    this.validator = validator;
  }

  static Stream<Arguments> authenticationsWithSecrets() {
    return Stream.of(
        Arguments.of(new BasicAuthentication("user", "basic-secret"), "basic-secret"),
        Arguments.of(new BearerAuthentication("bearer-secret"), "bearer-secret"),
        Arguments.of(new ApiKeyAuthentication("X-API-Key", "api-key-secret"), "api-key-secret"),
        Arguments.of(
            new OAuthAuthentication(
                "https://idp.example.com/token",
                "client-id",
                "oauth-secret",
                null,
                castToNonNull(null),
                null),
            "oauth-secret"));
  }

  @ParameterizedTest
  @MethodSource("authenticationsWithSecrets")
  void toStringRedactsTheSecret(A2aAuthentication authentication, String secret) {
    assertThat(authentication.toString()).doesNotContain(secret).contains("REDACTED");
  }

  @Test
  void toStringRedactsTheOAuthClientId() {
    assertThat(
            new OAuthAuthentication(
                    "https://idp.example.com/token",
                    "client-id",
                    "secret",
                    null,
                    castToNonNull(null),
                    null)
                .toString())
        .doesNotContain("client-id");
  }

  @Test
  void oauthDefaultsToTheBasicAuthorizationHeaderForTheClientCredentials() {
    assertThat(
            new OAuthAuthentication(
                    "https://idp.example.com/token",
                    "client-id",
                    "secret",
                    null,
                    castToNonNull(null),
                    null)
                .clientAuthentication())
        .isEqualTo(OAuthAuthentication.ClientAuthenticationMethod.BASIC_AUTH_HEADER);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", " "})
  void rejectsABlankApiKeyHeaderName(String name) {
    assertThat(validator.validate(new ApiKeyAuthentication(name, "key")))
        .extracting(violation -> violation.getPropertyPath().toString())
        .containsExactly("name");
  }

  @Test
  void rejectsAMissingApiKeyHeaderName() {
    assertThat(validator.validate(new ApiKeyAuthentication(castToNonNull(null), "key")))
        .extracting(ConstraintViolation::getPropertyPath)
        .hasSize(1);
  }
}
