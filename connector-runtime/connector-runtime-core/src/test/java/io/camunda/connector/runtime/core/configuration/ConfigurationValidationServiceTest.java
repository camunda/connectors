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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.camunda.connector.api.annotation.Configuration;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.validation.ConfigurationValidationResult;
import io.camunda.connector.api.validation.ConfigurationValidationResult.Status;
import io.camunda.connector.api.validation.ConfigurationValidator;
import io.camunda.connector.feel.FeelExpressionEvaluator;
import io.camunda.connector.runtime.core.FeelEvaluationResultMapper;
import io.camunda.connector.runtime.core.secret.LegacySecretSyntaxRejectingProcessor;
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
import java.util.ArrayList;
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

  private final ObjectMapper objectMapper = new ObjectMapper();

  private FeelExpressionEvaluator feelReturning(String json) {
    return new FeelExpressionEvaluator() {
      @Override
      public <T> T evaluate(String expression, Object... variables) {
        throw new UnsupportedOperationException();
      }

      @Override
      public <T> T evaluate(String expression, Class<T> targetType, Object... variables) {
        throw new UnsupportedOperationException();
      }

      @Override
      public <T> T evaluate(String expression, JavaType targetType, Object... variables) {
        throw new UnsupportedOperationException();
      }

      @Override
      public String evaluateToJson(String expression, Object... variables) {
        // Mirrors production: the result processor sees the cluster's result and rejects legacy
        // syntax before any secret value is substituted.
        return new LegacySecretSyntaxRejectingProcessor((result, refs) -> result)
                    .process(json, List.of())
                == null
            ? null
            : json;
      }
    };
  }

  /** Records that it was asked to evaluate, so a test can tell which engine's evaluator ran. */
  private FeelExpressionEvaluator feelRecording(String json, List<String> calls, String name) {
    var delegate = feelReturning(json);
    return new FeelExpressionEvaluator() {
      @Override
      public <T> T evaluate(String expression, Object... variables) {
        throw new UnsupportedOperationException();
      }

      @Override
      public <T> T evaluate(String expression, Class<T> targetType, Object... variables) {
        throw new UnsupportedOperationException();
      }

      @Override
      public <T> T evaluate(String expression, JavaType targetType, Object... variables) {
        throw new UnsupportedOperationException();
      }

      @Override
      public String evaluateToJson(String expression, Object... variables) {
        calls.add(name);
        return delegate.evaluateToJson(expression, variables);
      }
    };
  }

  /** Records the expression the service handed to the evaluator. */
  private FeelExpressionEvaluator feelCapturing(String json, List<String> expressions) {
    var delegate = feelReturning(json);
    return new FeelExpressionEvaluator() {
      @Override
      public <T> T evaluate(String expression, Object... variables) {
        throw new UnsupportedOperationException();
      }

      @Override
      public <T> T evaluate(String expression, Class<T> targetType, Object... variables) {
        throw new UnsupportedOperationException();
      }

      @Override
      public <T> T evaluate(String expression, JavaType targetType, Object... variables) {
        throw new UnsupportedOperationException();
      }

      @Override
      public String evaluateToJson(String expression, Object... variables) {
        expressions.add(expression);
        return delegate.evaluateToJson(expression, variables);
      }
    };
  }

  private ConfigurationValidationService serviceWith(String resolvedJson) {
    return serviceWith(Map.of("engine-a", feelReturning(resolvedJson)));
  }

  private final RecordingValidator recordingValidator = new RecordingValidator();

  private ConfigurationValidationService serviceWith(
      Map<String, FeelExpressionEvaluator> evaluatorsByPhysicalTenantId) {
    var registry =
        new ConfigurationValidationRegistry(
            List.of(
                new OkValidator(),
                new ThrowingValidator(),
                new ConstrainedValidator(),
                new NullReturningValidator(),
                recordingValidator));
    return new ConfigurationValidationService(
        registry,
        evaluatorsByPhysicalTenantId,
        ValidationUtil.discoverDefaultValidationProviderImplementation(),
        objectMapper);
  }

  @Test
  void returnsSuccessWhenValidatorPasses() {
    var service = serviceWith("{\"value\":\"x\"}");

    var result =
        service.validate(new ConfigurationValidationRequest("ok", "=ref", "tenant", "engine-a"));

    assertThat(result.status()).isEqualTo(Status.SUCCESS);
  }

  @Test
  void keepsThrownErrorCodeButDoesNotLeakThrownMessage() {
    var service = serviceWith("{\"value\":\"x\"}");

    var result =
        service.validate(
            new ConfigurationValidationRequest("throws", "=ref", "tenant", "engine-a"));

    assertThat(result.status()).isEqualTo(Status.FAILURE);
    assertThat(result.code()).isEqualTo("UNAUTHORIZED");
    // The thrown exception's free-text message must never reach the client.
    assertThat(result.message()).doesNotContain("invalid key");
  }

  @Test
  void mapsNullValidatorResultToFailureInsteadOfNpe() {
    var service = serviceWith("{\"value\":\"x\"}");

    var result =
        service.validate(new ConfigurationValidationRequest("null", "=ref", "tenant", "engine-a"));

    assertThat(result).isNotNull();
    assertThat(result.status()).isEqualTo(Status.FAILURE);
    assertThat(result.code()).isEqualTo("ERROR");
  }

  @Test
  void returnsUnsupportedForUnknownConfigurationId() {
    var service = serviceWith("{\"value\":\"x\"}");

    var result =
        service.validate(
            new ConfigurationValidationRequest("unknown", "=ref", "tenant", "engine-a"));

    assertThat(result.status()).isEqualTo(Status.UNSUPPORTED);
  }

  @Test
  void returnsResolutionFailureWithoutLeakingResolvedContent() {
    // The resolved value is invalid JSON; Jackson's error would echo it, so it must be suppressed.
    var service = serviceWith("this-is-not-json-and-could-be-a-secret");

    var result =
        service.validate(new ConfigurationValidationRequest("ok", "=ref", "tenant", "engine-a"));

    assertThat(result.status()).isEqualTo(Status.FAILURE);
    assertThat(result.code()).isEqualTo("RESOLUTION_ERROR");
    assertThat(result.message()).doesNotContain("this-is-not-json-and-could-be-a-secret");
  }

  @Test
  void evaluatesTheReferenceAgainstTheRequestedPhysicalTenantsEngine() {
    // Each engine holds its own camunda.vars.env.*, so resolving against the wrong one would
    // validate an entirely different configuration.
    var service =
        serviceWith(
            Map.of(
                "engine-a", feelReturning("{\"value\":\"from-engine-a\"}"),
                "engine-b", feelReturning("{\"value\":\"from-engine-b\"}")));

    var result =
        service.validate(
            new ConfigurationValidationRequest("recording", "=ref", "tenant", "engine-b"));

    assertThat(result.status()).isEqualTo(Status.SUCCESS);
    assertThat(recordingValidator.seen.value()).isEqualTo("from-engine-b");
  }

  @Test
  void resolvesSecretsInTheRequestedPhysicalTenantsScope() {
    // Secret resolution now rides on the evaluator: each physical tenant has its own, built from
    // that engine's client, and a camunda.secrets.<name> reference is substituted into the result
    // of that engine's evaluation. So the scoping property is that only the requested engine's
    // evaluator runs.
    var calls = new ArrayList<String>();
    var service =
        serviceWith(
            Map.of(
                "engine-a", feelRecording("{\"value\":\"a\"}", calls, "engine-a"),
                "engine-b", feelRecording("{\"value\":\"b\"}", calls, "engine-b")));

    service.validate(new ConfigurationValidationRequest("ok", "=ref", "tenant", "engine-b"));

    assertThat(calls).containsExactly("engine-b");
  }

  @Test
  void rejectsLegacySyntaxThroughTheRealEvaluator() {
    // The other legacy-syntax tests use a FeelExpressionEvaluator double, which does not wrap
    // exceptions the way CamundaClientFeelExpressionEvaluator does. This one goes through the real
    // evaluator so the message the caller actually receives is what is asserted.
    var client =
        mock(io.camunda.client.CamundaClient.class, org.mockito.Mockito.RETURNS_DEEP_STUBS);
    var step2 =
        mock(
            io.camunda.client.api.command.EvaluateExpressionCommandStep1
                .EvaluateExpressionCommandStep2.class,
            org.mockito.Mockito.RETURNS_DEEP_STUBS);
    var response = mock(io.camunda.client.api.response.EvaluateExpressionResponse.class);
    when(response.getResult()).thenReturn(Map.of("value", "{{secrets.TOKEN}}"));
    when(response.getReferencedSecrets()).thenReturn(List.of());
    when(client.newEvaluateExpressionCommand().expression(any())).thenReturn(step2);
    when(step2.send().join()).thenReturn(response);

    var evaluator =
        io.camunda.connector.feel.FeelExpressionEvaluatorBuilder.camundaClient(client)
            .resultProcessor(new LegacySecretSyntaxRejectingProcessor((result, refs) -> result))
            .build();
    var service = serviceWith(Map.of("engine-a", evaluator));

    var result =
        service.validate(new ConfigurationValidationRequest("ok", "=ref", "tenant", "engine-a"));

    assertThat(result.status()).isEqualTo(Status.FAILURE);
    assertThat(result.message()).contains("camunda.secrets.<name>");
  }

  @Test
  void rejectsAConfigurationStillUsingTheLegacySecretSyntax() {
    var service = serviceWith("{\"value\":\"{{secrets.TOKEN}}\"}");

    var result =
        service.validate(new ConfigurationValidationRequest("ok", "=ref", "tenant", "engine-a"));

    assertThat(result.status()).isEqualTo(Status.FAILURE);
    assertThat(result.code())
        .isEqualTo(ConfigurationValidationResult.ErrorCode.RESOLUTION_ERROR.name());
    assertThat(result.message()).contains("camunda.secrets.<name>");
  }

  @Test
  void rejectsAConfigurationUsingTheBareLegacySecretSyntax() {
    var service = serviceWith("{\"value\":\"secrets.TOKEN\"}");

    var result =
        service.validate(new ConfigurationValidationRequest("ok", "=ref", "tenant", "engine-a"));

    assertThat(result.status()).isEqualTo(Status.FAILURE);
    assertThat(result.message()).contains("camunda.secrets.<name>");
  }

  @Test
  void leavesACamundaSecretsReferenceToTheEvaluatorToResolve() {
    // The evaluator's result processor has already substituted the value by the time the service
    // sees the JSON; nothing here re-reads or rejects it.
    var service = serviceWith("{\"value\":\"resolved-token\"}");

    var result =
        service.validate(
            new ConfigurationValidationRequest(
                "recording", "=camunda.secrets.TOKEN", "tenant", "engine-a"));

    assertThat(result.status()).isEqualTo(Status.SUCCESS);
    assertThat(recordingValidator.seen.value()).isEqualTo("resolved-token");
  }

  @Test
  void usesTheOnlyConfiguredEngineWhenThePhysicalTenantIsOmitted() {
    // Single-engine deployments, and callers predating multi-engine support, omit the field.
    var service = serviceWith(Map.of("engine-a", feelReturning("{\"value\":\"x\"}")));

    var result = service.validate(new ConfigurationValidationRequest("ok", "=ref", "tenant", null));

    assertThat(result.status()).isEqualTo(Status.SUCCESS);
  }

  @Test
  void treatsABlankPhysicalTenantAsOmitted() {
    // Clients report an unset physical tenant as an empty string.
    var service = serviceWith(Map.of("engine-a", feelReturning("{\"value\":\"x\"}")));

    var result = service.validate(new ConfigurationValidationRequest("ok", "=ref", "tenant", ""));

    assertThat(result.status()).isEqualTo(Status.SUCCESS);
  }

  @Test
  void failsInsteadOfGuessingAnEngineWhenSeveralAreConfigured() {
    var service =
        serviceWith(
            Map.of(
                "engine-a", feelReturning("{\"value\":\"x\"}"),
                "engine-b", feelReturning("{\"value\":\"x\"}")));

    var result = service.validate(new ConfigurationValidationRequest("ok", "=ref", "tenant", null));

    assertThat(result.status()).isEqualTo(Status.FAILURE);
    assertThat(result.code()).isEqualTo("RESOLUTION_ERROR");
  }

  @Test
  void failsForAnUnknownPhysicalTenantWithoutLeakingConfiguredEngines() {
    var service = serviceWith(Map.of("engine-a", feelReturning("{\"value\":\"x\"}")));

    var result =
        service.validate(new ConfigurationValidationRequest("ok", "=ref", "tenant", "engine-zzz"));

    assertThat(result.status()).isEqualTo(Status.FAILURE);
    assertThat(result.code()).isEqualTo("RESOLUTION_ERROR");
    assertThat(result.message()).doesNotContain("engine-a");
  }

  @Test
  void runsBeanValidationAndReturnsInvalidInputWithoutLeakingTheValue() {
    // token exceeds @Size(max = 3); the offending value must never be echoed back.
    var service = serviceWith("{\"token\":\"supersecretvalue\"}");

    var result =
        service.validate(
            new ConfigurationValidationRequest("constrained", "=ref", "tenant", "engine-a"));

    assertThat(result.status()).isEqualTo(Status.FAILURE);
    assertThat(result.code()).isEqualTo("INVALID_INPUT");
    assertThat(result.message()).doesNotContain("supersecretvalue");
  }

  @Test
  void unquotesSecretReferencesSoTheClusterParsesThemAsReferences() {
    var expressions = new ArrayList<String>();
    var service = serviceWith(Map.of("engine-a", feelCapturing("{\"value\":\"x\"}", expressions)));

    service.validate(
        new ConfigurationValidationRequest(
            "ok",
            "={\"token\":\"camunda.secrets.MY-TOKEN_1\",\"user\":\"alice\"}",
            "tenant",
            "engine-a"));

    assertThat(expressions)
        .containsExactly("={\"token\":camunda.secrets.MY-TOKEN_1,\"user\":\"alice\"}");
  }

  @Test
  void unquotesAPlainSecretNameInAValuePosition() {
    var expressions = new ArrayList<String>();
    var service = serviceWith(Map.of("engine-a", feelCapturing("{\"value\":\"x\"}", expressions)));

    service.validate(
        new ConfigurationValidationRequest(
            "ok", "={\"token\":\"camunda.secrets.TOKEN\"}", "tenant", "engine-a"));

    assertThat(expressions).containsExactly("={\"token\":camunda.secrets.TOKEN}");
  }

  @Test
  void keepsTheCallersBacktickEscapingWhenUnquoting() {
    // A dashed name is authored escaped (ADR-0007); the backticks must survive unquoting.
    var expressions = new ArrayList<String>();
    var service = serviceWith(Map.of("engine-a", feelCapturing("{\"value\":\"x\"}", expressions)));

    service.validate(
        new ConfigurationValidationRequest(
            "ok", "={\"token\":\"camunda.secrets.`MY-TOKEN`\"}", "tenant", "engine-a"));

    assertThat(expressions).containsExactly("={\"token\":camunda.secrets.`MY-TOKEN`}");
  }

  @Test
  void leavesAReferenceShapedJsonKeyQuoted() {
    var expressions = new ArrayList<String>();
    var service = serviceWith(Map.of("engine-a", feelCapturing("{\"value\":\"x\"}", expressions)));

    service.validate(
        new ConfigurationValidationRequest(
            "ok", "={\"camunda.secrets.TOKEN\" : \"literal\"}", "tenant", "engine-a"));

    assertThat(expressions).containsExactly("={\"camunda.secrets.TOKEN\" : \"literal\"}");
  }

  @Test
  void anIntrinsicFunctionShapedResolvedValueBindsAsPlainDataNotADispatchedCall() {
    // Regression for security-testing-findings#275 on this service's own wiring: credentialRef is
    // evaluated out of band with no process or element scope to derive an allow-list from, so the
    // injected mapper must never carry live camunda.function.type dispatch (see this class's
    // javadoc). Uses the exact mapper ConfigurationValidationConfiguration wires in production
    // (FeelEvaluationResultMapper.create()) rather than the plain bare ObjectMapper the other tests
    // in this file use, since the vulnerability was specifically in which mapper gets wired, not in
    // anything this service itself does with it.
    var validator = new ObjectFieldRecordingValidator();
    var registry = new ConfigurationValidationRegistry(List.of(validator));
    var service =
        new ConfigurationValidationService(
            registry,
            Map.of(
                "engine-a",
                feelReturning(
                    "{\"value\": {\"camunda.function.type\":\"createLink\","
                        + "\"params\":[{\"camunda.document.type\":\"camunda\"},\"PT1H\"]}}")),
            ValidationUtil.discoverDefaultValidationProviderImplementation(),
            FeelEvaluationResultMapper.create());

    var result =
        service.validate(
            new ConfigurationValidationRequest("objectField", "=ref", "tenant", "engine-a"));

    assertThat(result.status()).isEqualTo(Status.SUCCESS);
    assertThat(validator.seen.value()).isInstanceOf(Map.class);
    @SuppressWarnings("unchecked")
    var boundValue = (Map<String, Object>) validator.seen.value();
    assertThat(boundValue).containsEntry("camunda.function.type", "createLink");
  }

  @Test
  void leavesAPlainReferenceExpressionUntouched() {
    var expressions = new ArrayList<String>();
    var service = serviceWith(Map.of("engine-a", feelCapturing("{\"value\":\"x\"}", expressions)));

    service.validate(
        new ConfigurationValidationRequest(
            "ok", "=camunda.vars.env.awsProd", "tenant", "engine-a"));

    assertThat(expressions).containsExactly("=camunda.vars.env.awsProd");
  }

  private ConfigurationValidationService resolvedService() {
    var registry =
        new ConfigurationValidationRegistry(
            List.of(
                new OkValidator(),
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
}
