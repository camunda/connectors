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

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.validation.ConfigurationValidationResult;
import io.camunda.connector.api.validation.ConfigurationValidationResult.ErrorCode;
import io.camunda.connector.api.validation.ConfigurationValidator;
import io.camunda.connector.api.validation.ValidationProvider;
import io.camunda.connector.feel.FeelExpressionEvaluator;
import io.camunda.connector.runtime.core.configuration.ConfigurationValidationRegistry.RegisteredValidator;
import io.camunda.connector.runtime.core.secret.LegacySecretSyntaxRejectingProcessor.LegacySecretSyntaxException;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Resolves a stored configuration referenced by a validation request, applies bean validation, and
 * invokes its {@link ConfigurationValidator}, mapping the outcome to a {@link
 * ConfigurationValidationResult}.
 *
 * <p>Pipeline: look up the registered validator by id; select the (cluster-backed) FEEL evaluator
 * for the request's physical tenant and resolve {@code credentialRef} to JSON with it; deserialize
 * into the registered configuration class; run Jakarta bean validation (as normal connector binding
 * does); then call the validator. A missing registration yields {@code UNSUPPORTED}; anything else
 * that goes wrong yields {@code FAILURE}.
 *
 * <p><b>Secrets.</b> Configurations support {@code camunda.secrets.<name>} only. Such a reference
 * survives evaluation as placeholder text and is substituted by the evaluator's result processor,
 * restricted to the references the cluster reports for that evaluation. The legacy {@code
 * {{secrets.X}}} and bare {@code secrets.X} forms are not resolved here at all: they would have to
 * be replaced over the evaluation <em>result</em>, where nothing distinguishes a name a
 * configuration declared from one that arrived as data, and out-of-band validation has no process
 * or element scope to derive an allow-list from. A configuration still carrying that syntax is
 * rejected rather than passed through, so the problem is reported here rather than as an
 * unexplained failure at the target.
 *
 * <p><b>Intrinsic functions.</b> The injected {@code objectMapper} must never be one wired for live
 * {@code camunda.function.type} dispatch: {@code credentialRef} is evaluated out of band, against
 * the cluster, with no process or element scope this service could derive an allow-list from, so a
 * caller-supplied reference that evaluates to a discriminator-shaped value would otherwise dispatch
 * unconditionally (security-testing-findings#275's exact bypass, on a different path). Callers must
 * pass a mapper built the way {@link io.camunda.connector.runtime.core.FeelEvaluationResultMapper}
 * builds one for an ordinary FEEL evaluation result.
 *
 * <p><b>Multi-engine.</b> A stored configuration lives on one orchestration cluster, so the
 * reference must be evaluated against the engine that holds it — each engine has its own {@code
 * camunda.vars.env.*} and its own secret stores. Evaluating against the wrong engine would silently
 * validate a different configuration, or none at all.
 *
 * <p><b>Message-safety policy.</b> The resolved configuration and everything derived from it
 * (deserialization errors, constraint-violation messages, exceptions thrown from connector code)
 * can contain resolved <em>secret material</em>. Surfacing any of it would turn this endpoint into
 * a secret oracle. Therefore the client-facing {@code message} is populated <b>only</b> from a
 * validator's explicitly returned {@link ConfigurationValidationResult#failure(String, String)} —
 * text the connector author deliberately chose. Every failure this service generates itself returns
 * a static, value-free message; the real detail is logged server-side only.
 */
public class ConfigurationValidationService {

  private static final Logger LOG = LoggerFactory.getLogger(ConfigurationValidationService.class);

  // Static, value-free messages. Never interpolate resolved configuration content into these.
  private static final String RESOLUTION_FAILURE_MESSAGE =
      "The configuration reference could not be resolved.";
  private static final String INPUT_VALIDATION_FAILURE_MESSAGE =
      "The resolved configuration is not valid.";
  private static final String VALIDATOR_ERROR_MESSAGE = "Validation could not be completed.";

  // Names no resolved content, only the supported syntax, so it is safe to return to the caller.
  private static final String LEGACY_SECRET_SYNTAX_MESSAGE =
      "The configuration uses an unsupported secret syntax. Reference secrets as"
          + " camunda.secrets.<name>.";

  // A camunda.secrets.<name> reference in a JSON value position; the lookahead skips keys.
  private static final Pattern QUOTED_SECRET_REFERENCE =
      Pattern.compile("\"(camunda\\.secrets\\.`?[\\p{Alnum}_-]+`?)\"(?!\\s*:)");

  private final ConfigurationValidationRegistry registry;
  private final Map<String, FeelExpressionEvaluator> feelExpressionEvaluatorsByPhysicalTenantId;
  private final ValidationProvider validationProvider;
  private final ObjectMapper objectMapper;

  public ConfigurationValidationService(
      ConfigurationValidationRegistry registry,
      Map<String, FeelExpressionEvaluator> feelExpressionEvaluatorsByPhysicalTenantId,
      ValidationProvider validationProvider,
      ObjectMapper objectMapper) {
    this.registry = registry;
    this.feelExpressionEvaluatorsByPhysicalTenantId = feelExpressionEvaluatorsByPhysicalTenantId;
    this.validationProvider = validationProvider;
    this.objectMapper = objectMapper;
  }

  /**
   * For callers that only validate configurations the cluster already resolved ({@link
   * #validate(String, String)}): without evaluators, {@link
   * #validate(ConfigurationValidationRequest)} cannot resolve a reference.
   */
  public ConfigurationValidationService(
      ConfigurationValidationRegistry registry,
      ValidationProvider validationProvider,
      ObjectMapper objectMapper) {
    this(registry, Map.of(), validationProvider, objectMapper);
  }

  public ConfigurationValidationResult validate(ConfigurationValidationRequest request) {
    RegisteredValidator registered = registry.findById(request.credentialId()).orElse(null);
    if (registered == null) {
      return ConfigurationValidationResult.unsupported();
    }

    final FeelExpressionEvaluator feelExpressionEvaluator;
    try {
      feelExpressionEvaluator = resolveEvaluator(request.physicalTenantId());
    } catch (IllegalArgumentException e) {
      // Unlike everything downstream of secret replacement, this message is derived purely from
      // caller-supplied routing metadata and the runtime's own engine configuration — no resolved
      // configuration content — so it is safe to log in full.
      LOG.warn("Cannot validate configuration '{}': {}", request.credentialId(), e.getMessage());
      return ConfigurationValidationResult.failure(
          ErrorCode.RESOLUTION_ERROR, RESOLUTION_FAILURE_MESSAGE);
    }

    final Object configuration;
    try {
      configuration =
          resolveConfiguration(request, feelExpressionEvaluator, registered.configurationClass());
    } catch (LegacySecretSyntaxException e) {
      // The message names only the supported syntax, so it is returned to the caller in full.
      LOG.warn(
          "Configuration '{}' uses the legacy secret syntax, which configurations do not support",
          request.credentialId());
      return ConfigurationValidationResult.failure(
          ErrorCode.RESOLUTION_ERROR, LEGACY_SECRET_SYNTAX_MESSAGE);
    } catch (Exception e) {
      // Log only the exception type, never the throwable: FEEL/secret/JSON error messages (and
      // stack-trace detail) can echo resolved secret material into the logs.
      LOG.warn(
          "Failed to resolve configuration '{}' from its reference ({})",
          request.credentialId(),
          e.getClass().getName());
      return ConfigurationValidationResult.failure(
          ErrorCode.RESOLUTION_ERROR, RESOLUTION_FAILURE_MESSAGE);
    }

    return validateBound(request.credentialId(), registered, configuration);
  }

  /**
   * Validates a configuration whose values are already resolved, as a probe delivers it: the
   * cluster evaluated it and injected its secret values. Binds the JSON to the registered
   * configuration type, then applies bean validation and the validator with the same mapping as
   * {@link #validate(ConfigurationValidationRequest)}; input that cannot be parsed or bound is
   * {@code INVALID_INPUT}.
   */
  public ConfigurationValidationResult validate(
      String configurationId, String resolvedConfiguration) {
    RegisteredValidator registered = registry.findById(configurationId).orElse(null);
    if (registered == null) {
      return ConfigurationValidationResult.unsupported();
    }

    final Object configuration;
    try {
      configuration =
          objectMapper.treeToValue(
              objectMapper.readTree(resolvedConfiguration), registered.configurationClass());
    } catch (Throwable e) {
      // Throwable, not Exception: an Error from a custom deserializer or a broken configuration
      // class would otherwise leave the caller without an answer. Log only the type, never the
      // throwable: binding errors can echo input values.
      LOG.warn(
          "Resolved configuration '{}' could not be bound ({})",
          configurationId,
          e.getClass().getName());
      return ConfigurationValidationResult.failure(
          ErrorCode.INVALID_INPUT, INPUT_VALIDATION_FAILURE_MESSAGE);
    }
    return validateBound(configurationId, registered, configuration);
  }

  private ConfigurationValidationResult validateBound(
      String configurationId, RegisteredValidator registered, Object configuration) {
    try {
      // Same object graph and constraints the normal binding path validates (JobHandlerContext).
      validationProvider.validate(configuration);
    } catch (Throwable e) {
      // Throwable, not Exception: an Error from a custom ConstraintValidator would otherwise leave
      // the caller without an answer. Log only the type, never the throwable: constraint-violation
      // messages can interpolate the invalid (secret) value.
      LOG.warn(
          "Resolved configuration '{}' failed input validation ({})",
          configurationId,
          e.getClass().getName());
      return ConfigurationValidationResult.failure(
          ErrorCode.INVALID_INPUT, INPUT_VALIDATION_FAILURE_MESSAGE);
    }

    try {
      @SuppressWarnings("unchecked")
      ConfigurationValidator<Object> validator =
          (ConfigurationValidator<Object>) registered.validator();
      // A validator's returned result (including its message) is passed through unchanged: that
      // text is author-authored and deliberate. A *thrown* exception is not — it may wrap
      // SDK/framework messages carrying credential material — so its message is logged, never
      // surfaced.
      ConfigurationValidationResult result = validator.validate(configuration);
      if (result == null) {
        // Nothing stops a validator returning null, and that would NPE in response mapping.
        LOG.warn("Validator for configuration '{}' returned null", configurationId);
        return ConfigurationValidationResult.failure(ErrorCode.ERROR, VALIDATOR_ERROR_MESSAGE);
      }
      return result;
    } catch (Throwable e) {
      // Throwable, not Exception: an Error (StackOverflowError, NoClassDefFoundError, ...) would
      // otherwise leave the caller without an answer and reach the default handler, which prints
      // its message. Log only the type, never the throwable: a validator exception can wrap
      // SDK/framework messages carrying credential material.
      LOG.warn(
          "Validator for configuration '{}' threw ({})", configurationId, e.getClass().getName());
      // A ConnectorException's error code is author-chosen and may legitimately fall outside
      // ErrorCode, so it is passed through as-is; anything else collapses to the shared ERROR.
      String code =
          e instanceof ConnectorException ce && ce.getErrorCode() != null
              ? ce.getErrorCode()
              : ErrorCode.ERROR.name();
      return ConfigurationValidationResult.failure(code, VALIDATOR_ERROR_MESSAGE);
    }
  }

  /**
   * Selects the FEEL evaluator bound to the engine that holds the configuration. A {@code null}
   * physical tenant (a single-engine deployment, or a caller that predates multi-engine support) is
   * unambiguous only while one engine is configured; with several, the request is rejected rather
   * than resolved against an arbitrary engine.
   */
  private FeelExpressionEvaluator resolveEvaluator(String physicalTenantId) {
    if (physicalTenantId != null) {
      FeelExpressionEvaluator evaluator =
          feelExpressionEvaluatorsByPhysicalTenantId.get(physicalTenantId);
      if (evaluator == null) {
        throw new IllegalArgumentException(
            "no engine configured for physical tenant '" + physicalTenantId + "'");
      }
      return evaluator;
    }
    if (feelExpressionEvaluatorsByPhysicalTenantId.size() != 1) {
      throw new IllegalArgumentException(
          "physicalTenantId is required when several engines are configured.");
    }
    return feelExpressionEvaluatorsByPhysicalTenantId.values().iterator().next();
  }

  private Object resolveConfiguration(
      ConfigurationValidationRequest request,
      FeelExpressionEvaluator feelExpressionEvaluator,
      Class<?> configurationClass)
      throws Exception {
    // The legacy-syntax check runs inside the evaluator's result processor, before any secret
    // value is substituted, so it never inspects resolved secret material.
    String resolvedJson =
        feelExpressionEvaluator.evaluateToJson(unquoteSecretReferences(request.credentialRef()));
    return objectMapper.readValue(resolvedJson, configurationClass);
  }

  /**
   * Unquotes every {@code camunda.secrets.<name>} value, so the cluster parses it as a reference
   * instead of a string literal and reports it as a referenced secret.
   */
  static String unquoteSecretReferences(String credentialRef) {
    return credentialRef == null
        ? null
        : QUOTED_SECRET_REFERENCE.matcher(credentialRef).replaceAll("$1");
  }
}
