/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.pagerduty;

import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.validation.ConfigurationValidationResult;
import io.camunda.connector.api.validation.ConfigurationValidationResult.ErrorCode;
import io.camunda.connector.api.validation.ConfigurationValidator;
import io.camunda.connector.http.client.client.HttpClient;
import io.camunda.connector.http.client.client.apache.CustomApacheHttpClient;
import io.camunda.connector.http.client.mapper.ResponseMappers;
import io.camunda.connector.http.client.model.HttpClientRequest;
import io.camunda.connector.http.client.model.HttpMethod;
import io.camunda.connector.pagerduty.model.PagerDutyCredentialConfiguration;
import io.camunda.connector.pagerduty.model.PagerDutyRegion;
import io.camunda.connector.pagerduty.model.PagerDutyRequest;
import java.util.Map;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Validates a stored {@link PagerDutyCredentialConfiguration} by listing the account's abilities, a
 * read-only call that every valid REST API key may make. It also checks the region: a key is
 * rejected by the other region's host.
 */
public class PagerDutyConfigurationValidator
    implements ConfigurationValidator<PagerDutyCredentialConfiguration> {

  private static final Logger LOG = LoggerFactory.getLogger(PagerDutyConfigurationValidator.class);

  static final String MISSING_INPUT_MESSAGE = "A PagerDuty API key must be provided.";
  static final String UNAUTHORIZED_MESSAGE =
      "PagerDuty rejected the API key. Check the key and the service region.";
  static final String GENERIC_MESSAGE = "The PagerDuty credential could not be validated.";

  private static final int TIMEOUT_SECONDS = 10;

  private final HttpClient httpClient;
  private final Function<PagerDutyRegion, String> baseUrls;

  public PagerDutyConfigurationValidator() {
    this(new CustomApacheHttpClient(), PagerDutyRegion::baseUrl);
  }

  PagerDutyConfigurationValidator(
      HttpClient httpClient, Function<PagerDutyRegion, String> baseUrls) {
    this.httpClient = httpClient;
    this.baseUrls = baseUrls;
  }

  @Override
  public ConfigurationValidationResult validate(PagerDutyCredentialConfiguration configuration) {
    String apiKey = PagerDutyRequest.normaliseApiKey(configuration.apiKey());
    if (apiKey == null) {
      return ConfigurationValidationResult.failure(ErrorCode.INVALID_INPUT, MISSING_INPUT_MESSAGE);
    }
    PagerDutyRegion region =
        configuration.region() != null ? configuration.region() : PagerDutyRegion.US;

    HttpClientRequest request = new HttpClientRequest();
    request.setMethod(HttpMethod.GET);
    request.setUrl(baseUrls.apply(region) + "/abilities");
    request.setHeaders(
        Map.of("Authorization", "Token token=" + apiKey, "Accept", PagerDutyClient.ACCEPT));
    request.setConnectionTimeoutInSeconds(TIMEOUT_SECONDS);
    request.setReadTimeoutInSeconds(TIMEOUT_SECONDS);
    try {
      httpClient.execute(request, ResponseMappers.asVoid());
      return ConfigurationValidationResult.success();
    } catch (ConnectorException e) {
      LOG.debug("PagerDuty credential validation failed with code {}", e.getErrorCode());
      return "401".equals(e.getErrorCode()) || "403".equals(e.getErrorCode())
          ? ConfigurationValidationResult.failure(ErrorCode.UNAUTHORIZED, UNAUTHORIZED_MESSAGE)
          : ConfigurationValidationResult.failure(ErrorCode.ERROR, GENERIC_MESSAGE);
    } catch (RuntimeException e) {
      LOG.debug("PagerDuty credential validation failed ({})", e.getClass().getName());
      return ConfigurationValidationResult.failure(ErrorCode.ERROR, GENERIC_MESSAGE);
    }
  }
}
