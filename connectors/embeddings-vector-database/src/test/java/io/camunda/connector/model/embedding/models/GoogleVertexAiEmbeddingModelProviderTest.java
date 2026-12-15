/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.model.embedding.models;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.model.embedding.models.GoogleVertexAiEmbeddingModelProvider.GoogleVertexAiAuthentication;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.util.Arrays;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import uk.org.webcompere.systemstubs.environment.EnvironmentVariables;
import uk.org.webcompere.systemstubs.jupiter.SystemStub;
import uk.org.webcompere.systemstubs.jupiter.SystemStubsExtension;

@ExtendWith({SpringExtension.class, SystemStubsExtension.class})
@Import(ValidationAutoConfiguration.class)
class GoogleVertexAiEmbeddingModelProviderTest {

  public static final String RUNTIME_SAAS_EVN_VAR = "CAMUNDA_CONNECTOR_RUNTIME_SAAS";
  @Autowired private Validator validator;
  @SystemStub private EnvironmentVariables environment;

  @BeforeEach
  void setUp() {
    environment.set(RUNTIME_SAAS_EVN_VAR, null);
  }

  @Test
  void validationShouldFail_WhenSaaSAndDefaultCredentialChainUsed() {
    environment.set("CAMUNDA_CONNECTOR_RUNTIME_SAAS", "true");
    final var provider = createProviderWithDefaultCredentials();
    final var violations = validator.validate(provider);
    assertThat(violations)
        .hasSize(1)
        .extracting(ConstraintViolation::getMessage)
        .containsExactly("Google application default credentials is not supported on SaaS");
  }

  @Test
  void validationShouldSucceed_WhenNotSaaSAndDefaultCredentialChainUsed() {
    final var provider = createProviderWithDefaultCredentials();
    final var violations = validator.validate(provider);
    assertThat(violations).isEmpty();
  }

  @Test
  void validationShouldSucceed_WhenSaaSAndServiceAccountCredentialsUsed() {
    environment.set(RUNTIME_SAAS_EVN_VAR, "true");
    final var provider = createProviderWithServiceAccountCredentials();
    final var violations = validator.validate(provider);
    assertThat(violations).isEmpty();
  }

  @Test
  void validationShouldSucceed_WhenNotSaaSAndServiceAccountCredentialsUsed() {
    final var provider = createProviderWithServiceAccountCredentials();
    final var violations = validator.validate(provider);
    assertThat(violations).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"us-central1", "europe-west4", "global", "Global", "US", "EU", "UPPER"})
  void validationShouldSucceed_WhenRegionIsHostLabel(String region) {
    final var provider = createProviderWithRegion(region);
    assertThat(validator.validate(provider)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"10.0.0.5:8443/x#", "x@10.0.0.5", "a.b", ""})
  void validationShouldFail_WhenRegionIsNotHostLabel(String region) {
    final var provider = createProviderWithRegion(region);
    assertThat(validator.validate(provider))
        .extracting(v -> v.getPropertyPath().toString())
        .contains("googleVertexAi.region");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "us-central1",
        "=if useEu then\n  \"europe-west4\"\nelse\n  \"us-central1\"",
        "=camunda.secrets.REGION",
        "secrets.REGION",
        "{{secrets.REGION}}"
      })
  void regionTemplatePatternAcceptsRegionFeelExpressionOrSecret(String value) {
    assertThat(regionTemplatePattern().matcher(value).find()).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"camunda.secrets.REGION", "10.0.0.5:8443/x#", "a.b"})
  void regionTemplatePatternRejectsOtherValues(String value) {
    assertThat(regionTemplatePattern().matcher(value).find()).isFalse();
  }

  // The Modeler tests the template pattern with RegExp.test, which searches like Matcher.find.
  private static Pattern regionTemplatePattern() {
    return Arrays.stream(
            GoogleVertexAiEmbeddingModelProvider.Configuration.class.getRecordComponents())
        .filter(component -> component.getName().equals("region"))
        .map(component -> component.getAnnotation(TemplateProperty.class))
        .map(property -> Pattern.compile(property.constraints().pattern().value()))
        .findFirst()
        .orElseThrow();
  }

  private GoogleVertexAiEmbeddingModelProvider createProviderWithRegion(String region) {
    return new GoogleVertexAiEmbeddingModelProvider(
        new GoogleVertexAiEmbeddingModelProvider.Configuration(
            "my-project-id",
            region,
            new GoogleVertexAiAuthentication.ServiceAccountCredentialsAuthentication("{}"),
            "embedding-model",
            768,
            "google",
            3));
  }

  private GoogleVertexAiEmbeddingModelProvider createProviderWithDefaultCredentials() {
    return new GoogleVertexAiEmbeddingModelProvider(
        new GoogleVertexAiEmbeddingModelProvider.Configuration(
            "my-project-id",
            "us-central1",
            new GoogleVertexAiAuthentication.ApplicationDefaultCredentialsAuthentication(),
            "embedding-model",
            768,
            "google",
            3));
  }

  private GoogleVertexAiEmbeddingModelProvider createProviderWithServiceAccountCredentials() {
    return new GoogleVertexAiEmbeddingModelProvider(
        new GoogleVertexAiEmbeddingModelProvider.Configuration(
            "my-project-id",
            "us-central1",
            new GoogleVertexAiAuthentication.ServiceAccountCredentialsAuthentication("{}"),
            "embedding-model",
            768,
            "google",
            3));
  }
}
