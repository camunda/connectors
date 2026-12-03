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
package io.camunda.connector.runtime.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.camunda.client.api.response.ProbeOutcome;
import io.camunda.client.api.worker.probe.ActivatedProbe;
import io.camunda.client.api.worker.probe.ProbeAnswer;
import io.camunda.connector.api.annotation.Configuration;
import io.camunda.connector.api.validation.ConfigurationValidationResult;
import io.camunda.connector.api.validation.ConfigurationValidationResult.Status;
import io.camunda.connector.api.validation.ConfigurationValidator;
import io.camunda.connector.runtime.core.FeelEvaluationResultMapper;
import io.camunda.connector.runtime.core.configuration.ConfigurationValidationRegistry;
import io.camunda.connector.runtime.core.configuration.ConfigurationValidationService;
import io.camunda.connector.runtime.core.validation.ValidationUtil;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.constraints.NotBlank;
import java.io.IOException;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class ConfigurationValidationProbeHandlerTest {

  @Configuration(id = "test:credential:1", name = "Test credential")
  record TestCredential(@NotBlank String user, String password) {}

  /** Answers from the password, so each test picks the validator's behavior through the input. */
  static class TestCredentialValidator implements ConfigurationValidator<TestCredential> {
    private TestCredential seen;

    @Override
    public ConfigurationValidationResult validate(TestCredential configuration) {
      seen = configuration;
      return switch (configuration.password()) {
        case "valid" -> ConfigurationValidationResult.success();
        case "wrong" ->
            ConfigurationValidationResult.failure(
                ConfigurationValidationResult.ErrorCode.UNAUTHORIZED, "The password is wrong.");
        case "unsupported" -> ConfigurationValidationResult.unsupported();
        case "stack-overflow" ->
            throw new StackOverflowError("injected-secret-value " + configuration.password());
        default -> throw new IllegalStateException("boom " + configuration.password());
      };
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
      throw new StackOverflowError("injected-secret-value " + parser.getValueAsString());
    }
  }

  @Configuration(id = "test:binding-overflow:1", name = "Binding overflow")
  record BindingOverflow(@JsonDeserialize(using = OverflowingDeserializer.class) String password) {}

  static class BindingOverflowValidator implements ConfigurationValidator<BindingOverflow> {
    @Override
    public ConfigurationValidationResult validate(BindingOverflow configuration) {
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
      throw new StackOverflowError("injected-secret-value " + value);
    }
  }

  @Configuration(id = "test:validation-overflow:1", name = "Validation overflow")
  record ValidationOverflow(@OverflowsOnValidation String password) {}

  static class ValidationOverflowValidator implements ConfigurationValidator<ValidationOverflow> {
    @Override
    public ConfigurationValidationResult validate(ValidationOverflow configuration) {
      throw new AssertionError("validator must not run when bean validation failed");
    }
  }

  private final TestCredentialValidator validator = new TestCredentialValidator();

  private ProbeAnswer answer(String input) {
    return answer("test:credential:1", input);
  }

  private ProbeAnswer answer(String configurationId, String input) {
    var registry =
        new ConfigurationValidationRegistry(
            List.of(validator, new BindingOverflowValidator(), new ValidationOverflowValidator()));
    var service =
        new ConfigurationValidationService(
            registry,
            ValidationUtil.discoverDefaultValidationProviderImplementation(),
            FeelEvaluationResultMapper.create());
    var probe = mock(ActivatedProbe.class);
    when(probe.getInput()).thenReturn(input);
    return new ConfigurationValidationProbeHandler(configurationId, service).handle(probe);
  }

  private static ConfigurationValidationResponse data(ProbeAnswer answer) {
    assertThat(answer.getOutcome()).isEqualTo(ProbeOutcome.OK);
    assertThat(answer.getData()).isInstanceOf(ConfigurationValidationResponse.class);
    return (ConfigurationValidationResponse) answer.getData();
  }

  @Test
  void answersSuccessAsReturned() {
    var data = data(answer("{\"user\":\"u\",\"password\":\"valid\"}"));

    assertThat(data).isEqualTo(new ConfigurationValidationResponse(Status.SUCCESS, null, null));
  }

  @Test
  void answersFailureAsReturned() {
    var data = data(answer("{\"user\":\"u\",\"password\":\"wrong\"}"));

    assertThat(data)
        .isEqualTo(
            new ConfigurationValidationResponse(
                Status.FAILURE, "UNAUTHORIZED", "The password is wrong."));
  }

  @Test
  void answersUnsupportedAsReturned() {
    var data = data(answer("{\"user\":\"u\",\"password\":\"unsupported\"}"));

    assertThat(data).isEqualTo(new ConfigurationValidationResponse(Status.UNSUPPORTED, null, null));
  }

  @Test
  void answersInvalidInputWhenTheInputCannotBeBound() {
    var data = data(answer("{\"user\":{\"not\":\"a string\"},\"password\":\"valid\"}"));

    assertThat(data)
        .isEqualTo(
            new ConfigurationValidationResponse(
                Status.FAILURE, "INVALID_INPUT", "The resolved configuration is not valid."));
  }

  @Test
  void answersInvalidInputWhenTheInputIsNotValid() {
    var data = data(answer("{\"user\":\" \",\"password\":\"valid\"}"));

    assertThat(data)
        .isEqualTo(
            new ConfigurationValidationResponse(
                Status.FAILURE, "INVALID_INPUT", "The resolved configuration is not valid."));
  }

  @Test
  void answersErrorWithoutTheExceptionMessageWhenTheValidatorThrows() {
    var data = data(answer("{\"user\":\"u\",\"password\":\"injected-secret-value\"}"));

    assertThat(data)
        .isEqualTo(
            new ConfigurationValidationResponse(
                Status.FAILURE, "ERROR", "Validation could not be completed."));
  }

  /** Answers the probe and checks the one warning it logs names the Error but not its message. */
  private ConfigurationValidationResponse answerLoggingOnlyTheErrorType(
      String configurationId, String input) {
    var logger = (Logger) LoggerFactory.getLogger(ConfigurationValidationService.class);
    var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    final ConfigurationValidationResponse data;
    try {
      data = data(answer(configurationId, input));
    } finally {
      logger.detachAppender(appender);
      appender.stop();
    }
    assertThat(appender.list)
        .singleElement()
        .satisfies(event -> {
          assertThat(event.getFormattedMessage())
              .contains(StackOverflowError.class.getName())
              .doesNotContain("injected-secret-value");
          assertThat(event.getThrowableProxy()).isNull();
        });
    return data;
  }

  @Test
  void answersErrorWithoutLoggingTheMessageWhenTheValidatorThrowsAnError() {
    var data =
        answerLoggingOnlyTheErrorType(
            "test:credential:1", "{\"user\":\"u\",\"password\":\"stack-overflow\"}");

    assertThat(data)
        .isEqualTo(
            new ConfigurationValidationResponse(
                Status.FAILURE, "ERROR", "Validation could not be completed."));
  }

  @Test
  void answersInvalidInputWithoutLoggingTheMessageWhenBindingThrowsAnError() {
    var data = answerLoggingOnlyTheErrorType("test:binding-overflow:1", "{\"password\":\"p\"}");

    assertThat(data)
        .isEqualTo(
            new ConfigurationValidationResponse(
                Status.FAILURE, "INVALID_INPUT", "The resolved configuration is not valid."));
  }

  @Test
  void answersInvalidInputWithoutLoggingTheMessageWhenBeanValidationThrowsAnError() {
    var data = answerLoggingOnlyTheErrorType("test:validation-overflow:1", "{\"password\":\"p\"}");

    assertThat(data)
        .isEqualTo(
            new ConfigurationValidationResponse(
                Status.FAILURE, "INVALID_INPUT", "The resolved configuration is not valid."));
  }

  @Test
  void answersInvalidInputWhenTheInputIsNotJson() {
    var data = data(answer("{\"user\":\"u\",\"password\":"));

    assertThat(data)
        .isEqualTo(
            new ConfigurationValidationResponse(
                Status.FAILURE, "INVALID_INPUT", "The resolved configuration is not valid."));
    assertThat(validator.seen).isNull();
  }

  @Test
  void passesTheLegacySecretSyntaxToTheValidatorAsText() {
    answer("{\"user\":\"u\",\"password\":\"{{secrets.LOCAL_PASSWORD}}\"}");

    assertThat(validator.seen.password()).isEqualTo("{{secrets.LOCAL_PASSWORD}}");
  }

  @Test
  void serializesTheResultWithoutAbsentFields() {
    var data = data(answer("{\"user\":\"u\",\"password\":\"valid\"}"));

    assertThat(FeelEvaluationResultMapper.create().convertValue(data, Map.class))
        .isEqualTo(Map.of("status", "SUCCESS"));
  }
}
