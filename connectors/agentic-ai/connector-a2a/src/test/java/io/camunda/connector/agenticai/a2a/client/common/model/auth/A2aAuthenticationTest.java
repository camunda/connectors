/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.model.auth;

import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validator;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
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

  private static final OAuthAuthentication OAUTH =
      new OAuthAuthentication(
          "https://idp.example.com/token",
          "client-id",
          "oauth-secret",
          null,
          castToNonNull(null),
          null);

  private final Validator validator;

  A2aAuthenticationTest(Validator validator) {
    this.validator = validator;
  }

  static Stream<Arguments> authenticationsWithSecrets() {
    return Stream.of(
        Arguments.of(new BasicAuthentication("user", "basic-secret"), "basic-secret"),
        Arguments.of(new BearerAuthentication("bearer-secret"), "bearer-secret"),
        Arguments.of(new ApiKeyAuthentication("X-API-Key", "api-key-secret"), "api-key-secret"),
        Arguments.of(OAUTH, "oauth-secret"));
  }

  @ParameterizedTest
  @MethodSource("authenticationsWithSecrets")
  void toStringRedactsTheSecret(A2aAuthentication authentication, String secret) {
    assertThat(authentication.toString()).doesNotContain(secret).contains("REDACTED");
  }

  @Test
  void toStringRedactsTheOAuthClientId() {
    assertThat(OAUTH.toString()).doesNotContain("client-id");
  }

  @Test
  void oauthDefaultsToTheBasicAuthorizationHeaderForTheClientCredentials() {
    assertThat(OAUTH.clientAuthentication())
        .isEqualTo(OAuthAuthentication.ClientAuthenticationMethod.BASIC_AUTH_HEADER);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = " ")
  void rejectsABlankApiKeyHeaderName(@Nullable String name) {
    assertThat(validator.validate(new ApiKeyAuthentication(castToNonNull(name), "key")))
        .extracting(violation -> violation.getPropertyPath().toString())
        .containsExactly("name");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "http://127.0.0.1/token",
        "http://localhost/token",
        "http://10.0.0.5:8080/token",
        "http://169.254.169.254/latest/api/token"
      })
  void rejectsALoopbackOrPrivateOAuthTokenEndpoint(String endpoint) {
    assertThat(validator.validate(oauthWithEndpoint(endpoint)))
        .extracting(violation -> violation.getPropertyPath().toString())
        .containsExactly("oauthTokenEndpoint");
  }

  @Test
  void acceptsAPublicOAuthTokenEndpoint() {
    assertThat(validator.validate(oauthWithEndpoint("https://93.184.216.34/token"))).isEmpty();
  }

  private static OAuthAuthentication oauthWithEndpoint(String endpoint) {
    return new OAuthAuthentication(
        endpoint, "client-id", "oauth-secret", null, castToNonNull(null), null);
  }
}
