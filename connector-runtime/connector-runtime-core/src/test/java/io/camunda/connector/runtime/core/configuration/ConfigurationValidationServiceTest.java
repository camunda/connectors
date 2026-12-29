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
package io.camunda.connector.runtime.core.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.camunda.connector.api.annotation.Configuration;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.validation.ConfigurationValidationResult;
import io.camunda.connector.api.validation.ConfigurationValidationResult.Status;
import io.camunda.connector.api.validation.ConfigurationValidator;
import io.camunda.connector.runtime.core.FeelEvaluationResultMapper;
import io.camunda.connector.runtime.core.validation.ValidationUtil;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConfigurationValidationServiceTest {

  @Configuration(id = "ok", name = "Ok")
  record OkConfig(String value) {}

  @Configuration(id = "throws", name = "Throws")
  record ThrowingConfig(String value) {}

  @Configuration(id = "constrained", name = "Constrained")
  record ConstrainedConfig(@Size(max = 3) String token) {}

  static class OkValidator implements ConfigurationValidator<OkConfig> {
    @Override
    public ConfigurationValidationResult validate(OkConfig configuration) {
      return ConfigurationValidationResult.success();
    }
  }

  static class ThrowingValidator implements ConfigurationValidator<ThrowingConfig> {
    @Override
    public ConfigurationValidationResult validate(ThrowingConfig configuration) {
      throw new ConnectorException("UNAUTHORIZED", "invalid key");
    }
  }

  @Configuration(id = "overflows", name = "Overflows")
  record OverflowingConfig(String value) {}

  static class OverflowingValidator implements ConfigurationValidator<OverflowingConfig> {
    @Override
    public ConfigurationValidationResult validate(OverflowingConfig configuration) {
      throw new StackOverflowError(configuration.value());
    }
  }

  /**
   * Throws an Error while a value is bound, as a broken custom deserializer can. Jackson wraps an
   * Error thrown from a constructor, but lets one from a deserializer through.
   */
  public static class OverflowingDeserializer extends JsonDeserializer<String> {
    @Override
    public String deserialize(JsonParser parser, DeserializationContext context)
        throws IOException {
      throw new StackOverflowError(parser.getValueAsString());
    }
  }

  @Configuration(id = "bindingOverflows", name = "BindingOverflows")
  record BindingOverflowingConfig(
      @JsonDeserialize(using = OverflowingDeserializer.class) String value) {}

  static class BindingOverflowingValidator
      implements ConfigurationValidator<BindingOverflowingConfig> {
    @Override
    public ConfigurationValidationResult validate(BindingOverflowingConfig configuration) {
      throw new AssertionError("validator must not run when binding failed");
    }
  }

  @Target(ElementType.FIELD)
  @Retention(RetentionPolicy.RUNTIME)
  @Constraint(validatedBy = OverflowingConstraintValidator.class)
  @interface OverflowsOnValidation {
    String message() default "overflows";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
  }

  /** Throws an Error during bean validation, as a broken custom constraint can. */
  public static class OverflowingConstraintValidator
      implements ConstraintValidator<OverflowsOnValidation, String> {
    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
      throw new StackOverflowError(value);
    }
  }

  @Configuration(id = "validationOverflows", name = "ValidationOverflows")
  record ValidationOverflowingConfig(@OverflowsOnValidation String value) {}

  static class ValidationOverflowingValidator
      implements ConfigurationValidator<ValidationOverflowingConfig> {
    @Override
    public ConfigurationValidationResult validate(ValidationOverflowingConfig configuration) {
      throw new AssertionError("validator must not run when bean validation failed");
    }
  }

  /** Fails if ever invoked — proves bean validation short-circuits before the validator runs. */
  static class ConstrainedValidator implements ConfigurationValidator<ConstrainedConfig> {
    @Override
    public ConfigurationValidationResult validate(ConstrainedConfig configuration) {
      throw new AssertionError("validator must not run when bean validation already failed");
    }
  }

  @Configuration(id = "recording", name = "Recording")
  record RecordingConfig(String value) {}

  /** Captures the configuration that actually reached the validator. */
  static class RecordingValidator implements ConfigurationValidator<RecordingConfig> {
    private RecordingConfig seen;

    @Override
    public ConfigurationValidationResult validate(RecordingConfig configuration) {
      seen = configuration;
      return ConfigurationValidationResult.success();
    }
  }

  @Configuration(id = "null", name = "Null")
  record NullConfig(String value) {}

  /** The SDK contract does not forbid a null result; the service must not NPE on it. */
  static class NullReturningValidator implements ConfigurationValidator<NullConfig> {
    @Override
    public ConfigurationValidationResult validate(NullConfig configuration) {
      return null;
    }
  }

  @Configuration(id = "objectField", name = "ObjectField")
  record ObjectFieldConfig(Object value) {}

  /** Captures the configuration that actually reached the validator. */
  static class ObjectFieldRecordingValidator implements ConfigurationValidator<ObjectFieldConfig> {
    private ObjectFieldConfig seen;

    @Override
    public ConfigurationValidationResult validate(ObjectFieldConfig configuration) {
      seen = configuration;
      return ConfigurationValidationResult.success();
    }
  }

  private final RecordingValidator recordingValidator = new RecordingValidator();

  private ConfigurationValidationService resolvedService() {
    var registry =
        new ConfigurationValidationRegistry(
            List.of(
                new OkValidator(),
                new ThrowingValidator(),
                new NullReturningValidator(),
                new ConstrainedValidator(),
                new OverflowingValidator(),
                new BindingOverflowingValidator(),
                new ValidationOverflowingValidator(),
                recordingValidator));
    return new ConfigurationValidationService(
        registry,
        ValidationUtil.discoverDefaultValidationProviderImplementation(),
        FeelEvaluationResultMapper.create());
  }

  @Test
  void validatesAResolvedConfiguration() throws Exception {
    var result = resolvedService().validate("recording", "{\"value\":\"x\"}");

    assertThat(result.status()).isEqualTo(Status.SUCCESS);
    assertThat(recordingValidator.seen.value()).isEqualTo("x");
  }

  @Test
  void returnsUnsupportedForAResolvedConfigurationWithAnUnknownId() throws Exception {
    var result = resolvedService().validate("unknown", "{}");

    assertThat(result.status()).isEqualTo(Status.UNSUPPORTED);
  }

  @Test
  void returnsInvalidInputWhenAResolvedConfigurationCannotBeBound() throws Exception {
    var result = resolvedService().validate("ok", "{\"value\":{\"secret\":\"supersecretvalue\"}}");

    assertThat(result.status()).isEqualTo(Status.FAILURE);
    assertThat(result.code()).isEqualTo("INVALID_INPUT");
    assertThat(result.message())
        .isEqualTo("The resolved configuration is not valid.")
        .doesNotContain("supersecretvalue");
  }

  @Test
  void returnsInvalidInputWhenAResolvedConfigurationIsNotJson() {
    var result = resolvedService().validate("recording", "{\"value\": supersecretvalue");

    assertThat(result.status()).isEqualTo(Status.FAILURE);
    assertThat(result.code()).isEqualTo("INVALID_INPUT");
    assertThat(result.message()).doesNotContain("supersecretvalue");
    assertThat(recordingValidator.seen).isNull();
  }

  @Test
  void answersErrorWhenTheValidatorThrowsAnError() {
    var result = resolvedService().validate("overflows", "{\"value\":\"supersecretvalue\"}");

    assertThat(result.status()).isEqualTo(Status.FAILURE);
    assertThat(result.code()).isEqualTo("ERROR");
    assertThat(result.message())
        .isEqualTo("Validation could not be completed.")
        .doesNotContain("supersecretvalue");
  }

  @Test
  void answersInvalidInputWhenBindingThrowsAnError() {
    var result = resolvedService().validate("bindingOverflows", "{\"value\":\"supersecretvalue\"}");

    assertThat(result.status()).isEqualTo(Status.FAILURE);
    assertThat(result.code()).isEqualTo("INVALID_INPUT");
    assertThat(result.message())
        .isEqualTo("The resolved configuration is not valid.")
        .doesNotContain("supersecretvalue");
  }

  @Test
  void answersInvalidInputWhenBeanValidationThrowsAnError() {
    var result =
        resolvedService().validate("validationOverflows", "{\"value\":\"supersecretvalue\"}");

    assertThat(result.status()).isEqualTo(Status.FAILURE);
    assertThat(result.code()).isEqualTo("INVALID_INPUT");
    assertThat(result.message())
        .isEqualTo("The resolved configuration is not valid.")
        .doesNotContain("supersecretvalue");
  }

  @Test
  void runsBeanValidationOnAResolvedConfiguration() throws Exception {
    var result = resolvedService().validate("constrained", "{\"token\":\"supersecretvalue\"}");

    assertThat(result.status()).isEqualTo(Status.FAILURE);
    assertThat(result.code()).isEqualTo("INVALID_INPUT");
    assertThat(result.message()).doesNotContain("supersecretvalue");
  }

  @Test
  void keepsThrownErrorCodeButDoesNotLeakThrownMessage() {
    var result = resolvedService().validate("throws", "{\"value\":\"x\"}");

    assertThat(result.status()).isEqualTo(Status.FAILURE);
    assertThat(result.code()).isEqualTo("UNAUTHORIZED");
    // The thrown exception's free-text message must never reach the client.
    assertThat(result.message()).doesNotContain("invalid key");
  }

  @Test
  void mapsNullValidatorResultToFailureInsteadOfNpe() {
    var result = resolvedService().validate("null", "{\"value\":\"x\"}");

    assertThat(result).isNotNull();
    assertThat(result.status()).isEqualTo(Status.FAILURE);
    assertThat(result.code()).isEqualTo("ERROR");
  }

  @Test
  void anIntrinsicFunctionShapedValueBindsAsPlainDataNotADispatchedCall() {
    // Regression for security-testing-findings#275 on this service's own wiring: the configuration
    // is written by whoever asked for the validation, with no process or element scope to derive an
    // allow-list from, so the injected mapper must never carry live camunda.function.type dispatch
    // (see this class's javadoc). Uses the mapper the probe path wires in production
    // (FeelEvaluationResultMapper.create()).
    var validator = new ObjectFieldRecordingValidator();
    var service =
        new ConfigurationValidationService(
            new ConfigurationValidationRegistry(List.of(validator)),
            ValidationUtil.discoverDefaultValidationProviderImplementation(),
            FeelEvaluationResultMapper.create());

    var result =
        service.validate(
            "objectField",
            "{\"value\": {\"camunda.function.type\":\"createLink\","
                + "\"params\":[{\"camunda.document.type\":\"camunda\"},\"PT1H\"]}}");

    assertThat(result.status()).isEqualTo(Status.SUCCESS);
    assertThat(validator.seen.value()).isInstanceOf(Map.class);
    @SuppressWarnings("unchecked")
    var boundValue = (Map<String, Object>) validator.seen.value();
    assertThat(boundValue).containsEntry("camunda.function.type", "createLink");
  }
}
