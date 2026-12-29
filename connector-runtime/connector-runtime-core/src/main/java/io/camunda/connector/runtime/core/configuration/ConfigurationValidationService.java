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
import io.camunda.connector.runtime.core.configuration.ConfigurationValidationRegistry.RegisteredValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Validates a configuration whose values are already resolved, applies bean validation, and invokes
 * its {@link ConfigurationValidator}, mapping the outcome to a {@link
 * ConfigurationValidationResult}.
 *
 * <p>Pipeline: look up the registered validator by id; bind the JSON to the registered
 * configuration class; run Jakarta bean validation (as normal connector binding does); then call
 * the validator. A missing registration yields {@code UNSUPPORTED}; anything else that goes wrong
 * yields {@code FAILURE}.
 *
 * <p><b>Intrinsic functions.</b> The injected {@code objectMapper} must never be one wired for live
 * {@code camunda.function.type} dispatch: the configuration is written by whoever asked for the
 * validation, with no process or element scope this service could derive an allow-list from, so a
 * discriminator-shaped value would otherwise dispatch unconditionally
 * (security-testing-findings#275's exact bypass, on a different path). Callers must pass a mapper
 * built the way {@link io.camunda.connector.runtime.core.FeelEvaluationResultMapper} builds one for
 * an ordinary FEEL evaluation result.
 *
 * <p><b>Message-safety policy.</b> The resolved configuration and everything derived from it
 * (deserialization errors, constraint-violation messages, exceptions thrown from connector code)
 * can contain resolved <em>secret material</em>. Surfacing any of it would turn validation into a
 * secret oracle. Therefore the client-facing {@code message} is populated <b>only</b> from a
 * validator's explicitly returned {@link ConfigurationValidationResult#failure(String, String)} —
 * text the connector author deliberately chose. Every failure this service generates itself returns
 * a static, value-free message; the real detail is logged server-side only.
 */
public class ConfigurationValidationService {

  private static final Logger LOG = LoggerFactory.getLogger(ConfigurationValidationService.class);

  // Static, value-free messages. Never interpolate resolved configuration content into these.
  private static final String INPUT_VALIDATION_FAILURE_MESSAGE =
      "The resolved configuration is not valid.";
  private static final String VALIDATOR_ERROR_MESSAGE = "Validation could not be completed.";

  private final ConfigurationValidationRegistry registry;
  private final ValidationProvider validationProvider;
  private final ObjectMapper objectMapper;

  public ConfigurationValidationService(
      ConfigurationValidationRegistry registry,
      ValidationProvider validationProvider,
      ObjectMapper objectMapper) {
    this.registry = registry;
    this.validationProvider = validationProvider;
    this.objectMapper = objectMapper;
  }

  /**
   * Validates a configuration whose values are already resolved, as a probe delivers it: the
   * cluster evaluated it and injected its secret values. Binds the JSON to the registered
   * configuration type, then applies bean validation and the validator; input that cannot be parsed
   * or bound is {@code INVALID_INPUT}.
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
}
